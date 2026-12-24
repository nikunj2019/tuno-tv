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
}
