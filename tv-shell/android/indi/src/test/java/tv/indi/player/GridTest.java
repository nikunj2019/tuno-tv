package tv.indi.player;
import org.junit.Test;
import static org.junit.Assert.*;
public class GridTest {
    @Test public void navigation(){
        assertEquals(1,Grid.move(0,22,4));
        assertEquals(3,Grid.move(1,20,4));
        assertEquals(2,Grid.move(3,21,4));
        assertEquals(0,Grid.move(2,19,4));
        for(int n:new int[]{2,4})for(int i=0;i<n;i++)for(int k=19;k<23;k++)
            assertTrue(Grid.move(i,k,n)>=0&&Grid.move(i,k,n)<n);
    }

    @Test public void canvasMatchesWindow(){
        assertEquals(540,Grid.logicalHeight(1920,1080));
        assertEquals(540,Grid.logicalHeight(3840,2160));
        assertEquals(540,Grid.logicalHeight(2560,1080));
        assertEquals(720,Grid.logicalHeight(1440,1080));
        assertEquals(865,Grid.logicalHeight(1536,1384));
        assertEquals(1065,Grid.logicalHeight(1384,1536));
    }
    @Test public void splitFitsDisplay(){
        assertFalse(Grid.stacked(1920,1080));
        assertTrue(Grid.stacked(1536,1384));
        Grid.Rect second=Grid.pane(1,2,1536,1384);
        assertEquals(0,second.x);
        assertEquals(692,second.y);
        assertEquals(1,Grid.move(0,20,2,true));
        assertEquals(0,Grid.move(1,19,2,true));
        assertEquals(1,Grid.move(0,22,2,true));
    }
    @Test public void exactPixelsOnEveryDisplay(){
        for(int[] size:new int[][]{{1920,1080},{1536,1384},{2560,1080},{1281,721},{1384,1536}}){
            int w=size[0],h=size[1];
            for(int n:new int[]{1,2,4}){
                long area=0;
                for(int i=0;i<n;i++){
                    Grid.Rect p=Grid.pane(i,n,w,h);
                    assertTrue(p.x>=0&&p.y>=0&&p.x+p.w<=w&&p.y+p.h<=h);
                    assertTrue(p.contains(p.x,p.y));
                    assertFalse(p.contains(p.x+p.w,p.y+p.h));
                    for(int j=0;j<i;j++){
                        Grid.Rect q=Grid.pane(j,n,w,h);
                        assertTrue(p.x>=q.x+q.w||q.x>=p.x+p.w||p.y>=q.y+q.h||q.y>=p.y+p.h);
                    }
                    area+=(long)p.w*p.h;
                }
                assertEquals((long)w*h,area);
            }
        }
    }
}
