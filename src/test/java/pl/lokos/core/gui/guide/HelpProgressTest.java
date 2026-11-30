package pl.lokos.core.gui.guide;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class HelpProgressTest {
    @Test void readingSurvivesRestartWithoutChangingThePreviousState() {
        HelpProgress before = HelpProgress.fresh();
        HelpProgress reading = before.visit("dzialki", 1);
        assertEquals(reading, HelpProgress.decode(reading.encode()));
        assertFalse(before.welcomed());
        assertEquals(Set.of(), before.read());
        assertEquals(Set.of("dzialki"), reading.read());
        assertThrows(UnsupportedOperationException.class, () -> reading.read().add("spawn"));
    }

    @Test void damagedStoredProgressCannotEscapeThePageAndTopicBounds() {
        assertEquals(HelpProgress.fresh(), HelpProgress.decode("unrecognised"));
        HelpProgress reading = HelpProgress.decode("v1|w=1|t=../../bad|p=999999|r=spawn,BAD ID,dzialki|unknown=ignored");
        assertTrue(reading.welcomed());
        assertEquals("spawn", reading.topic());
        assertEquals(99, reading.page());
        assertEquals(Set.of("spawn", "dzialki"), reading.read());
        assertEquals(0, HelpProgress.decode("v1|p=-99").page());
        assertEquals(0, HelpProgress.decode("v1|p=not-a-number").page());
    }

    @Test void legacyRewardAndSkipFlagsPreventAnUnsolicitedSecondWelcome() {
        assertTrue(HelpProgress.legacySeen("NPC,PLOT,REWARDED", null, false, false));
        assertTrue(HelpProgress.legacySeen("ACTIVE,OFF", null, false, false));
        assertTrue(HelpProgress.legacySeen(null, "v1|w=SKIPPED|p=0|t=0|s=", false, false));
        assertTrue(HelpProgress.legacySeen(null, "v1|w=DONE|p=0|t=1|s=craft", false, false));
        assertTrue(HelpProgress.legacySeen(null, null, true, false));
        assertTrue(HelpProgress.legacySeen(null, null, false, true));
        assertFalse(HelpProgress.legacySeen(null, null, false, false));
        assertFalse(HelpProgress.legacySeen(null, "v1|w=STARTED|p=2|t=1|s=", false, false));
    }

}
