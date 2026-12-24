package tv.indi.player;
import org.junit.*;
import static org.junit.Assert.*;
import java.util.*;
import okhttp3.mockwebserver.*;

public class PortalTest {
    MockWebServer server;
    Portal p;
    @Before public void setup() throws Exception{
        server=new MockWebServer(); server.start();
        p=new Portal(server.url("/c/").toString(),"00:00:00:00:00:01","");
    }
    @After public void close()throws Exception{p.close();server.shutdown();}
    void send(String s){server.enqueue(new MockResponse().setBody(s.replace('\'','"')));}
    @Test public void simple() throws Exception {
        send("{'js':[{'id':3,'title':'News'}]}");
        send("{'js':{'data':[{'id':42,'name':'My Station','number':100,'tv_genre_id':3,'cmd':'ffmpeg http://localhost/ch/42'}]}}");
        Portal.Item a=p.connect().get(0);
        assertTrue(a.matches("news station"));assertTrue(a.matches("100"));
        assertFalse(a.matches("cricket"));
        send("{'js':{'cmd':'ffmpeg https://example.com/watch.m3u8'}}");
        assertEquals("https://example.com/watch.m3u8",p.resolve(a,""));
        assertTrue(server.takeRequest().getPath().startsWith("/portal.php?"));
    }
    @Test public void full()throws Exception{
        send("Authorization failed.");send("{'js':{'token':'fixture'}}");send("{'js':{'status':0}}");
        send("{'js':[]}");
        send("{'js':{'data':[{'id':1,'name':'A'},{'id':1,'name':'A'}]}}");
        send("{'js':{'data':[{'id':1,'name':'A'}]}}");
        assertEquals(1,p.connect().size());
        assertTrue(p.more().isEmpty());assertEquals(0,p.nextPage);
        server.takeRequest();server.takeRequest();
        assertEquals("Bearer fixture",server.takeRequest().getHeader("Authorization"));
    }
    @Test(expected=Portal.Problem.class) public void deny()throws Exception{
        send("Access denied.");send("{'js':{'token':'fixture'}}");send("{'js':{'status':1}}");p.connect();
    }
    @Test(expected=Portal.Problem.class) public void invalid()throws Exception{
        new Portal("https://example.com","wrong","");
    }

    @Test public void firstPageOpensBeforeMore()throws Exception{
        p.close();
        p=new Portal(server.url("/stalker_portal/c").toString(),"00:00:00:00:00:01","");
        send("{'js':[]}");send("{'js':{'data':[]}}");
        send("{'js':{'total_items':2,'data':[{'id':1,'name':'A'}]}}");
        send("{'js':{'total_items':2,'data':[{'id':2,'name':'B'}]}}");
        assertEquals("A",p.connect().get(0).name);
        assertEquals(3,server.getRequestCount());
        assertTrue(server.takeRequest().getPath().startsWith("/stalker_portal/server/load.php?"));
        assertEquals("B",p.more().get(0).name);
        assertEquals(0,p.nextPage);
    }
    @Test public void missingRouteFallsBack()throws Exception{
        server.enqueue(new MockResponse().setResponseCode(404));
        send("{'js':[]}");send("{'js':[{'id':1,'name':'A'}]}");
        assertEquals(1,p.connect().size());
        assertTrue(p.endpoint.endsWith("/server/load.php"));
    }
    @Test public void protectedChannelsAfterOpenGroups()throws Exception{
        send("{'js':[]}");send("Authorization failed.");
        send("{'js':{'token':'fixture','random':'test'}}");send("{'js':{'status':0}}");
        send("{'js':[{'id':1,'name':'A'}]}");
        assertEquals(1,p.connect().size());
        assertEquals(5,server.getRequestCount());
    }

