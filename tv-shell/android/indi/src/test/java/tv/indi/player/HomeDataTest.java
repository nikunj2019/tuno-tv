package tv.indi.player;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;
import okhttp3.mockwebserver.*;
import org.json.JSONObject;
import org.junit.*;

import static org.junit.Assert.*;
import static tv.indi.player.Portal.*;

/** Home data behavior, using loopback catalogs and an in-memory preferences stand-in. */
public class HomeDataTest {
    private MockWebServer server;
    private Portal portal;

    private void start()throws Exception{
        server=new MockWebServer();
        server.start();
        portal=new Portal(server.url("/c/").toString(),"00:00:00:00:00:01","");
    }
    private void send(String json){
        server.enqueue(new MockResponse().setBody(json.replace('\'','"')));
    }
    @After public void close()throws Exception{
        if(portal!=null)portal.close();
        if(server!=null)server.shutdown();
    }
    private static Item title(String type,String id,String group,String name)throws Exception{
        return new Item(type,new JSONObject().put("id",id).put("name",name)
            .put("category_id",group).put("cmd","https://example.invalid/play")
            .put("poster_url","https://example.invalid/picture"),Collections.emptyMap());
    }

    @Test public void shortcutLanguagesLeaveCustomLabelsIntact(){
        assertEquals("Hindi",Grouping.family("HINDI DUB | SOUTH MOVIES 4K"));
        assertEquals("Hindi",Grouping.family("हिंदी / NEWS"));
        assertEquals("Gujarati",Grouping.family("ગુજરાતી 24x7"));
        assertEquals("Punjabi",Grouping.family("Panjabi TV"));
        assertEquals("Sports",Grouping.family("Sports | Cricket"));
        assertEquals("School 17 • Panthers",Grouping.family(" School 17 • Panthers "));
        assertEquals("",Grouping.family(null));
        assertTrue(Grouping.sports("HINDI • CRICKET"));
        assertFalse(Grouping.sports("TRANSPORT"));
        assertTrue(Grouping.shows("Documentary TV Shows"));
        assertFalse(Grouping.shows("MOVIES | CAM"));
    }

    @Test public void unavailablePreferencesDoNotInventGroups(){
        List<String> shown=Arrays.asList("Hindi","Sports","Local","Gujarati");
        Set<String> preferred=new HashSet<>(Arrays.asList("Gujarati","English","Sports"));
        assertEquals(Arrays.asList("Sports","Gujarati","Hindi","Local"),Grouping.promote(shown,preferred));
        assertEquals(shown,Grouping.promote(shown,Collections.emptySet()));
        assertTrue(Grouping.promote(Collections.emptyList(),preferred).isEmpty());
    }

    @Test public void historyKeepsOnlyLatestEpisodeAndNoPlaybackUrl()throws Exception{
        Item series=title(SERIES,"55","2","Garden");
        Item season=title(SERIES,"500","2","Season 1");
        Item movie=title(MOVIE,"55","2","Same provider ID");
        String encoded=History.bump("[]",series,season,"2",true);
        encoded=History.bump(encoded,movie,movie,"",true);
        encoded=History.bump(encoded,series,season,"5",true);
        assertFalse(encoded.contains("example.invalid"));
        List<History.Record> rows=History.read(encoded);
        assertEquals(2,rows.size());
        assertTrue(rows.get(0).matches(series));
        assertEquals("500",rows.get(0).season);
        assertEquals("5",rows.get(0).episode);
        assertTrue(rows.get(1).matches(movie));
        assertFalse(rows.get(0).matches(movie));
        assertFalse(rows.get(0).matches(title(SERIES,"55","3","Garden")));
        rows=History.read(History.bump(encoded,series,season,"5",false));
        assertEquals(1,rows.size());assertTrue(rows.get(0).matches(movie));
    }

