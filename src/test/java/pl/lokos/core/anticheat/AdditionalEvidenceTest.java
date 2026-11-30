package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Low-trust observations must never mistake common legal actions for proof. */
class AdditionalEvidenceTest {
    @Test void bunnyHopRequiresSevenFastStartsWithNoSpeedOrJumpEffect(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        long base=1_000_000L;
        for(int i=0;i<7;i++)
            assertFalse(model.bhop(id,base+i*500,.42,.31,false));
        for(int i=0;i<7;i++)
            assertFalse(model.bhop(id,base+5000+i*500,.42,.65,true));
        for(int i=0;i<7;i++)
            assertEquals(i==6,model.bhop(id,base+10000+i*600,.42,.65,false));
        assertFalse(model.bhop(id,base+14000,.42,.65,false));
    }

    @Test void elytraFireworkBoostSuppressesLiftAndNeverCausesImmediateAlert(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        long base=2_000_000L;
        model.elytraBoost(id,base);
        for(int i=0;i<35;i++)
            assertFalse(model.elytraFly(id,base+i*100,.31,.1,false));
        for(int i=0;i<28;i++)
            assertEquals(i==27,model.elytraFly(id,base+12_500+i*70,.32,.10,false));
        model.elytraBoost(id,base+15_000);
        assertFalse(model.elytraFly(id,base+15_100,.38,.1,false));
    }

    @Test void normalElytraFlightOrExemptMotionCannotRaiseLiftEvidence(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        long base=3_000_000L;
        for(int i=0;i<100;i++){
            assertFalse(model.elytraFly(id,base+i*50,-.05,.8,false));
            assertFalse(model.elytraFly(id,base+i*50,.44,.02,true));
        }
    }

    @Test void criticalsRequireSixRepeatedGroundedServerCriticalHits(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        long base=4_000_000L;
        for(int i=0;i<6;i++){
            assertFalse(model.critical(id,base+i*500,false,true,0));
            assertFalse(model.critical(id,base+i*500,true,false,0.3));
        }
        for(int i=0;i<6;i++)
            assertEquals(i==5,model.critical(id,base+5_000+i*500,true,true,0));
        assertFalse(model.critical(id,base+8_000,true,true,0));
    }

    @Test void hitboxRequiresRepeatedHitsBehindTheAttacker(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        long base=5_000_000L;
        for(int i=0;i<5;i++)
            assertFalse(model.hitbox(id,base+i*600,30,3.0));
        for(int i=0;i<5;i++)
            assertEquals(i==4,model.hitbox(id,base+4_000+i*600,150,3.0));
        assertFalse(model.hitbox(id,base+7_500,30,3));
    }

    @Test void forcefieldNeedsThreeDistinctVictimsWithinOneShortWindow(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID();
        long base=6_000_000L;
        assertFalse(model.forcefield(id,base,a,130,2.3));
        assertFalse(model.forcefield(id,base+100,a,150,2.3));
        assertFalse(model.forcefield(id,base+300,b,120,3.3));
        assertTrue(model.forcefield(id,base+500,c,110,3.0));
        assertFalse(model.forcefield(id,base+700,c,110,3.0));
        model.clear(id);
        assertFalse(model.forcefield(id,base+10000,a,110,3));
        assertFalse(model.forcefield(id,base+12000,b,110,3));
        assertFalse(model.forcefield(id,base+12500,c,110,3));
    }

    @Test void cleanupRemovesStaleStateAndHistoryCannotLeakToNewSession(){
        var model=new AdditionalEvidence();UUID id=UUID.randomUUID();
        long base=7_000_000L;
        for(int i=0;i<4;i++)assertFalse(model.hitbox(id,base+i*500,130,3));
        model.cleanup(base+120_000);
        assertFalse(model.hitbox(id,base+120_001,130,3));
        model.elytraBoost(id,base+130_000);
        model.clear(id);
        assertFalse(model.elytraFly(id,base+130_200,.3,.1,false));
    }
}
