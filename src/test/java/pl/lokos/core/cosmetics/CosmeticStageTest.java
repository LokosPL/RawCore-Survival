package pl.lokos.core.cosmetics;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pl.lokos.core.cosmetics.CosmeticCatalog.Slot;

class CosmeticStageTest {
    @Test void theCameraMovesSmoothlyAndNeverEntersTheFigure() {
        for (Slot slot : Slot.values()) {
            int length = CosmeticStage.length(slot);
            assertTrue(length >= 100 && length <= 200, slot + ": a film of 5-10 seconds");
            double[] last = null;
            for (int tick = 0; tick <= length; tick++) {
                var shot = CosmeticStage.frame(slot, tick / (double) length);
                assertTrue(shot.radius() >= 1.7 && shot.radius() <= CosmeticStage.reach(slot) + .25, slot + " " + tick + ": " + shot);
                assertTrue(shot.height() > 1 && shot.height() < 2.6, slot + " " + tick + ": " + shot);
                double angle = Math.toRadians(shot.angle());
                double[] at = {Math.sin(angle) * shot.radius(), shot.height(), Math.cos(angle) * shot.radius()};
                if (last != null) assertTrue(Math.hypot(Math.hypot(at[0] - last[0], at[1] - last[1]), at[2] - last[2]) < .35, slot + " " + tick + ": a jump");
                last = at;
            }
        }
    }

    @Test void hatsAndWingsAreSeenFromEverySide() {
        for (Slot slot : new Slot[]{Slot.HAT, Slot.WINGS, Slot.DISCO_ARMOR}) {
            double most = 0;
            for (int i = 0; i <= 100; i++) most = Math.max(most, Math.abs(CosmeticStage.frame(slot, i / 100d).angle()));
            assertTrue(most > 330, slot + ": the whole circle, " + most);
        }
    }

    @Test void theLensPointsAtTheFigure() {
        float[] south = CosmeticStage.aim(0, 0, 3);
        assertEquals(0, south[0], 1e-4);
        assertEquals(0, south[1], 1e-4);
        assertEquals(90, CosmeticStage.aim(-3, 0, 0)[0], 1e-4, "west");
        assertEquals(45, CosmeticStage.aim(0, -3, 3)[1], 1e-4, "down is a positive pitch");
    }
}
