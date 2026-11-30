package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ViolationPolicyTest {
    @Test void lowConfidenceAndSingleDetectorNeverAutoBan(){
        var policy=new ViolationPolicy();UUID id=UUID.randomUUID();long start=1_000_000L;
        for(int i=0;i<50;i++){
            assertFalse(policy.observe(id,"Zasięg ataku",start+i*1000L).banCandidate());
            assertFalse(policy.observe(id,"KillAura / wabik",start+i*1000L).banCandidate());
        }
        assertEquals(.95,policy.observe(id,"KillAura / wabik",start+51000L).confidence(),.001);
    }
    @Test void liveDebugSnapshotUsesDecayedLevelsAndNeverMutatesState(){
        var policy=new ViolationPolicy();UUID id=UUID.randomUUID();long at=1_000_000L;
        assertTrue(policy.snapshot(id,at).isEmpty());
        policy.observe(id,"NoSlow / ActiveItem",at);
        policy.observe(id,"FastBreak",at+1000);
        var checks=policy.snapshot(id,at+1000);
        assertEquals(2,checks.size());
        assertEquals("FastBreak",checks.getFirst().check());
        assertEquals(4,checks.getFirst().vl());
        assertEquals(1,checks.get(1).vl());
        assertTrue(policy.snapshot(id,at+620_000).isEmpty());
        // Read-only inspection must not discard or alter active state.
        assertEquals(8,policy.observe(id,"FastBreak",at+2000).checkVl());
    }
    @Test void multipleMovementChecksAreOneFamilyAndCannotAutoBan(){
        var policy=new ViolationPolicy();UUID id=UUID.randomUUID();long at=8_000_000;
        ViolationPolicy.Assessment result=null;
        for(int i=0;i<30;i++){
            policy.observe(id,"Fly / HoverEnforced",at+i*1000L);
            result=policy.observe(id,"Speed / Sustained",at+i*1000L);
        }
        assertEquals(1,result.independentReliableChecks());
        assertFalse(result.banCandidate());
    }

    @Test void sustainedMovementAndCombatEvidenceCanQualifyForSanction(){
        var policy=new ViolationPolicy();UUID id=UUID.randomUUID();long at=9_000_000;
        ViolationPolicy.Assessment result=null;
        for(int i=0;i<5;i++){
            policy.observe(id,"Speed / Sustained",at+i*1200L);
            result=policy.observe(id,"KillAura / OffAxis",at+i*1200L);
            if(i<4)assertFalse(result.banCandidate());
        }
        assertEquals(2,result.independentReliableChecks());
        assertTrue(result.banCandidate());
        assertTrue(result.totalVl()>=40);
    }

    @Test void independentHighConfidenceSignalsNeedSustainedEvidence(){
        var policy=new ViolationPolicy();UUID id=UUID.randomUUID();long start=1_000_000L;
        ViolationPolicy.Assessment state=null;
        for(int i=0;i<4;i++){
            policy.observe(id,"FastBreak",start+i*1000L);
            state=policy.observe(id,"KillAura / wabik",start+i*1000L);
            assertFalse(state.banCandidate());
        }
        policy.observe(id,"FastBreak",start+5000L);
        state=policy.observe(id,"KillAura / wabik",start+5000L);
        assertTrue(state.banCandidate());
        assertEquals(2,state.independentReliableChecks());
        assertTrue(state.totalVl()>=40);
        state=policy.observe(id,"FastBreak",start+700_000L);
        assertFalse(state.banCandidate(),"Stale evidence must decay before new incidents");
        assertEquals(4,state.checkVl());
    }
}