    @Test public void stockCounterTriggersHandshake()throws Exception{
        p.close();
        p=new Portal(server.url("/stalker_portal/c").toString(),"00:00:00:00:00:01","");
        send("Authorization failed. 75");
        send("{'js':{'token':'fixture','random':'abc123','not_valid':1}}");
        send("{'js':{'status':0}}");send("{'js':[{'id':'1','title':'Sports'}]}");
        send("{'js':{'total_items':6731,'data':[{'id':1,'name':'A','tv_genre_id':1}]}}");
        assertEquals("Sports",p.connect().get(0).group);
        assertEquals(5,server.getRequestCount());
        assertEquals(2,p.nextPage);
        for(String action:new String[]{"get_genres","handshake","get_profile","get_genres","get_ordered_list"}){
            RecordedRequest r=server.takeRequest();
            assertEquals("/stalker_portal/server/load.php",r.getRequestUrl().encodedPath());
            assertEquals(action,r.getRequestUrl().queryParameter("action"));
            if(action.equals("get_profile")){
                assertEquals("Bearer fixture",r.getHeader("Authorization"));
                assertEquals("1",r.getRequestUrl().queryParameter("not_valid_token"));
                assertTrue(r.getRequestUrl().queryParameter("metrics").contains("abc123"));
            }
        }
    }
    @Test public void anchoredAuthReplies(){
        assertTrue(Portal.authReply("Authorization failed. 808\r\n"));
        assertTrue(Portal.authReply("Authorization failed."));
        assertTrue(Portal.authReply("Unauthorized request."));
        assertFalse(Portal.authReply("<html>Authorization failed. 75</html>"));
        assertFalse(Portal.authReply("Authorization failed. unrelated text"));
        assertFalse(Portal.authReply("Access denied. 75"));
    }
    @Test public void renewOnCounterDuringSession()throws Exception{
        send("Authorization failed. 75");send("{'js':{'token':'first'}}");send("{'js':{'status':0}}");
        send("{'js':[]}");send("{'js':{'total_items':2,'data':[{'id':1}]}}");
        assertEquals(1,p.connect().size());
        send("Authorization failed. 98");send("{'js':{'token':'second'}}");send("{'js':{'status':0}}");
        send("{'js':{'total_items':2,'data':[{'id':2}]}}");
        assertEquals("2",p.more().get(0).id);assertEquals("second",p.token);
    }

