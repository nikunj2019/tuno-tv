package tv.indi.player;

import org.json.*;
import org.tvshell.iptvnator.backend.*;
import okhttp3.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class Portal {
    static final String LIVE="itv", MOVIE="vod", SERIES="series";
    static final class Item {
        final String id,name,type,num,group,cmd,art,description;
        final JSONObject data;
        volatile String now="",next="";
        Item(String type, JSONObject d, Map<String,String> groups){
            data=d; this.type=type;
            id=d.optString("id"); name=d.optString("name",d.optString("title","Untitled"));
            num=d.optString("number","");
            String g=d.optString("tv_genre_id",d.optString("category_id"));
            group=groups.containsKey(g)?groups.get(g):d.optString("genre",live()?"Other":type.equals(MOVIE)?"Movie":"Series");
            cmd=d.optString("cmd","");
            art=d.optString("screenshot_uri",d.optString("logo",d.optString("cover","")));
            description=d.optString("description",d.optString("descr",d.optString("year")));
        }
        boolean live(){return LIVE.equals(type);}
        String key(){return type+"."+id;}
        boolean matches(String query){
            String all=(num+" "+name+" "+group+" "+now+" "+next+" "+data.optString("actors")).toLowerCase(Locale.ROOT);
            for(String word:query.trim().toLowerCase(Locale.ROOT).split("\\s+")) if(!all.contains(word)) return false;
            return true;
        }
    }
    static class Problem extends IOException { Problem(String s){super(s);} }
    static final class Expired extends IOException {}
    volatile String stage="Finding the portal";
    int nextPage;
    int total=Integer.MAX_VALUE;
    final Set<String> seen=new HashSet<>();
    static final class ResponseTooLarge extends IOException {}
    static final class Status extends IOException {
        final int code;
        Status(int code){this.code=code;}
    }
    static String explain(Exception e){
        if(e instanceof Problem||e instanceof InvalidReply)return e.getMessage();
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
    volatile String endpoint,token="";
    volatile boolean closed;
    final Map<String,String> groups=new LinkedHashMap<>();
    Portal(String url,String mac,String serial) throws Problem {
        HttpUrl u=HttpUrl.parse(url);
        if(u==null||!u.username().isEmpty()||!u.password().isEmpty()||u.query()!=null||u.fragment()!=null)
            throw new Problem("Enter the full HTTP or HTTPS portal address without a query.");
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
    Object call(String kind,String action,String... extra)throws Exception{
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
            if(res.code()==401||res.code()==403)throw new Expired();
            if(!res.isSuccessful()||res.body()==null)throw new Status(res.code());
            if(res.body().source().request(8*1024*1024+1))throw new ResponseTooLarge();
            String s=res.body().string().trim();
            if(authReply(s))throw new Expired();
            if(s.isEmpty())throw new InvalidReply("The portal sent an empty reply.");
            if(s.startsWith("<"))throw new InvalidReply("The portal returned a web page instead of channel data.");
            if(!s.startsWith("{")&&!s.startsWith("["))throw new InvalidReply("The portal sent unrecognized text instead of data.");
            Object o;
            try{o=new JSONTokener(s).nextValue();}
            catch(JSONException bad){throw new InvalidReply("The portal returned incomplete or invalid JSON.");}
            if(o instanceof JSONObject && ((JSONObject)o).has("js"))o=((JSONObject)o).get("js");
            if(o instanceof JSONObject){
                JSONObject j=(JSONObject)o;
                String err=j.optString("error")+" "+j.optString("msg");
                if(err.matches("(?i).*(not_valid_token|invalid token|auth failed|authorization failed|unauthorized|access denied).*"))throw new Expired();
            }
            if("get_genres".equals(action)&&(Boolean.FALSE.equals(o)||JSONObject.NULL.equals(o)))throw new Expired();
            if(!(o instanceof JSONObject||o instanceof JSONArray))throw new InvalidReply("The portal returned an unsupported data format.");
            return o;
        }
        }
        throw new Status(302);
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
            endpoint=url;token="";groups.clear();seen.clear();nextPage=0;total=Integer.MAX_VALUE;
            stage="Finding the portal   •   Route "+(++index);
            try{
                JSONArray list;
                try{list=rows(call(LIVE,"get_genres"));}
                catch(Expired e){renew("");stage="Loading channel groups";list=rows(api(LIVE,"get_genres"));}
                catch(JSONException e){renew("");stage="Loading channel groups";list=rows(api(LIVE,"get_genres"));}
                for(int i=0;i<list.length();i++){
                    JSONObject g=list.optJSONObject(i);
                    if(g!=null)groups.put(g.optString("id"),g.optString("title",g.optString("name")));
                }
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
        String failedAt="";
        for(int attempt=0;attempt<2;attempt++){
            boolean paged=attempt==0?pagedFirst:!pagedFirst;
            stage=paged?"Loading the first channel page":"Loading live channels";
            try{
                if(paged){
                    nextPage=1;
                    List<Item> first=more();
                    if(!first.isEmpty())return first;
                }else{
                    Map<String,Item> batch=new LinkedHashMap<>();
                    add(batch,rows(api(LIVE,"get_all_channels")),LIVE);
                    if(!batch.isEmpty())return new ArrayList<>(batch.values());
                }
            }catch(InterruptedException|Problem|Expired|javax.net.ssl.SSLException e){throw e;}
            catch(Exception e){
                if(failure==null||paged){failure=e;failedAt=stage;}
            }
            nextPage=0;seen.clear();total=Integer.MAX_VALUE;
        }
        if(failure!=null){stage=failedAt;throw failure;}
        throw new Problem("The portal returned no playable channels. Check your subscription.");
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
        nextPage=(newIds==0||seen.size()>=total||seen.size()>=30000)?0:nextPage+1;
        return result;
    }
    static final String[] LIVE_KEYS={"id","name","title","number","tv_genre_id","category_id","genre","cmd","logo","use_http_tmp_link","use_load_balancing"};
    boolean add(Map<String,Item> out,JSONArray rows,String kind)throws Exception{
        int n=out.size();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null||!row.has("id")||row.optInt("censored")==1||row.optInt("locked")==1)continue;
            if(LIVE.equals(kind)){
                JSONObject slim=new JSONObject();
                for(String k:LIVE_KEYS)if(!row.isNull(k))slim.put(k,row.get(k));
                row=slim;
            }
            Item item=new Item(kind,row,kind.equals(LIVE)?groups:Collections.emptyMap());
            out.put(item.key(),item);
        }
        return out.size()>n;
    }
    List<Item> catalog(String kind,String term,int page,String movie)throws Exception{
        List<String> args=new ArrayList<>(Arrays.asList("category","*","p",""+page,"sortby","added"));
        if(!term.isEmpty()){args.add("search");args.add(term);}
        if(!movie.isEmpty()){args.add("movie_id");args.add(movie);}
        Map<String,Item> out=new LinkedHashMap<>();
        add(out,rows(api(kind,"get_ordered_list",args.toArray(new String[0]))),kind);
        return new ArrayList<>(out.values());
    }
    void guide(Item channel)throws Exception{
        JSONArray a=rows(api(LIVE,"get_short_epg","ch_id",channel.id,"size","2"));
        if(a.length()>0)channel.now=a.getJSONObject(0).optString("name");
        if(a.length()>1)channel.next=a.getJSONObject(1).optString("name");
    }
    static String clean(String cmd){return cmd.trim().replaceFirst("(?i)^(ffmpeg|ffrt|auto|ffrt2)\\s+","").split("\\s+")[0];}
    String resolve(Item item,String ep)throws Exception{
        String src=clean(item.cmd);
        boolean direct=src.startsWith("http")&&!src.matches("(?i)https?://(localhost|127\\.0\\.0\\.1)([:/].*)?");
        if(ep.isEmpty()&&direct&&item.data.has("use_http_tmp_link")&&item.data.optInt("use_http_tmp_link")==0&&item.data.optInt("use_load_balancing")==0)return src;
        try{
            JSONObject link=(JSONObject)api(item.live()?LIVE:MOVIE,"create_link","cmd",item.cmd,"series",ep,"forced_storage","0","disable_ad","0","download","0");
            String value=clean(link.optString("cmd"));
            if(HttpUrl.parse(value)!=null)return value;
        }catch(IOException e){if(e instanceof Expired||e instanceof Problem)throw e;}
        if(ep.isEmpty()&&direct&&item.data.optInt("use_http_tmp_link")==0&&item.data.optInt("use_load_balancing")==0)return src;
        throw new Problem("No playable stream returned by the provider.");
    }
}
