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
}
