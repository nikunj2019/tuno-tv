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
    final OkHttpClient http=new OkHttpClient.Builder().connectTimeout(6,TimeUnit.SECONDS)
        .readTimeout(15,TimeUnit.SECONDS).callTimeout(22,TimeUnit.SECONDS)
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
        urls.add(base+"/portal.php"); urls.add(base+"/server/load.php");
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
    Object call(String kind,String action,String... extra)throws Exception{
        if(closed || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        Map<String,String> p=new LinkedHashMap<>();
        p.put("type",kind);p.put("action",action);
        for(int i=0;i<extra.length;i+=2)p.put(extra[i],extra[i+1]);
        StalkerIdentity.RequestContext ctx=StalkerIdentity.build(mac,p,token,serial);
        Request req=new Request.Builder().url(PortalUrls.buildStalkerRequestUrl(endpoint,ctx.requestParams))
            .headers(Headers.of(headers(kind,action))).build();
        try(Response res=http.newCall(req).execute()){
            if(res.code()==401||res.code()==403)throw new Expired();
            if(!res.isSuccessful()||res.body()==null)throw new IOException();
            if(res.body().source().request(8*1024*1024+1))throw new Problem("The provider response exceeds the TV memory limit.");
            String s=res.body().string().trim();
            if(s.matches("(?i)(authorization failed|access denied|unauthorized( request)?|not_valid_token)\\.?"))throw new Expired();
            Object o=new JSONTokener(s).nextValue();
            if(o instanceof JSONObject && ((JSONObject)o).has("js"))o=((JSONObject)o).get("js");
            if(o instanceof JSONObject){
                JSONObject j=(JSONObject)o;
                String err=j.optString("error")+" "+j.optString("msg");
                if(err.matches("(?i).*(not_valid_token|authorization failed|unauthorized|access denied).*"))throw new Expired();
            }
            if(!(o instanceof JSONObject||o instanceof JSONArray))throw new IOException();
            return o;
        }
    }
    void profile()throws Exception{
        Object result=call("stb","get_profile","hd","1","stb_type","MAG250","auth_second_step","0","num_banks","2","ver","ImageDescription: 0.2.18-r23-250; PORTAL version: 5.6.1; API Version: JS API version: 343; STB API version: 146; Player Engine version: 0x58c");
        if(!(result instanceof JSONObject))throw new Problem("The provider did not return a profile.");
        JSONObject j=(JSONObject)result;
        if(j.optInt("status")==2)throw new Problem("This provider requires a second login. This preview supports MAC-based accounts only.");
        if(j.optInt("status")!=0 || !j.optString("block_msg").isEmpty() || (!j.has("status")&&!j.optString("msg").isEmpty()))
            throw new Problem("The portal declined this device. Check your registered MAC and serial.");
    }
    synchronized void renew(String old)throws Exception{
        if(!old.equals(token))return;
        token="";
        JSONObject j=(JSONObject)call("stb","handshake","token","", "prehash","0");
        token=j.optString("token");
        if(token.isEmpty())throw new Expired();
        profile();
    }
    Object api(String type,String action,String... args)throws Exception{
        String old=token;
        try{return call(type,action,args);}
        catch(Expired e){if(old.isEmpty())throw e;renew(old);return call(type,action,args);}
    }
    static JSONArray rows(Object obj)throws Exception{
        if(obj instanceof JSONArray)return (JSONArray)obj;
        return ((JSONObject)obj).getJSONArray("data");
    }
    List<Item> connect()throws Exception{
        for(String url:endpoints(base)){
            if(closed)throw new InterruptedException();
            endpoint=url;token="";groups.clear();
            try{
                Object genres;
                try{genres=call(LIVE,"get_genres"); rows(genres);}
                catch(Exception e){renew("");genres=api(LIVE,"get_genres");}
                JSONArray list=rows(genres);
                for(int i=0;i<list.length();i++){
                    JSONObject g=list.getJSONObject(i);groups.put(g.optString("id"),g.optString("title",g.optString("name")));
                }
                LinkedHashMap<String,Item> channels=new LinkedHashMap<>();
                try{add(channels,rows(api(LIVE,"get_all_channels")),LIVE);}
                catch(InterruptedException e){throw e;}catch(Exception ignored){}
                if(channels.isEmpty()){
                    for(int i=1;i<=500;i++){
                        Object page=api(LIVE,"get_ordered_list","genre","*","category","*","p",""+i);
                        if(!add(channels,rows(page),LIVE))break;
                        if(page instanceof JSONObject&&channels.size()>=((JSONObject)page).optInt("total_items",Integer.MAX_VALUE))break;
                    }
                }
                if(!channels.isEmpty())return new ArrayList<>(channels.values());
            }catch(Problem e){throw e;}catch(InterruptedException e){throw e;}catch(Exception ignored){}
        }
        throw new Problem("No channels returned. Check the portal URL, registered MAC and network.");
    }
    boolean add(Map<String,Item> out,JSONArray rows,String kind)throws Exception{
        int n=out.size();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null||!row.has("id")||row.optInt("censored")==1||row.optInt("locked")==1)continue;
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
