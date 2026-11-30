package pl.lokos.core.anticheat;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AntiCheatEscalationTest {
    @Test
    void escalatesSetbackFreezeKick(){
        var esc=new AntiCheatEscalation();
        UUID id=UUID.randomUUID();
        assertEquals(AntiCheatEscalation.Step.SETBACK,esc.record(id,1,0));
        esc.record(id,1,0);esc.record(id,1,0);
        assertEquals(AntiCheatEscalation.Step.FREEZE,esc.record(id,1,0));
        for(int i=0;i<3;i++)esc.record(id,1,0);
        assertEquals(AntiCheatEscalation.Step.KICK,esc.record(id,1,0));
        assertEquals(AntiCheatEscalation.FREEZE_AT/2,esc.points(id,0),1e-9);
    }
    @Test
    void pointsDecayOverTime(){
        var esc=new AntiCheatEscalation();
        UUID id=UUID.randomUUID();
        for(int i=0;i<3;i++)esc.record(id,1,0);
        assertEquals(3,esc.points(id,0),1e-9);
        assertEquals(1,esc.points(id,2*AntiCheatEscalation.DECAY_MILLIS),1e-9);
        assertEquals(0,esc.points(id,10*AntiCheatEscalation.DECAY_MILLIS),1e-9);
        // After decay, a single new correction is only a setback again.
        assertEquals(AntiCheatEscalation.Step.SETBACK,
                esc.record(id,1,10*AntiCheatEscalation.DECAY_MILLIS));
        esc.prune(100*AntiCheatEscalation.DECAY_MILLIS);
        assertEquals(0,esc.points(id,100*AntiCheatEscalation.DECAY_MILLIS),1e-9);
    }
}
