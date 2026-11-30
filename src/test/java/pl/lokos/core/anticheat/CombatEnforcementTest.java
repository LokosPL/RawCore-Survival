package pl.lokos.core.anticheat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CombatEnforcementTest {
    @Test void legitimateHitAndQuickSingleFlickAreNeverRejected(){
        var model=new CombatEnforcement();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        long t=1_000_000;
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t,15,3.1,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+100,135,3.0,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+200,12,3.0,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+300,120,3.0,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+400,14,3.0,true));
    }

    @Test void threeRepeatedDirectHitsFacingBackwardsAreBlocked(){
        var model=new CombatEnforcement();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        long t=2_000_000;
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t,130,3,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+250,130,3,true));
        assertEquals(CombatEnforcement.Signal.REPEATED_OFF_AXIS,
                model.hit(a,b,t+500,130,3,true));
    }

    @Test void hittingSeveralDifferentTargetsBehindCameraIsBlocked(){
        var model=new CombatEnforcement();UUID a=UUID.randomUUID();
        long t=3_000_000;
        assertEquals(CombatEnforcement.Signal.NONE,
                model.hit(a,UUID.randomUUID(),t,140,3,true));
        assertEquals(CombatEnforcement.Signal.NONE,
                model.hit(a,UUID.randomUUID(),t+200,140,3,true));
        assertEquals(CombatEnforcement.Signal.IMPOSSIBLE_MULTI_TARGET,
                model.hit(a,UUID.randomUUID(),t+400,140,3,true));
    }

    @Test void pingLagExemptionsAndOldStrikesReset(){
        var model=new CombatEnforcement();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        long t=4_000_000;
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t,130,4,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+100,130,4,false));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+200,130,4,true));
        assertEquals(CombatEnforcement.Signal.NONE,model.hit(a,b,t+4000,130,4,true));
    }
}
