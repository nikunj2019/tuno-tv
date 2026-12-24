package tv.indi.player;

import static org.junit.Assert.*;
import org.junit.Test;

public class MixPolicyTest {
    @Test public void unknownIsSelectableAndDefaultConservative(){
        assertTrue(MixPolicy.useOne(0,4,true));
        assertFalse(MixPolicy.useOne(0,4,false));
        assertFalse(MixPolicy.mustUseOne(0,4));
    }
    @Test public void respectKnownAllowance(){
        assertTrue(MixPolicy.useOne(1,2,false));
        assertTrue(MixPolicy.useOne(2,4,false));
        assertFalse(MixPolicy.useOne(2,2,false));
        assertTrue(MixPolicy.useOne(4,4,true));
        assertFalse(MixPolicy.useOne(4,4,false));
    }
    @Test public void exactlyOneActiveSlot(){
        for(int current=0;current<4;current++){
            for(int i=0;i<4;i++){
                assertEquals(current==i,MixPolicy.eligible(true,current,i));
                assertTrue(MixPolicy.eligible(false,current,i));
            }
        }
    }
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
