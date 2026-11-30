package pl.lokos.core.crates;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AfkSlimeBouncePolicyTest {
    private static boolean allowed(boolean inAfk,boolean slime,boolean grounded,
                                   boolean active,boolean sneak,double y,long tick,long previous){
        return AfkSlimeBouncePolicy.shouldBounce(inAfk,slime,grounded,active,sneak,y,tick,previous);
    }
    @Test void onlyStandingOnSlimeInAfkCanBounce(){
        assertTrue(allowed(true,true,true,true,false,0.0,20,0));
        assertFalse(allowed(false,true,true,true,false,0.0,20,0));
        assertFalse(allowed(true,false,true,true,false,0.0,20,0));
        assertFalse(allowed(true,true,false,true,false,0.0,20,0));
        assertFalse(allowed(true,true,true,false,false,0.0,20,0));
        assertFalse(allowed(true,true,true,true,true,0.0,20,0));
        assertFalse(allowed(true,true,true,true,false,0.2,20,0));
    }
    @Test void cooldownPreventsRapidReaccelerationOnLanding(){
        assertFalse(allowed(true,true,true,true,false,0.0,15,0));
        assertTrue(allowed(true,true,true,true,false,0.0,16,0));
        assertFalse(allowed(true,true,true,true,false,0.0,24,16));
        assertTrue(allowed(true,true,true,true,false,0.0,32,16));
        assertTrue(AfkSlimeBouncePolicy.UPWARD_VELOCITY>0.0);
        assertTrue(AfkSlimeBouncePolicy.UPWARD_VELOCITY<0.42);
    }
}