    @Test public void fallbackForBulkOnlyPortal()throws Exception{
        send("Authorization failed. 17");send("{'js':{'token':'fixture'}}");send("{'js':{'status':0}}");
        send("{'js':[]}");server.enqueue(new MockResponse().setResponseCode(404));
        send("{'js':{'data':[{'id':9,'name':'Bulk'}]}}");
        assertEquals("Bulk",p.connect().get(0).name);assertEquals(0,p.nextPage);
    }
    private void beginGroups()throws Exception{
        send("{'js':[{'id':'*','title':'All'},{'id':8,'title':'Hindi'},{'id':2,'title':'Hindi'},{'id':'9','title':'Hidden','censored':1}]}");
        send("{'js':[{'id':1,'name':'News','tv_genre_id':2},{'id':2,'tv_genre_id':9}]}");
        assertEquals(1,p.connect().size());
        server.takeRequest();server.takeRequest();
    }
    @Test public void liveGroupsAvailableBeforeBackgroundFill()throws Exception{
        send("Authorization failed. 75");send("{'js':{'token':'x'}}");send("{'js':{'status':0}}");
        send("{'js':[{'id':'8','title':'Hindi'},{'id':42,'title':'Gujarati'}]}");
        send("{'js':{'total_items':100,'data':[{'id':1,'name':'News','tv_genre_id':8}]}}");
        p.connect();for(int i=0;i<5;i++)server.takeRequest();
        assertEquals(Arrays.asList("8","42"),new ArrayList<>(p.categories(Portal.LIVE).keySet()));
        send("{'js':{'total_items':'41','max_page_items':'14','data':[{'id':36,'name':'Music','tv_genre_id':'42'}]}}");
        Portal.Page page=p.listing(Portal.LIVE,"42","Music",3);
        assertEquals("Gujarati",page.items.get(0).group);assertEquals("42",page.items.get(0).categoryId);
        assertEquals(41,page.total);assertFalse(page.hasMore);
        okhttp3.HttpUrl url=server.takeRequest().getRequestUrl();
        assertEquals("42",url.queryParameter("category"));assertEquals("42",url.queryParameter("genre"));
        assertEquals("Music",url.queryParameter("search"));assertEquals("3",url.queryParameter("p"));
        assertEquals(2,p.nextPage);assertEquals(100,p.total);assertEquals(1,p.seen.size());
    }
    @Test public void preserveOrderDuplicateLabelsAndRestrictions()throws Exception{
        beginGroups();
        assertEquals(Arrays.asList("8","2"),new ArrayList<>(p.categories(Portal.LIVE).keySet()));
        assertTrue(p.listing(Portal.LIVE,"9","",1).items.isEmpty());
        assertEquals(2,server.getRequestCount());
    }
    @Test public void independentLibraryCategoriesAndPosterResolution()throws Exception{
        beginGroups();
        send("{'js':{'data':[{'id':8,'title':'Drama'},{'id':3,'title':'Comedy'}]}}");
        send("{'js':[{'category_id':'8','category_name':'Mystery'}]}");
        assertEquals("Drama",p.categories(Portal.MOVIE).get("8"));
        assertEquals("Mystery",p.categories(Portal.SERIES).get("8"));
        assertEquals("Drama",p.categories(Portal.MOVIE).get("8"));
        for(String kind:new String[]{"vod","series"}){
            okhttp3.HttpUrl url=server.takeRequest().getRequestUrl();
            assertEquals("get_categories",url.queryParameter("action"));assertEquals(kind,url.queryParameter("type"));
        }
        send("{'js':{'total_items':3,'max_page_items':2,'data':[{'id':'7','cover':'null','screenshot_uri':'/pics/A B.jpg'},{'id':6,'locked':true}]}}");
        Portal.Page page=p.listing(Portal.MOVIE,"8","A & B",1);
        assertEquals(3,page.total);assertTrue(page.hasMore);assertEquals(1,page.items.size());
        assertEquals(server.url("/pics/A%20B.jpg").toString(),page.items.get(0).art);
        assertEquals("Drama",page.items.get(0).group);
        okhttp3.HttpUrl url=server.takeRequest().getRequestUrl();
        assertEquals("8",url.queryParameter("category"));assertEquals("0",url.queryParameter("genre"));
        assertEquals("A & B",url.queryParameter("search"));
        send("{'js':[{'id':7,'category_id':8,'logo':'//cdn.example/cover.jpg'}]}");
        Portal.Item series=p.listing(Portal.SERIES,"8","",1).items.get(0);
        assertEquals("Mystery",series.group);assertEquals("http://cdn.example/cover.jpg",series.art);
        assertNull(server.takeRequest().getRequestUrl().queryParameter("genre"));
    }
    @Test public void artIgnoresCredentialsAndNonWebUris()throws Exception{
        org.json.JSONObject d=new org.json.JSONObject();
        d.put("cover","file:///unsafe");d.put("screenshot_uri","https://name:secret@example.test/img");
        d.put("logo","data:image/png;base64,abcd");d.put("poster_url","pics/jpg");
        assertEquals(server.url("/pics/jpg").toString(),Portal.artwork(server.url("/"),d));
    }
    private void startBulk()throws Exception{
        send("Authorization failed. 75");send("{'js':{'token':'x'}}");send("{'js':{'status':0}}");
        send("{'js':[{'id':'8','title':'Hindi'}]}");
        send("{'js':{'total_items':3,'data':[{'id':1,'tv_genre_id':8}]}}");
        p.connect();
    }
    @Test public void streamBulkWithDedupAndLockedFiltering()throws Exception{
        startBulk();
        send("{'js':{'data':[{'id':1},{'id':2,'name':'News','tv_genre_id':8,'cmd':'ffmpeg a','unused':['ignore']},{'id':2},{'id':3,'locked':1}]}}");
        List<Portal.Item> items=p.bulkRemaining();
        assertEquals(1,items.size());assertEquals("Hindi",items.get(0).group);assertEquals("ffmpeg a",items.get(0).cmd);
        assertFalse(items.get(0).data.has("unused"));assertEquals(0,p.nextPage);
    }
    @Test public void partialBulkPreservesCursor()throws Exception{
        startBulk();
        send("{'js':{'data':[{'id':1},{'id':2}]}}");
        assertTrue(p.bulkRemaining().isEmpty());assertEquals(2,p.nextPage);assertEquals(1,p.seen.size());
        send("{'js':{'total_items':3,'data':[{'id':2},{'id':3}]}}");
        assertEquals(2,p.more().size());assertEquals(0,p.nextPage);
    }
    @Test public void malformedBulkLeavesCursor()throws Exception{
        startBulk();send("{'js':{'data':[{'id':1},{'id':2},{'id':3}]}");
        try{p.bulkRemaining();fail("Truncated JSON cannot be committed");}
        catch(java.io.IOException expected){assertEquals(2,p.nextPage);assertEquals(1,p.seen.size());}
    }
    @Test public void largeCatalogStreamsWithoutRetainingNoise()throws Exception{
        startBulk();
        p.total=6731;
        char[] noise=new char[1300];
        Arrays.fill(noise,'x');
        okio.Buffer payload=new okio.Buffer().writeUtf8("{\"js\":{\"data\":[");
        String blob=new String(noise);
        for(int i=1;i<=p.total;i++){
            if(i!=1)payload.writeUtf8(",");
            payload.writeUtf8("{\"id\":").writeDecimalLong(i)
                .writeUtf8(",\"tv_genre_id\":8,\"name\":\"News\",\"cmd\":\"ffmpeg station\",\"unused\":\"")
                .writeUtf8(blob).writeUtf8("\"}");
        }
        payload.writeUtf8("]}}");assertTrue(payload.size()>8*1024*1024);
        server.enqueue(new MockResponse().setBody(payload));
        List<Portal.Item> items=p.bulkRemaining();
        assertEquals(6730,items.size());assertEquals("6731",items.get(items.size()-1).id);
        assertEquals("Hindi",items.get(0).group);assertFalse(items.get(0).data.has("unused"));
        assertEquals(0,p.nextPage);
    }

