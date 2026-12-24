package tv.indi.player;

import static org.junit.Assert.*;
import org.junit.Test;

public class MixPolicyTest {
    @Test public void eachTileHasTwoRetries(){
        for(int tile=0;tile<4;tile++){
            assertTrue(MixPolicy.retry(true,1));
            assertTrue(MixPolicy.retry(true,2));
            assertFalse(MixPolicy.retry(true,3));
        }
    }
    @Test public void reconnectOffRequiresManualRetry(){
        for(int n=0;n<5;n++)assertFalse(MixPolicy.retry(false,n));
    }
}
