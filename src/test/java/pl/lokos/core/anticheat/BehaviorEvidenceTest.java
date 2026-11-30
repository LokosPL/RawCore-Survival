package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Paper-independent observation regression tests. All results here remain
 * low-trust staff alerts rather than autonomous ban candidates.
 */
class BehaviorEvidenceTest {
    @Test void onlyRepeatedUnansweredPvpImpulseSignalsAntiKnockback(){
        var evidence=new BehaviorEvidence();
        UUID victim=UUID.randomUUID();
        long start=1_000_000L;
        for(int i=0;i<3;i++){
            long when=start+i*1800;
            evidence.pvpDamage(victim,when);
            evidence.velocity(victim,when+20,.40,0);
            assertFalse(evidence.knockback(victim,when+130,.01,0,true));
            assertEquals(i==2,evidence.knockback(victim,when+530,.01,0,true));
            assertFalse(evidence.knockback(victim,when+600,0,0,true));
        }
        // New positive displacement clears accumulated strike history.
        evidence.remove(victim);
        evidence.pvpDamage(victim,start+10_000);
        evidence.velocity(victim,start+10_010,.40,0);
        assertFalse(evidence.knockback(victim,start+10_160,.26,0,true));
        assertFalse(evidence.knockback(victim,start+10_540,.17,0,true));
    }

    @Test void noMovementPacketsCanStillBeSampledByManagerTick(){
        var evidence=new BehaviorEvidence();
        UUID victim=UUID.randomUUID();
        long start=6_000_000L;
        for(int i=0;i<3;i++){
            long at=start+i*2000;
            evidence.pvpDamage(victim,at);
            evidence.velocity(victim,at+10,.60,.30);
            var pending=evidence.pendingKnockbacks();
            assertEquals(1,pending.size());
            assertEquals(victim,pending.getFirst().player());
            assertTrue(pending.getFirst().x()>0);
            assertTrue(pending.getFirst().z()>0);
            assertFalse(evidence.knockback(victim,at+200,0,0,true));
            assertEquals(i==2,evidence.knockback(victim,at+550,0,0,true));
            assertTrue(evidence.pendingKnockbacks().isEmpty());
        }
    }

    @Test void wallCancelsPendingKnockbackBeforeAnyPvpAlert(){
        var evidence=new BehaviorEvidence();
        UUID victim=UUID.randomUUID();
        long start=7_000_000L;
        for(int i=0;i<6;i++){
            long at=start+i*2500;
            evidence.pvpDamage(victim,at);
            evidence.velocity(victim,at+5,.50,0);
            assertFalse(evidence.knockback(victim,at+500,0,0,false));
            assertTrue(evidence.pendingKnockbacks().isEmpty());
        }
    }

    @Test void antiKnockbackRequiresPvpCauseAndAnUnobstructedResponse(){
        var evidence=new BehaviorEvidence();
        UUID victim=UUID.randomUUID();
        long start=500_000;
        // A generic plugin velocity is not knockback proof.
        evidence.velocity(victim,start,.40,0);
        assertFalse(evidence.knockback(victim,start+550,0,0,true));
        // A collision with wall or sneaking cancels the observation.
        for(int i=0;i<5;i++){
            long when=start+3000*i;
            evidence.pvpDamage(victim,when);
            evidence.velocity(victim,when+10,.4,0);
            assertFalse(evidence.knockback(victim,when+550,0,0,false));
        }
    }

    @Test void stepRequiresRepeatedFullBlockRiseAndNeverNormalStairsOrJump(){
        var evidence=new BehaviorEvidence();
        UUID id=UUID.randomUUID();
        long now=2_000_000;
        for(int i=0;i<15;i++){
            assertFalse(evidence.step(id,now+i*200,.5,.25,true));
            assertFalse(evidence.step(id,now+i*200,1.2,.2,false));
        }
        assertFalse(evidence.step(id,now+4000,1.12,.26,true));
        assertFalse(evidence.step(id,now+5000,1.03,.32,true));
        assertTrue(evidence.step(id,now+6000,1.15,.33,true));
        assertFalse(evidence.step(id,now+7000,1.15,.33,true));
    }

    @Test void noSlowRequiresContinuousFastActiveUseAndResetsOnItemRelease(){
        var evidence=new BehaviorEvidence();
        UUID id=UUID.randomUUID();
        long now=3_000_000;
        for(int i=0;i<25;i++)
            assertFalse(evidence.noSlow(id,now+i*50,.29,false));
        for(int i=0;i<10;i++)
            assertFalse(evidence.noSlow(id,now+2000+i*50,.29,true));
        assertFalse(evidence.noSlow(id,now+2500,.29,false));
        for(int i=0;i<16;i++)
            assertEquals(i==15,evidence.noSlow(id,now+3000+i*50,.28,true));
        assertFalse(evidence.noSlow(id,now+3800,.06,true));
    }

    @Test void triggerBotRequiresMultipleAcceptedHitsWithoutMainHandSwings(){
        var evidence=new BehaviorEvidence();
        UUID id=UUID.randomUUID();
        long now=4_000_000;
        evidence.swing(id,now);
        assertFalse(evidence.attack(id,now+100));
        evidence.swing(id,now+500);
        assertFalse(evidence.attack(id,now+530));
        for(int i=0;i<6;i++)
            assertEquals(i==5,evidence.attack(id,now+1000+i*400));
        evidence.swing(id,now+4000);
        assertFalse(evidence.attack(id,now+4050));
        assertFalse(evidence.attack(id,now+4150));
    }

    @Test void clearingStateAndCleanupNeverCarryOldIncidentsIntoAnotherSession(){
        var evidence=new BehaviorEvidence();
        UUID id=UUID.randomUUID();
        long now=5_000_000;
        for(int i=0;i<3;i++)assertFalse(evidence.attack(id,now+i*400));
        evidence.remove(id);
        for(int i=0;i<3;i++)assertFalse(evidence.attack(id,now+3000+i*400));
        evidence.cleanup(now+100_000);
        assertFalse(evidence.attack(id,now+101_000));
    }
}