    @Test public void providerCountsPlaceholderAndRestrictedRows()throws Exception{
        startBulk();
        send("{'js':{'total_items':'5','data':[{'id':1},{'id':2,'name':'Music','tv_genre_id':'8','cur_playing':'Song Show'},{'id':3},{'id':4,'censored':1}]}}");
        List<Portal.Item> items=p.bulkRemaining();
        assertEquals(2,items.size());assertEquals(3,p.total);assertEquals(0,p.nextPage);
        assertEquals("Song Show",items.get(0).now);assertTrue(items.get(0).matches("Hindi Show"));
        send("{'js':{'data':[{'id':'2','name':'Music','tv_genre_id':8}]}}");
        Portal.Item same=p.listing(Portal.LIVE,"8","",1).items.get(0);
        assertEquals(items.get(0),same);assertEquals(items.get(0).hashCode(),same.hashCode());
    }
    @Test public void partialDeclaredListDoesNotReplaceCursor()throws Exception{
        startBulk();
        send("{'js':{'total_items':7,'data':[{'id':1},{'id':2},{'id':3}]}}");
        assertTrue(p.bulkRemaining().isEmpty());assertEquals(2,p.nextPage);
    }

    @Test public void limitsOnlyFromPositiveProfileValues()throws Exception{
        assertEquals(0,p.streamLimit);
        beginGroups();
        for(String field:new String[]{"max_connections","max_streams","max_simultaneous_streams"}){
            send("{'js':{'status':0,'"+field+"':'2'}}");
            p.profile("fixture",false);assertEquals(2,p.streamLimit);
        }
        send("{'js':{'status':0,'user_info':{'max_connections':4}}}");
        p.profile("fixture",false);assertEquals(4,p.streamLimit);
        send("{'js':{'status':0,'max_devices':1,'active_cons':1,'max_connections':0,'max_streams':-1,'max_simultaneous_streams':1.5}}");
        p.profile("fixture",false);assertEquals(0,p.streamLimit);
        send("{'js':{'status':0,'max_streams':'4294967297','max_connections':'unlimited'}}");
        p.profile("fixture",false);assertEquals(0,p.streamLimit);
    }
    @Test public void deniedProfileDoesNotSupplyLimit()throws Exception{
        beginGroups();
        send("{'js':{'status':1,'max_connections':1}}");
        try{p.profile("fixture",false);fail("Blocked profile");}
        catch(Portal.Problem expected){assertEquals(0,p.streamLimit);}
    }
    private Portal.Item linkTarget()throws Exception{
        send("{'js':[]}");send("{'js':[{'id':1,'cmd':'https://example.org/live'}]}");
        return p.connect().get(0);
    }
    @Test public void explicitLinkRefusalStopsDirectFallback()throws Exception{
        Portal.Item target=linkTarget();
        send("{'js':{'error':'MAX_CONNECTIONS_EXCEEDED'}}");
        send("{'error_code':'stream_limit_reached','js':null}");
        send("Too many simultaneous streams.");
        server.enqueue(new MockResponse().setResponseCode(403).setBody("{\"js\":{\"msg\":\"Maximum number of connections reached\"}}"));
        for(int i=0;i<4;i++){
            try{p.resolve(target,"");fail("Refusal must propagate");}
            catch(Portal.StreamLimit expected){assertEquals(0,p.streamLimit);}
        }
        assertEquals(6,server.getRequestCount());
    }
    @Test public void ordinaryFailuresAndLinkUrlsAreNotStreamLimits()throws Exception{
        Portal.Item target=linkTarget();
        send("{'js':{'message':'Too many requests','error':'Connection refused'}}");
        server.enqueue(new MockResponse().setResponseCode(404).setBody("Unknown action."));
        send("<html>Stream limit reached</html>");
        send("{'js':{'error':'max_devices_exceeded'}}");
        for(int i=0;i<4;i++)assertEquals(target.cmd,p.resolve(target,""));
        send("{'js':{'cmd':'https://example.org/stream_limit_reached'}}");
        assertEquals("https://example.org/stream_limit_reached",p.resolve(target,""));
        assertEquals(0,p.streamLimit);
    }

    @Test public void linkErrorsRetainHttpStatusWithoutFallback()throws Exception{
        send("{'js':[]}");send("{'js':[{'id':1,'cmd':'ffmpeg http://localhost/ch/7'}]}");
        Portal.Item target=p.connect().get(0);
        server.enqueue(new MockResponse().setResponseCode(502));
        try{p.resolve(target,"");fail("Expected original link failure");}
        catch(Portal.Status status){assertEquals(502,status.code);}
    }
    @Test public void linkDeniedStatusDoesNotImplyAccountLimitOrUseFallback()throws Exception{
        Portal.Item target=linkTarget();
        for(int code:new int[]{402,429,451}){
            server.enqueue(new MockResponse().setResponseCode(code).setBody("Try later."));
            try{p.resolve(target,"");fail("No direct fallback permitted");}
            catch(Portal.Status status){assertEquals(code,status.code);}
        }
        assertEquals(0,p.streamLimit);
    }
}
