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
        server.takeRequest();server.takeRequest();
        assertEquals("Bearer fixture",server.takeRequest().getHeader("Authorization"));
    }
    @Test(expected=Portal.Problem.class) public void deny()throws Exception{
        send("Access denied.");send("{'js':{'token':'fixture'}}");send("{'js':{'status':1}}");p.connect();
    }
    @Test(expected=Portal.Problem.class) public void invalid()throws Exception{
        new Portal("https://example.com","wrong","");
    }
}