    @Test public void historyRecoversFromCorruptionAndCapsRecentItems()throws Exception{
        assertTrue(History.read("broken").isEmpty());
        String history="bad data";
        for(int i=0;i<=History.LIMIT;i++){
            Item channel=title(LIVE,""+i,"7","Channel name");
            history=History.bump(history,channel,channel,"",true);
        }
        assertFalse(history.contains("Channel name"));
        List<History.Record> records=History.read(history);
        assertEquals(History.LIMIT,records.size());
        assertEquals(""+History.LIMIT,records.get(0).id);
        assertEquals("1",records.get(records.size()-1).id);
    }

    // Android's local unit-test stub supplies the interfaces but no preferences implementation.
    private static SharedPreferences prefs(Map<String,Object> values){
        ClassLoader loader=HomeDataTest.class.getClassLoader();
        Object editor=Proxy.newProxyInstance(loader,new Class<?>[]{SharedPreferences.Editor.class},(self,m,a)->{
            switch(m.getName()){
                case "putString":case "putLong":values.put((String)a[0],a[1]);return self;
                case "apply":return null;
                default:throw new AssertionError(m.getName());
            }
        });
        return (SharedPreferences)Proxy.newProxyInstance(loader,new Class<?>[]{SharedPreferences.class},(self,m,a)->{
            switch(m.getName()){
                case "getString":return values.containsKey(a[0])?values.get(a[0]):a[1];
                case "edit":return editor;
                default:throw new AssertionError(m.getName());
            }
        });
    }

    @Test public void resumeTimesStayPerAccountAndUnknownDurationDoesNotOverwrite()throws Exception{
        Map<String,Object> saved=new HashMap<>();
        SharedPreferences pref=prefs(saved);
        Item parent=title(SERIES,"8","10","Mystery"),episode=title(SERIES,"25","10","Season two");
        History.save(pref,"account1.",parent,episode,"3",12000,60000);
        History.save(pref,"account2.",parent,episode,"3",5000,60000);
        History.save(pref,"account1.",parent,episode,"3",0,-1);
        assertEquals(12000L,saved.get("account1.position.series.25.3"));
        assertEquals(60000L,saved.get("account1.duration.series.25.3"));
        assertEquals(200L,saved.get("account1.progress.series.8"));
        History.save(pref,"account1.",parent,episode,"3",0,60000);
        assertTrue(History.read((String)saved.get("account1.continue")).isEmpty());
        assertEquals(5000L,saved.get("account2.position.series.25.3"));
        assertEquals(1,History.read((String)saved.get("account2.continue")).size());
        Item channel=title(LIVE,"25","10","News");
        History.save(pref,"account1.",channel,channel,"",0,0);
        assertTrue(History.read((String)saved.get("account1.recent")).get(0).matches(channel));
        assertFalse(saved.containsKey("account1.position.itv.25."));
    }

    @Test public void groupAvailabilityTracksSyncAndPreservesIdsAcrossMedia()throws Exception{
        start();
        send("{'js':[{'id':1,'title':'Gujarati 24x7'},{'id':2,'title':'Custom'},{'id':3,'title':'Custom'}]}");
        send("{'js':[{'id':7,'tv_genre_id':1},{'id':8,'tv_genre_id':3}]}");
        List<Item> channels=portal.connect();
        LibraryRows rows=new LibraryRows(portal);
        rows.live(channels,true);
        assertEquals(3,rows.all(Collections.emptySet()).size());
        rows.live(channels,false);
        assertEquals(2,rows.all(Collections.emptySet()).size());
        LibraryRows.Batch movies=new LibraryRows.Batch();
        movies.labels=new LinkedHashMap<>();
        movies.labels.put("1","Hindi TV Shows");movies.labels.put("2","FOR ADULTS");
        rows.add(MOVIE,movies);
        assertTrue(rows.has(SERIES)); // Video Club exposes shows under Movies.
        List<LibraryRows.Group> groups=rows.all(new HashSet<>(Arrays.asList("vod.1","itv.2","vod.2")));
        assertEquals(3,groups.size());
        assertEquals("vod.1",groups.get(0).key);assertEquals("Hindi",groups.get(0).family);
        assertEquals("itv.1",groups.get(1).key);assertEquals("Gujarati 24x7",groups.get(1).title);
        assertEquals("Custom",groups.get(2).family);assertEquals("itv.3",groups.get(2).key);
    }

