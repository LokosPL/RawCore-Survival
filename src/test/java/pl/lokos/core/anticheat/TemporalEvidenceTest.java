package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Deterministic heuristic tests; deliberately independent of Paper. */
class TemporalEvidenceTest {
    @Test void timerRequiresThreeSustainedWindowsRatherThanOneNetworkBurst(){
        var evidence=new TemporalEvidence();UUID id=UUID.randomUUID();
        long start=1_000_000L;
        // A single severe burst alone must not qualify.
        for(int i=0;i<100;i++)assertFalse(evidence.movementRate(id,start+i));
        assertFalse(evidence.movementRate(id,start+1001));
        evidence.clear(id);
        for(int window=0;window<4;window++){
            for(int event=0;event<39;event++){
                boolean flagged=evidence.movementRate(id,start+window*1000+event*20);
                if(window<3)assertFalse(flagged);
                else if(event==0)assertTrue(flagged);
            }
        }
    }
    @Test void noFallNeedsLongClearDropAndRepeatedDistanceReset(){
        var evidence=new TemporalEvidence();UUID id=UUID.randomUUID();long now=1_000_000;
        for(int i=0;i<16;i++)
            assertFalse(evidence.fallDistance(id,now+i*50,.50,i*.50,true));
        // Safe landing or water resets the incident rather than escalating it.
        assertFalse(evidence.fallDistance(id,now+850,0,0,false));
        for(int i=0;i<24;i++){
            boolean flagged=evidence.fallDistance(id,now+1000+i*50,.5,0,true);
            if(i<17)assertFalse(flagged);
            if(i==17)assertTrue(flagged);
            if(i>17)assertFalse(flagged);
        }
    }
    @Test void repeatedAimSnapsNeedAlignedHitsAndDistinctRotations(){
        var evidence=new TemporalEvidence();UUID id=UUID.randomUUID();long t=1_000_000;
        for(int i=0;i<4;i++){
            long hit=t+i*300;
            evidence.rotation(id,hit,0,82,0,0);
            assertEquals(i==3,evidence.aimedHit(id,hit+40,2.0,3.5));
            assertFalse(evidence.aimedHit(id,hit+50,2.0,3.5));
        }
        evidence.clear(id);
        evidence.rotation(id,t,0,82,0,0);
        assertFalse(evidence.aimedHit(id,t+40,7.0,3.5));
        assertFalse(evidence.aimedHit(id,t+40,2.0,20.0));
    }
    @Test void wrappedYawDistanceHandlesNorthDiscontinuity(){
        assertEquals(2.0,TemporalEvidence.angleDistance(179f,-179f),.001);
        assertEquals(0.0,TemporalEvidence.angleDistance(-170f,-170f),.001);
    }
}
