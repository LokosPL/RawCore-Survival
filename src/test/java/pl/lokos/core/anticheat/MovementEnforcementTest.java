package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class MovementEnforcementTest {
    @Test void normalSprintAndOrdinaryJumpDoNotCauseSetback(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=1_000_000;
        for(int i=0;i<100;i++)
            assertEquals(MovementEnforcement.Signal.NONE,
                    monitor.observe(id,at+i*50,.275,
                            i%12==0?.42:i%12==1?.33:-.11,0,
                            i%12==0,false,false));
    }
    @Test void sustainedSpeedAboveVanillaMarginIsStopped(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=2_000_000;boolean blocked=false;
        for(int i=0;i<35;i++){
            var signal=monitor.observe(id,at+i*50,.62,0,0,true,false,false);
            if(signal==MovementEnforcement.Signal.SPEED){blocked=true;break;}
        }
        assertTrue(blocked);
    }
    @Test void repeatedMidairHoverIsStoppedButNormalFallingIsNot(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=3_000_000;boolean blocked=false;
        for(int i=0;i<35;i++){
            var signal=monitor.observe(id,at+i*50,0,0,0,false,true,false);
            if(signal==MovementEnforcement.Signal.FLY_HOVER){blocked=true;break;}
        }
        assertTrue(blocked);
        monitor.clear(id);
        for(int i=0;i<40;i++)
            assertEquals(MovementEnforcement.Signal.NONE,
                    monitor.observe(id,at+4000+i*50,0,-.25,0,false,true,false));
    }
    @Test void prolongedUnassistedUpwardFlightIsStopped(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=4_000_000;boolean blocked=false;
        for(int i=0;i<18;i++){
            var signal=monitor.observe(id,at+i*50,.1,.48,0,false,true,false);
            if(signal==MovementEnforcement.Signal.FLY_ASCENT){blocked=true;break;}
        }
        assertTrue(blocked);
    }
    @Test void sprintPotionsVelocityAndLagExemptionsClearStreak(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=5_000_000;
        for(int i=0;i<7;i++)
            assertEquals(MovementEnforcement.Signal.NONE,
                    monitor.observe(id,at+i*50,.7,0,0,true,false,false));
        assertEquals(MovementEnforcement.Signal.NONE,
                monitor.observe(id,at+400,10,10,0,false,true,true));
        assertEquals(MovementEnforcement.Signal.NONE,
                monitor.observe(id,at+900,.6,0,0,true,false,false));
        assertEquals(MovementEnforcement.Signal.NONE,
                monitor.observe(id,at+3000,.6,0,0,true,false,false));
    }
    @Test void sustainedSpoofedGroundHighInAirIsEnforced(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=6_500_000;boolean blocked=false;
        for(int i=0;i<40;i++){
            var signal=monitor.observe(id,at+i*50,.1,-.15,0,true,true,false);
            if(signal==MovementEnforcement.Signal.NOFALL_GROUND_SPOOF){
                blocked=true;break;
            }
        }
        assertTrue(blocked);
        monitor.clear(id);
        for(int i=0;i<40;i++)
            assertEquals(MovementEnforcement.Signal.NONE,
                    monitor.observe(id,at+5000+i*50,.1,-.15,0,false,true,false));
    }

    @Test void groundContactNeverQualifiesAsHover(){
        var monitor=new MovementEnforcement();UUID id=UUID.randomUUID();
        long at=6_000_000;
        for(int i=0;i<100;i++)
            assertEquals(MovementEnforcement.Signal.NONE,
                    monitor.observe(id,at+i*50,0,0,0,true,false,false));
    }
}
