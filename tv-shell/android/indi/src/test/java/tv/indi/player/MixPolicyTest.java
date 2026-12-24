package tv.indi.player;

import static org.junit.Assert.*;
import org.junit.Test;

public class MixPolicyTest {
    @Test public void retriesStayOutOfTheGrid(){
        for(int n=0;n<4;n++){
            assertFalse(MixPolicy.retry(true,true,true,n));
            assertFalse(MixPolicy.retry(false,false,true,n));
            assertFalse(MixPolicy.retry(false,true,false,n));
            assertEquals(n<2,MixPolicy.retry(false,true,true,n));
        }
    }
    @Test public void avoidMislabelingDenials(){
        for(int c:new int[]{401,403,404,410,429}){
            assertFalse(MixPolicy.retryHttp(c));
            assertTrue(MixPolicy.httpText(c).contains("HTTP "+c));
            assertFalse(MixPolicy.httpText(c).contains("stream limit"));
        }
        assertTrue(MixPolicy.retryHttp(503));
    }
}
