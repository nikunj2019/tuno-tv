package tv.indi.player;

import org.json.*;
import org.tvshell.iptvnator.backend.*;
import okhttp3.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

final class Portal {
    static final String LIVE="itv", MOVIE="vod", SERIES="series";
    static String first(JSONObject row,String... keys){
        if(row!=null)for(String key:keys){
            Object v=row.opt(key);
            if(!(v instanceof String || v instanceof Number))continue;
            String val=v.toString().trim();
            if(!val.isEmpty()&&!"null".equalsIgnoreCase(val)&&!"undefined".equalsIgnoreCase(val))return val;
        }
        return "";
    }
    // Stalker serves relative artwork from the portal origin, not from server/load.php.
    // This is an image URL only. Never attach the account cookie or the playback token.
    static String artwork(HttpUrl origin,JSONObject row){
        for(String key:ART_KEYS){
            String path="info".equals(key)?first(row.optJSONObject("info"),"movie_image"):first(row,key);
            if(path.isEmpty()||path.equals("-")||path.equals("0")||path.indexOf('\\')>=0)continue;
            HttpUrl dest=origin==null?HttpUrl.parse(path):origin.resolve(path);
            if(dest==null||!dest.username().isEmpty()||!dest.password().isEmpty())continue;
            return dest.toString();
        }
        return "";
    }
    static final String[] ART_KEYS={"cover","screenshot_uri","logo","poster_url","movie_image","info"};
    static final class Item {
        final String id,name,type,num,categoryId,group,cmd,art,description;
        final JSONObject data;
        private final String searchable;
        private final Object liveCatalog;
        volatile String now="",next="";
        volatile long guideValidUntil,startMs,endMs;
        boolean guideFresh(){return System.currentTimeMillis()<guideValidUntil;}
        Item(String type,JSONObject d,Map<String,String> groups){this(type,d,groups,null,"");}
        Item(String type,JSONObject d,Map<String,String> groups,HttpUrl origin,String category){
            data=d; this.type=type;
            liveCatalog=live()?groups:null;
            id=first(d,"id");
            String title=first(d,"name","title");
            name=title.isEmpty()?"Untitled":title;
            num=first(d,"number");
            String raw=live()?first(d,"tv_genre_id","category_id","genre_id"):
                first(d,"category_id","genre_id","tv_genre_id");
            // Some panels send 0 or * instead of a group on scoped results.
            if("*".equals(raw)||("0".equals(raw)&&!groups.containsKey("0")))raw="";
            categoryId=raw.isEmpty()&&!"*".equals(category)?category:raw;
            String label=groups.get(categoryId);
            if(label==null)label=first(d,"genre","category_name");
            group=!label.isEmpty()?label:live()?"Other":type.equals(MOVIE)?"Movie":"Series";
            cmd=first(d,"cmd");
            art=artwork(origin,d);
            description=first(d,"description","descr","year");
            if(live())now=first(d,"cur_playing");
            searchable=(num+" "+name+" "+group+" "+first(d,"actors")).toLowerCase(Locale.ROOT);
        }
        boolean live(){return LIVE.equals(type);}
        String key(){return type+"."+id;}
        // A category request can return a new instance of a live channel
        // already loaded by the same portal. Episodes can share a movie ID.
        @Override public boolean equals(Object other){
            if(this==other)return true;
            if(!live()||id.isEmpty()||!(other instanceof Item))return false;
            Item rhs=(Item)other;
            return liveCatalog==rhs.liveCatalog&&id.equals(rhs.id);
        }
        @Override public int hashCode(){
            return live()&&!id.isEmpty()?31*System.identityHashCode(liveCatalog)+id.hashCode():System.identityHashCode(this);
        }
        private static final ThreadLocal<String[]> terms=new ThreadLocal<>();
        private static final ThreadLocal<String> lastQuery=new ThreadLocal<>();
        boolean matches(String query){
            if(query.isEmpty())return true;
            if(!query.equals(lastQuery.get())){
                terms.set(query.toLowerCase(Locale.ROOT).split("\\s+"));
                lastQuery.set(query);
            }
            String current=now,upcoming=next,epg=null;
            for(String word:terms.get()){
                if(searchable.contains(word))continue;
                if(current.isEmpty()&&upcoming.isEmpty())return false;
                if(epg==null)epg=(current+" "+upcoming).toLowerCase(Locale.ROOT);
                if(!epg.contains(word))return false;
            }
            return true;
        }
    }
    static final class Page {
        final List<Item> items;
        final int total;
        final boolean hasMore;
        Page(List<Item> items,int total,boolean hasMore){
            this.items=items;this.total=total;this.hasMore=hasMore;
        }
    }
    static class Problem extends IOException { Problem(String s){super(s);} }
    static final class Expired extends IOException {}
    static final class StreamLimit extends IOException {
        StreamLimit(){super("The provider reported a simultaneous stream limit.");}
    }
    volatile int streamLimit=0;
    // Only explicit positive account limits are meaningful. Zero, a missing
    // field, a device count or an active session count cannot establish a cap.
    private static int profileLimit(JSONObject profile){
        for(JSONObject source:new JSONObject[]{profile,profile.optJSONObject("account"),profile.optJSONObject("user_info")}){
            if(source==null)continue;
            for(String field:new String[]{"max_simultaneous_streams","max_streams","max_connections"}){
                String value=first(source,field);
                if(!value.matches("[0-9]{1,10}"))continue;
                try{
                    int n=Integer.parseInt(value);
                    if(n>0)return n;
                }catch(NumberFormatException ignored){/* Out of range. */}
            }
        }
        return 0;
    }
    private static boolean streamRefusalText(Object field){
        if(!(field instanceof String)||((String)field).length()>160)return false;
        String phrase=((String)field).trim().toLowerCase(Locale.ROOT)
            .replaceAll("[_\\s-]+"," ").replaceFirst("[.!]+$","");
        return phrase.matches("(?:too many (?:simultaneous |concurrent |active )?(?:connections|streams)"
            +"|(?:(?:max|maximum) (?:number of )?)?(?:simultaneous |concurrent )?"
            +"(?:connections?|streams?) limit (?:has been |is )?(?:reached|exceeded)"
            +"|(?:max|maximum) (?:number of )?(?:simultaneous |concurrent )?(?:connections|streams)"
            +" (?:has been |is )?(?:reached|exceeded))");
    }
    private static boolean streamRefusal(Object value){
        if(!(value instanceof JSONObject))return streamRefusalText(value);
        JSONObject reply=(JSONObject)value;
        for(String field:new String[]{"error","error_code","code","msg","message"})
            if(streamRefusalText(reply.opt(field)))return true;
        return false;
    }
    private static boolean streamRefusalBody(String text){
        if(!text.startsWith("{"))return streamRefusalText(text);
        try{
            JSONObject envelope=new JSONObject(text);
            return streamRefusal(envelope)||streamRefusal(envelope.opt("js"));
        }catch(JSONException ignored){return false;}
    }
    volatile String stage="Finding the portal";
    int nextPage;
    private int visibleSeen;
    int total=Integer.MAX_VALUE;
    final Set<String> seen=new HashSet<>();
    static final class ResponseTooLarge extends IOException {}
    static final class Status extends IOException {
        final int code;
        Status(int code){this.code=code;}
    }
    static String explain(Exception e){
        if(e instanceof Problem||e instanceof InvalidReply||e instanceof StreamLimit)return e.getMessage();
        if(e instanceof Expired)return "Account authorization failed. Check the MAC and subscription.";
        if(e instanceof Status)return "Portal returned HTTP "+((Status)e).code+". Check the provider address.";
        if(e instanceof javax.net.ssl.SSLException)return "Secure connection failed. Check TV date, time and provider certificate.";
        if(e instanceof java.net.UnknownHostException)return "Cannot find the server. Check the TV network and portal address.";
        if(e instanceof InterruptedIOException)return "The server took too long to respond. Retry or check your connection.";
        if(e instanceof java.net.ConnectException)return "Cannot reach the server. Check the TV network and portal address.";
        if(e instanceof ResponseTooLarge)return "Channel data exceeds the TV memory limit.";
        return "Unexpected response. Check the portal address and account.";
    }
    final OkHttpClient http=new OkHttpClient.Builder().connectTimeout(6,TimeUnit.SECONDS)
        .readTimeout(9,TimeUnit.SECONDS).callTimeout(12,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build();
    final String mac, base, serial;
    final HttpUrl origin;
    private final Map<String,GroupIndex> categoryIndex=new ConcurrentHashMap<>();
    private final Object vodLoad=new Object(),seriesLoad=new Object();
    volatile String endpoint,token="";
    volatile boolean closed;
    volatile Map<String,String> groups=Collections.emptyMap();
    private volatile Set<String> localHidden=Collections.emptySet();
    private volatile boolean parental;

    // Configure before connecting. Avoid sharing a mutable preferences set with
    // catalog readers. Settings changes take effect with a new portal session.
    synchronized void configure(Set<String> hidden,boolean family){
        if(endpoint!=null)throw new IllegalStateException("Configure a new connection");
        localHidden=Collections.unmodifiableSet(new HashSet<>(hidden));
        parental=family;
    }
    static String groupKey(String kind,String id){return kind+"."+id;}
    Portal(String url,String mac,String serial) throws Problem {
        HttpUrl u=HttpUrl.parse(url);
        if(u==null||!u.username().isEmpty()||!u.password().isEmpty()||u.query()!=null||u.fragment()!=null)
            throw new Problem("Enter the full HTTP or HTTPS portal address without a query.");
        origin=u.resolve("/");
        this.mac=mac.trim().toUpperCase(Locale.ROOT).replace('-',':');
        if(!this.mac.matches("([A-F0-9]{2}:){5}[A-F0-9]{2}"))throw new Problem("Enter six pairs of MAC digits separated by colons.");
        this.serial=serial.trim();
        if(!this.serial.matches("[A-Za-z0-9_-]{0,64}"))throw new Problem("Check the serial number.");
        base=u.toString().replaceFirst("/+$","").replaceFirst("/c$","");
    }
    void close(){closed=true; http.dispatcher().cancelAll();}
    static List<String> endpoints(String base){
        if(base.endsWith(".php")) return Collections.singletonList(base);
        List<String> urls=new ArrayList<>();
        if(base.endsWith("/stalker_portal")){
            urls.add(base+"/server/load.php");urls.add(base+"/portal.php");
        }else{
            urls.add(base+"/portal.php");urls.add(base+"/server/load.php");
        }
        if(!base.endsWith("/stalker_portal")) urls.add(base+"/stalker_portal/server/load.php");
        return urls;
    }
    Map<String,String> headers(String kind,String action){
        Map<String,String> p=new LinkedHashMap<>();p.put("type",kind);p.put("action",action);
        Map<String,String> h=StalkerIdentity.build(mac,p,token,serial).headers;
        h.put("Cookie",h.get("Cookie").replace("Europe/Berlin",TimeZone.getDefault().getID()).replace("en_US@rg=dezzzz","en"));
        h.put("Referer",endpoint.replaceFirst("(server/load|portal)\\.php$","c/"));
        return h;
    }
    // Match IPTVnator's stock Stalker replies including the optional numeric counter.
    // A substring in an HTML error page must never start authentication.
    static boolean authReply(String body){
        String value=body.trim();
        return value.length()<=64 && value.matches(
            "(?i)(?:authorization\\s+failed[.!]*(?:\\s+[0-9]+)?|(?:access\\s+denied|unauthorized(?:\\s+request)?|not_valid_token)[.!]*)");
    }
    static final class InvalidReply extends IOException {
        InvalidReply(String reason){super(reason);}
    }
    private interface BodyDecoder<T> { T read(ResponseBody body)throws Exception; }
    private <T> T request(String kind,String action,BodyDecoder<T> decoder,String... extra)throws Exception{
        if(closed || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        Map<String,String> p=new LinkedHashMap<>();
        p.put("type",kind);p.put("action",action);
        for(int i=0;i<extra.length;i+=2)p.put(extra[i],extra[i+1]);
        StalkerIdentity.RequestContext ctx=StalkerIdentity.build(mac,p,token,serial);
        Request req=new Request.Builder().url(PortalUrls.buildStalkerRequestUrl(endpoint,ctx.requestParams))
            .headers(Headers.of(headers(kind,action))).build();
        for(int hop=0;hop<3;hop++){
        if(closed)throw new InterruptedException();
        Call request=http.newCall(req);
        try(Response res=request.execute()){
            if(res.isRedirect()){
                String location=res.header("Location");
                HttpUrl dest=location==null?null:req.url().resolve(location);
                if(dest==null||!dest.scheme().equals(req.url().scheme())||!dest.host().equals(req.url().host())
                    ||dest.port()!=req.url().port()||!dest.username().isEmpty()||!dest.password().isEmpty())
                    throw new Status(res.code());
                if(!dest.encodedPath().endsWith(".php"))throw new Status(res.code());
                if(dest.query()==null)dest=dest.newBuilder().encodedQuery(req.url().encodedQuery()).build();
                req=req.newBuilder().url(dest).build();continue;
            }
            // Only a specific provider response qualifies. HTTP 403 or 429 alone
            // may also mean a stale session, missing access or rate limiting.
            if("create_link".equals(action)&&!res.isSuccessful()&&res.body()!=null
                    &&streamRefusalBody(res.peekBody(4096).string().trim()))throw new StreamLimit();
            if(res.code()==401||res.code()==403)throw new Expired();
            if(!res.isSuccessful()||res.body()==null)throw new Status(res.code());
            return decoder.read(res.body());
        }
        }
        throw new Status(302);
    }
    Object call(String kind,String action,String... extra)throws Exception{
        return request(kind,action,body->{
            if(body.source().request(8*1024*1024+1))throw new ResponseTooLarge();
            String s=body.string().trim();
            if("create_link".equals(action)&&streamRefusalText(s))throw new StreamLimit();
            if(authReply(s))throw new Expired();
            if(s.isEmpty())throw new InvalidReply("The portal sent an empty reply.");
            if(s.startsWith("<"))throw new InvalidReply("The portal returned a web page instead of channel data.");
            if(!s.startsWith("{")&&!s.startsWith("["))throw new InvalidReply("The portal sent unrecognized text instead of data.");
            Object o;
            try{o=new JSONTokener(s).nextValue();}
            catch(JSONException bad){throw new InvalidReply("The portal returned incomplete or invalid JSON.");}
            if("create_link".equals(action)&&streamRefusal(o))throw new StreamLimit();
            if(o instanceof JSONObject && ((JSONObject)o).has("js")){
                o=((JSONObject)o).get("js");
                if("create_link".equals(action)&&streamRefusal(o))throw new StreamLimit();
            }
            if(o instanceof JSONObject){
                JSONObject j=(JSONObject)o;
                String err=j.optString("error")+" "+j.optString("msg");
                if(err.matches("(?i).*(not_valid_token|invalid token|auth failed|authorization failed|unauthorized|access denied).*"))throw new Expired();
            }
            if("get_genres".equals(action)&&(Boolean.FALSE.equals(o)||JSONObject.NULL.equals(o)))throw new Expired();
            if(!(o instanceof JSONObject||o instanceof JSONArray))throw new InvalidReply("The portal returned an unsupported data format.");
            return o;
        },extra);
    }
    // The Stalker API requires this legacy digest for interoperability.
    String prehash() throws Exception {
        byte[] digest=java.security.MessageDigest.getInstance("SHA-1").digest(mac.getBytes("US-ASCII"));
        StringBuilder result=new StringBuilder();
        for(byte x:digest)result.append(String.format(Locale.ROOT,"%02x",x&255));
        return result.toString();
    }
    void profile(String nonce,boolean invalidToken)throws Exception{
        stage="Checking your account";
        JSONObject metrics=new JSONObject().put("mac",mac).put("model","MAG250").put("type","STB").put("random",nonce);
        Object result=call("stb","get_profile","hd","1","stb_type","MAG250","auth_second_step","0","num_banks","2",
            "hw_version","1.7-BD-00","image_version","218","client_type","STB","video_out","hdmi",
            "not_valid_token",invalidToken?"1":"0","metrics",metrics.toString(),"prehash",prehash(),
            "ver","ImageDescription: 0.2.18-r14-pub-250; ImageDate: Fri Jan 15 15:20:44 EET 2016; PORTAL version: 5.6.0; API Version: JS API version: 328; STB API version: 134; Player Engine version: 0x566");
        if(!(result instanceof JSONObject))throw new Problem("The provider did not return a profile.");
        JSONObject j=(JSONObject)result;
        if(j.optInt("status")==2)throw new Problem("This provider requires a second login. This preview supports MAC-based accounts only.");
        if(j.optInt("status")!=0 || (!j.isNull("block_msg")&&!j.optString("block_msg").isEmpty()) || (!j.has("status")&&!j.isNull("msg")&&!j.optString("msg").isEmpty()))
            throw new Problem("The portal declined this device. Check your registered MAC and serial.");
        streamLimit=profileLimit(j);
    }
    synchronized void renew(String old)throws Exception{
        if(!old.equals(token))return;
        token="";
        stage="Starting a portal session";
        JSONObject j=(JSONObject)call("stb","handshake","token","", "prehash",prehash());
        token=j.optString("token");
        if(j.isNull("token")||token.isEmpty())throw new Expired();
        try{profile(j.optString("random",UUID.randomUUID().toString().replace("-","")),j.optInt("not_valid")==1);}
        catch(Exception e){token="";throw e;}
    }
    Object api(String type,String action,String... args)throws Exception{
        String old=token;
        try{return call(type,action,args);}
        catch(Expired e){renew(old);return call(type,action,args);}
    }
    static JSONArray rows(Object obj)throws Exception{
        if(obj instanceof JSONArray)return (JSONArray)obj;
        return ((JSONObject)obj).getJSONArray("data");
    }
    List<Item> connect()throws Exception{
        Exception failure=null;String failedAt="";
        int index=0;
        for(String url:endpoints(base)){
            if(closed)throw new InterruptedException();
            categoryIndex.clear();
            endpoint=url;token="";streamLimit=0;groups=Collections.emptyMap();seen.clear();visibleSeen=0;nextPage=0;total=Integer.MAX_VALUE;
            stage="Finding the portal   •   Route "+(++index);
            try{
                JSONArray list;
                try{list=rows(call(LIVE,"get_genres"));}
                catch(Expired e){renew("");stage="Loading channel groups";list=rows(api(LIVE,"get_genres"));}
                catch(JSONException e){renew("");stage="Loading channel groups";list=rows(api(LIVE,"get_genres"));}
                groups=indexCategories(LIVE,list);
                if(!canList(LIVE))return Collections.emptyList();
                return initialChannels();
            }catch(Problem|InterruptedException|javax.net.ssl.SSLException|java.net.UnknownHostException e){
                throw e;
            }catch(Exception e){
                if(closed)throw new InterruptedException();
                if(failure==null||e instanceof Expired||!(e instanceof Status)){
                    failure=e;failedAt=stage;
                }
            }
        }
        stage=failedAt;
        if(failure!=null)throw failure;
        throw new Problem("No portal response.");
    }

    // A full portal can have a lineup much larger than the TV's response limit.
    // Request a bounded page first. Simple panels retain their bulk-first behavior.
    List<Item> initialChannels()throws Exception{
        boolean pagedFirst=!token.isEmpty();
        Exception failure=null;
        boolean received=false;
        String failedAt="";
        for(int attempt=0;attempt<2;attempt++){
            boolean paged=attempt==0?pagedFirst:!pagedFirst;
            stage=paged?"Loading the first channel page":"Loading live channels";
            try{
                if(paged){
                    nextPage=1;
                    List<Item> first=more();
                    received=true;
                    if(!first.isEmpty()||nextPage>0||!seen.isEmpty())return first;
                }else{
                    Map<String,Item> batch=new LinkedHashMap<>();
                    JSONArray rows=rows(api(LIVE,"get_all_channels"));
                    received=true;
                    add(batch,rows,LIVE);
                    if(rows.length()>0)return new ArrayList<>(batch.values());
                }
            }catch(InterruptedException|Problem|Expired|javax.net.ssl.SSLException e){throw e;}
            catch(Exception e){
                if(failure==null||paged){failure=e;failedAt=stage;}
            }
            nextPage=0;seen.clear();visibleSeen=0;total=Integer.MAX_VALUE;
        }
        // An authorized but empty live lineup is valid for a VOD-only account.
        // Network, profile and authorization errors must not count as success.
        if(!received&&failure!=null){stage=failedAt;throw failure;}
        return Collections.emptyList();
    }

    // A full lineup can exceed the ordinary 8 MiB response ceiling. Stream and
    // discard all but the fields needed by the browser, retaining the first page
    // and its cursor until a complete, coherent replacement has been received.
    private static final int MAX_CHANNELS=30000;
    private static final long BULK_BYTES=48L*1024*1024;
    private static final class Bulk {
        final Set<String> ids=new HashSet<>();
        final List<Item> extra=new ArrayList<>();
        int declared=-1,rows,chars;
    }
    List<Item> bulkRemaining()throws Exception{
        if(nextPage==0||closed||total>MAX_CHANNELS)return Collections.emptyList();
        Bulk bulk=request(LIVE,"get_all_channels",body->{
            if(body.contentLength()>BULK_BYTES)throw new ResponseTooLarge();
            okio.Source limited=new okio.ForwardingSource(body.source()){
                long remaining=BULK_BYTES;
                @Override public long read(okio.Buffer sink,long bytes)throws IOException{
                    long n=super.read(sink,Math.min(bytes,remaining+1));
                    if(n>0&&(remaining-=n)<0)throw new ResponseTooLarge();
                    return n;
                }
            };
            Bulk result=new Bulk();
            try(JsonReader json=new JsonReader(new InputStreamReader(okio.Okio.buffer(limited).inputStream(),"UTF-8"))){
                readBulk(json,result,0);
                if(json.peek()!=JsonToken.END_DOCUMENT)throw new InvalidReply("Incomplete channel list.");
            }
            return result;
        });
        if(closed||Thread.currentThread().isInterrupted())throw new InterruptedException();
        // Some servers count an extra placeholder in the bulk total. Tolerate
        // that one extra only if the paginated total and all known IDs are met.
        if(bulk.ids.size()<total||bulk.declared>bulk.ids.size()+1||!bulk.ids.containsAll(seen))
            return Collections.emptyList();
        // Publish only after successful validation. Any exception or incomplete
        // response leaves more() positioned on the first missing page.
        total=visibleSeen+bulk.extra.size();
        seen.clear();
        nextPage=0;
        return bulk.extra;
    }
    private void readBulk(JsonReader json,Bulk bulk,int depth)throws Exception{
        if(depth>2)throw new InvalidReply("Unknown channel list format.");
        if(json.peek()==JsonToken.BEGIN_OBJECT){
            json.beginObject();
            while(json.hasNext()){
                String key=json.nextName();
                if(key.equals("js")||key.equals("data"))readBulk(json,bulk,depth+1);
                else if(key.equals("total_items")&&(json.peek()==JsonToken.NUMBER||json.peek()==JsonToken.STRING))
                    bulk.declared=json.nextInt();
                else json.skipValue();
            }
            json.endObject();return;
        }
        if(json.peek()!=JsonToken.BEGIN_ARRAY)throw new InvalidReply("No bulk channel data.");
        json.beginArray();
        while(json.hasNext()){
            if(closed||Thread.currentThread().isInterrupted())throw new InterruptedException();
            if(++bulk.rows>MAX_CHANNELS)throw new ResponseTooLarge();
            if(json.peek()!=JsonToken.BEGIN_OBJECT){json.skipValue();continue;}
            JSONObject row=new JSONObject();
            json.beginObject();
            while(json.hasNext()){
                String key=json.nextName();
                if(!BULK_KEYS.contains(key)){json.skipValue();continue;}
                switch(json.peek()){
                    case BOOLEAN:row.put(key,json.nextBoolean());break;
                    case NUMBER:case STRING:
                        String value=json.nextString();
                        if(value.length()>32768||(bulk.chars+=value.length())>8*1024*1024)throw new ResponseTooLarge();
                        row.put(key,value);break;
                    default:json.skipValue();
                }
            }
            json.endObject();
            String id=first(row,"id");
            if(id.isEmpty()||!bulk.ids.add(id)||seen.contains(id))continue;
            Item item=item(LIVE,row,"*");
            if(item!=null)bulk.extra.add(item);
        }
        json.endArray();
    }

    // Only page one is on the startup path. Stop on repeated pages and on provider totals.
    List<Item> more()throws Exception{
        if(nextPage==0||closed)return Collections.emptyList();
        Object page=api(LIVE,"get_ordered_list","genre","*","category","*","p",String.valueOf(nextPage));
        Map<String,Item> batch=new LinkedHashMap<>();
        JSONArray data=rows(page);
        add(batch,data,LIVE);
        List<Item> result=new ArrayList<>();
        int newIds=0;
        for(int n=0;n<data.length();n++){
            JSONObject row=data.optJSONObject(n);
            if(row==null||!row.has("id")||!seen.add(row.optString("id")))continue;
            newIds++;
            Item i=batch.get(LIVE+"."+row.optString("id"));
            if(i!=null)result.add(i);
        }
        if(page instanceof JSONObject){
            int reported=((JSONObject)page).optInt("total_items",-1);
            if(reported>0)total=reported;
        }
        visibleSeen+=result.size();
        nextPage=(newIds==0||seen.size()>=total||seen.size()>=MAX_CHANNELS)?0:nextPage+1;
        return result;
    }
    private static final String[] DENY_FLAGS={"censored","locked","disabled","blocked","hidden","deleted",
        "is_censored","is_locked","is_disabled","is_blocked","is_hidden","is_deleted"};
    private static final String[] ALLOW_FLAGS={"enabled","is_enabled","available","is_available","active","is_active"};
    private static final String[] ADULT_FLAGS={"adult","is_adult","adult_content"};
    private static final Pattern MATURE=Pattern.compile(
        "(?i)(?:^|[^\\p{L}\\p{N}])(?:adults?|xxx|porn(?:ography)?|erotic(?:a)?|nsfw|18\\s*\\+|\\+\\s*18)(?:$|[^\\p{L}\\p{N}])");
    static boolean adult(String name){return name!=null&&MATURE.matcher(name).find();}
    static boolean adult(Item item){return markedAdult(item.data)||adult(item.group)||adult(item.name);}
    private static boolean flag(JSONObject row,String[] fields,boolean positive){
        for(String key:fields){
            Object v=row.opt(key);
            if(v==null||v==JSONObject.NULL)continue;
            String val=v.toString().trim();
            if(positive?("1".equals(val)||"true".equalsIgnoreCase(val)||"yes".equalsIgnoreCase(val)):
                    ("0".equals(val)||"false".equalsIgnoreCase(val)||"no".equalsIgnoreCase(val)))return true;
        }
        return false;
    }
    private static boolean restricted(JSONObject row){
        String status=row.optString("status","");
        return flag(row,DENY_FLAGS,true)||flag(row,ALLOW_FLAGS,false)||"disabled".equalsIgnoreCase(status)
            ||"blocked".equalsIgnoreCase(status)||"locked".equalsIgnoreCase(status);
    }
    private static boolean markedAdult(JSONObject row){
        return flag(row,ADULT_FLAGS,true)||row.optInt("age_limit")>=18;
    }
    private static int groupCount(JSONObject row){
        String value=first(row,"count","total_items","items_count","channels_count","movies_count","series_count");
        if(value.isEmpty())return -1;
        try{return Integer.parseInt(value);}catch(NumberFormatException ignored){return -1;}
    }

    // Publish the whole category decision at once. An empty get_categories response
    // permits uncategorized titles. A non-empty response filtered down to zero does
    // not. In particular, an All or search request cannot undo a denied group.
    private static final class GroupIndex {
        final Map<String,String> available,visible;
        final boolean filtered,ungrouped;
        GroupIndex(Map<String,String> provider,Map<String,String> display,boolean filtered,boolean ungrouped){
            this.available=Collections.unmodifiableMap(provider);
            this.visible=Collections.unmodifiableMap(display);
            this.filtered=filtered;
            this.ungrouped=ungrouped;
        }
        boolean canList(){return ungrouped||!visible.isEmpty();}
        boolean permits(String id){
            if(!canList())return false;
            if(ungrouped)return true;
            if(id.isEmpty())return !filtered;
            return visible.containsKey(id);
        }
    }
    private Map<String,String> indexCategories(String kind,JSONArray rows){
        Map<String,String> available=new LinkedHashMap<>();
        Set<String> denied=new HashSet<>(),zeroes=new HashSet<>();
        boolean counted=false;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            String id=first(row,"id","category_id","genre_id","tv_genre_id");
            String label=first(row,"title","name","category_name","genre");
            if(restricted(row)||(parental&&(markedAdult(row)||adult(label)))){
                denied.add(id);available.remove(id);continue;
            }
            if(id.isEmpty()||id.equals("*")||denied.contains(id))continue;
            int count=groupCount(row);
            if(count>0)counted=true;
            if(count==0)zeroes.add(id);
            available.put(id,label.isEmpty()?"Group "+id:label);
        }
        // Some panels use count=0 for every category. Only trust zeros if at
        // least one real category in the same response supplies a positive count.
        if(counted)available.keySet().removeAll(zeroes);
        Map<String,String> visible=new LinkedHashMap<>();
        for(Map.Entry<String,String> e:available.entrySet()){
            if(!localHidden.contains(groupKey(kind,e.getKey())))visible.put(e.getKey(),e.getValue());
        }
        boolean filtered=!denied.isEmpty()||visible.size()!=available.size();
        GroupIndex index=new GroupIndex(available,visible,filtered,!filtered&&available.isEmpty());
        categoryIndex.put(kind,index);
        return index.visible;
    }
    // Category identity is (connection, type, provider ID). Duplicate or translated
    // titles are distinct categories. Always retain the order sent by the portal.
    Map<String,String> categories(String kind)throws Exception{
        if(closed)throw new InterruptedException();
        if(LIVE.equals(kind))return groups;
        synchronized(MOVIE.equals(kind)?vodLoad:seriesLoad){
            GroupIndex cached=categoryIndex.get(kind);
            if(cached!=null)return cached.visible;
            JSONArray all=rows(api(kind,"get_categories"));
            if(closed)throw new InterruptedException();
            return indexCategories(kind,all);
        }
    }
    // These accessors never initiate network traffic or wait for catalog I/O.
    Map<String,String> availableGroups(String kind){
        GroupIndex index=categoryIndex.get(kind);
        return index==null?Collections.emptyMap():index.available;
    }
    boolean canList(String kind){
        GroupIndex index=categoryIndex.get(kind);
        return index!=null&&index.canList();
    }
    boolean allowed(Item item){
        return item!=null&&!closed&&!restricted(item.data)&&visible(item);
    }
    private boolean visible(Item item){
        GroupIndex index=categoryIndex.get(item.type);
        if(index==null||!index.permits(item.categoryId)||localHidden.contains(groupKey(item.type,item.categoryId)))return false;
        return !parental||!adult(item);
    }
    private static final String[] LIVE_KEYS={"id","name","title","number","tv_genre_id","category_id","genre_id",
        "genre","category_name","cmd","cur_playing","logo","screenshot_uri","cover","poster_url","use_http_tmp_link",
        "use_load_balancing","adult","is_adult","adult_content","age_limit"};
    private static final Set<String> BULK_KEYS=new HashSet<>(Arrays.asList(LIVE_KEYS));
    static{
        Collections.addAll(BULK_KEYS,DENY_FLAGS);Collections.addAll(BULK_KEYS,ALLOW_FLAGS);
        BULK_KEYS.add("status");
    }
    private Item item(String type,JSONObject row,String selected){
        if(row==null||first(row,"id").isEmpty()||restricted(row))return null;
        GroupIndex index=categoryIndex.get(type);
        if(index==null)return null;
        Item item=new Item(type,row,index.visible,origin,selected);
        return visible(item)?item:null;
    }
    void add(Map<String,Item> out,JSONArray rows,String kind)throws Exception{
        add(out,rows,kind,"*");
    }
    private void add(Map<String,Item> out,JSONArray rows,String kind,String category)throws Exception{
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            if(LIVE.equals(kind)){
                if(restricted(row))continue;
                JSONObject slim=new JSONObject();
                for(String k:LIVE_KEYS)if(!row.isNull(k))slim.put(k,row.get(k));
                row=slim;
            }
            Item item=item(kind,row,category);
            if(item!=null)out.put(item.key(),item);
        }
    }
    // A scoped request is independent of the global nextPage, seen and total.
    Page listing(String kind,String category,String query,int page)throws Exception{
        if(page<1)throw new IllegalArgumentException("Expected a one-based page");
        String selected=category==null||category.isEmpty()?"*":category;
        categories(kind);
        GroupIndex index=categoryIndex.get(kind);
        if(index==null||!index.canList()||(!"*".equals(selected)&&!index.visible.containsKey(selected)))
            return new Page(Collections.emptyList(),0,false);
        List<String> args=new ArrayList<>(Arrays.asList("category",selected,"p",Integer.toString(page)));
        if(LIVE.equals(kind))Collections.addAll(args,"genre",selected,"sortby","number");
        if(MOVIE.equals(kind))Collections.addAll(args,"genre","0");
        if(query!=null&&!query.trim().isEmpty())Collections.addAll(args,"search",query.trim());
        Object response=api(kind,"get_ordered_list",args.toArray(new String[0]));
        JSONArray data=rows(response);
        JSONObject meta=response instanceof JSONObject?(JSONObject)response:null;
        int count=meta==null?-1:meta.optInt("total_items",-1);
        int size=meta==null?0:meta.optInt("max_page_items",0);
        if(count==0&&data.length()>0)count=-1;
        Map<String,Item> out=new LinkedHashMap<>();
        add(out,data,kind,selected);
        boolean more=data.length()>0;
        if(size>0&&data.length()<size)more=false;
        if(count>=0&&(long)page*Math.max(size,data.length())>=count)more=false;
        if("*".equals(selected)&&(index.filtered||parental))count=-1;
        return new Page(new ArrayList<>(out.values()),count,more);
    }
    List<Item> catalog(String kind,String term,int page,String movie)throws Exception{
        return catalog(kind,term,page,movie,"*");
    }
    // Season rows often omit the parent category. Inherit it only on a
    // request scoped to a known, visible title, never on 'All' or search.
    List<Item> seasons(Item parent)throws Exception{
        if(!allowed(parent))return Collections.emptyList();
        return catalog(parent.type,"",1,parent.id,parent.categoryId);
    }
    Item episode(Item season,JSONObject data)throws Problem{
        if(allowed(season)){
            Item episode=item(season.type,data,season.categoryId);
            if(episode!=null)return episode;
        }
        throw new Problem("This episode is unavailable.");
    }
    private List<Item> catalog(String kind,String term,int page,String movie,String group)throws Exception{
        if(movie.isEmpty())return listing(kind,"*",term,page).items;
        categories(kind);
        if(!canList(kind))return Collections.emptyList();
        List<String> args=new ArrayList<>(Arrays.asList("category","*","p",""+page,"sortby","added","movie_id",movie));
        if(!term.isEmpty())Collections.addAll(args,"search",term);
        Map<String,Item> out=new LinkedHashMap<>();
        add(out,rows(api(kind,"get_ordered_list",args.toArray(new String[0]))),kind,group);
        return new ArrayList<>(out.values());
    }
    void guide(Item channel)throws Exception{
        JSONArray a=rows(api(LIVE,"get_short_epg","ch_id",channel.id,"size","2"));
        long now=System.currentTimeMillis();
        long expiry=now+300000L;
        channel.startMs=channel.endMs=0;
        if(a.length()>0){
            JSONObject current=a.getJSONObject(0);
            channel.now=current.optString("name");
            long start=millis(current.optLong("start_timestamp",0));
            long end=millis(current.optLong("stop_timestamp",0));
            long duration=current.optLong("duration",0);
            if(start>0&&end==0&&duration>0&&duration<=86400)end=start+duration*1000;
            if(start>0&&end>start){channel.startMs=start;channel.endMs=end;}
            if(end>now)expiry=Math.min(expiry,end);
        }
        channel.next=a.length()>1?a.getJSONObject(1).optString("name"):"";
        channel.guideValidUntil=expiry;
    }
    private static long millis(long stamp){return stamp>0&&stamp<10000000000L?stamp*1000:stamp;}
    static String clean(String cmd){return cmd.trim().replaceFirst("(?i)^(ffmpeg|ffrt|auto|ffrt2)\\s+","").split("\\s+")[0];}
    String resolve(Item item,String ep)throws Exception{
        if(!allowed(item))throw new Problem("This title is no longer available.");
        String src=clean(item.cmd);
        boolean direct=src.startsWith("http")&&!src.matches("(?i)https?://(localhost|127\\.0\\.0\\.1)([:/].*)?");
        boolean fallback=ep.isEmpty()&&direct&&item.data.optInt("use_http_tmp_link")==0&&item.data.optInt("use_load_balancing")==0;
        if(fallback&&item.data.has("use_http_tmp_link"))return src;
        try{
            JSONObject link=(JSONObject)api(item.live()?LIVE:MOVIE,"create_link","cmd",item.cmd,"series",ep,"forced_storage","0","disable_ad","0","download","0");
            String value=clean(link.optString("cmd"));
            if(HttpUrl.parse(value)!=null)return value;
        }catch(IOException e){
            if(!fallback||e instanceof Expired||e instanceof Problem||e instanceof StreamLimit)throw e;
            if(e instanceof Status){
                int code=((Status)e).code;
                if(code>=400&&code<500&&code!=404&&code!=405)throw e;
            }
        }
        if(fallback)return src;
        throw new Problem("No playable stream returned by the provider.");
    }
}
