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
        send("{'js':[]}");send("{'js':{'data':[]}}");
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
}