    @Test public void fetchSkipsDeniedPagesBeforeShowingVisibleItems()throws Exception{
        start();
        portal.configure(Collections.singleton("vod.6"),true);
        send("{'js':[]}");send("{'js':[{'id':1}]}");portal.connect();
        LibraryRows rows=new LibraryRows(portal);
        send("{'js':[{'id':6,'title':'Hidden'},{'id':7,'title':'Drama'}]}");
        send("{'js':{'total_items':2,'max_page_items':1,'data':[{'id':10,'category_id':6}]}}");
        send("{'js':{'total_items':2,'max_page_items':1,'data':[{'id':11,'category_id':7}]}}");
        rows.add(MOVIE,rows.fetch(MOVIE));
        assertTrue(rows.has(MOVIE));assertFalse(rows.has(SERIES));
        assertFalse(rows.error);assertEquals(1,rows.items(MOVIE).size());
        assertEquals(Collections.singleton("vod.11"),rows.validated.keySet());
        assertEquals(5,server.getRequestCount());
    }

    @Test public void fetchFallsBackToScopedRequestAndHandlesMissingOrDisabledGroups()throws Exception{
        start();send("{'js':[]}");send("{'js':[{'id':1}]}");portal.connect();
        LibraryRows rows=new LibraryRows(portal);
        send("{'js':[{'id':8,'title':'Hidden','disabled':1},{'id':9,'title':'Custom'}]}");
        send("{'js':{'total_items':1,'data':[{'id':10}]}}");
        send("{'js':{'total_items':1,'data':[{'id':11,'name':'Scoped'}]}}");
        rows.add(MOVIE,rows.fetch(MOVIE));
        assertEquals("9",rows.items(MOVIE).get(0).categoryId);
        assertEquals("Scoped",rows.items(MOVIE).get(0).name);
        send("{'js':[{'id':5,'title':'Secret','locked':true}]}");
        rows.add(SERIES,rows.fetch(SERIES));
        assertFalse(rows.has(SERIES));assertFalse(rows.error);
        assertEquals(6,server.getRequestCount());
    }

    @Test public void ungroupedTitlesRemainAvailableAndErrorsStaySeparate()throws Exception{
        start();send("{'js':[]}");send("{'js':[{'id':1}]}");portal.connect();
        LibraryRows rows=new LibraryRows(portal);
        send("{'js':[]}");send("{'js':[{'id':12,'name':'Ungrouped show'}]}");
        rows.add(SERIES,rows.fetch(SERIES));
        assertTrue(rows.has(SERIES));assertTrue(rows.groups.get(SERIES).isEmpty());
        server.enqueue(new MockResponse().setResponseCode(500));
        rows.add(MOVIE,rows.fetch(MOVIE));
        assertTrue(rows.error);assertFalse(rows.has(MOVIE));
        assertTrue(rows.has(SERIES));
    }

    @Test public void historyRequiresPortalMatchAndSkipsRevocations()throws Exception{
        start();
        send("{'js':[]}");send("{'js':[{'id':1}]}");portal.connect();
        send("{'js':[{'id':2,'title':'Movies'},{'id':4,'title':'Unlisted','disabled':true}]}");
        portal.categories(MOVIE);
        LibraryRows rows=new LibraryRows(portal);
        Item known=title(MOVIE,"9","2","Known");
        Item revoked=title(MOVIE,"10","4","Revoked");
        Item fresh=title(MOVIE,"11","2","Match");
        Item other=title(MOVIE,"12","2","Other");
        String encoded="[]";
        for(Item item:Arrays.asList(other,fresh,revoked,known))encoded=History.bump(encoded,item,item,"",true);
        send("{'js':[{'id':11,'name':'Match','category_id':2}]}");
        send("{'js':[{'id':13,'name':'Other','category_id':2}]}");
        List<Item> found=rows.verifyHistory(History.read(encoded),Collections.singletonMap(known.key(),known));
        assertEquals(1,found.size());assertTrue(found.get(0).key().equals(fresh.key()));
        assertEquals(5,server.getRequestCount());
    }
}
