package pl.lokos.core.manager;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class IdleClockTest {
    private static final long MIN=60_000L;
    private final UUID id=UUID.randomUUID();
    private boolean idle(IdleClock c,long now){return IdleNotice.idleAt(c.lastActive(id,now),now);}
    @Test void aClickerOrAPoolKeepsThePlayerActiveForAQuarterOnly(){
        var c=new IdleClock();c.start(id,0);
        for(long t=0;t<14*MIN;t+=500){c.anything(id,t);assertFalse(idle(c,t));}
        for(long t=14*MIN;t<40*MIN;t+=500)c.anything(id,t);
        assertTrue(idle(c,16*MIN));assertTrue(idle(c,40*MIN));
        c.person(id,40*MIN);assertFalse(idle(c,41*MIN));
    }
    @Test void slowMouseMovesAddUpAndShakesDoNot(){
        var c=new IdleClock();c.start(id,0);
        c.camera(id,10,0,1);
        for(int i=1;i<200;i++)assertFalse(c.camera(id,10+(i%2)*1.5f,(i%3)*.5f,i));
        assertTrue(idle(c,6*MIN));
        boolean turned=false;for(int i=0;i<10;i++)turned|=c.camera(id,10+i*.8f,0,6*MIN);
        assertTrue(turned);assertFalse(idle(c,7*MIN));
        assertFalse(c.camera(id,c.camera(id,359,0,7*MIN)?1:1,0,7*MIN)); // 359 and 1 degree are neighbours
    }
    @Test void differentSlotsAreAPersonTheSameOneIsNot(){
        var c=new IdleClock();c.start(id,0);
        for(long t=0;t<=30*MIN;t+=1000)c.slot(id,(int)(t/1000)%5,t);
        assertFalse(idle(c,30*MIN));
        for(long t=30*MIN;t<=60*MIN;t+=1000)c.slot(id,3,t);
        assertTrue(idle(c,60*MIN));
    }
    @Test void silenceIsAwayAfterFiveMinutes(){
        var c=new IdleClock();c.start(id,0);assertFalse(idle(c,5*MIN-1));assertTrue(idle(c,5*MIN));
        c.forget(id);assertFalse(c.known(id));
    }
}
