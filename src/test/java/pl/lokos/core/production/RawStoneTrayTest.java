package pl.lokos.core.production;

import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RawStoneTrayTest {
    @Test void goodsWaitTenMinutesAndNothingIsLost() {
        var tray = RawStoneTray.EMPTY;
        for (int minute = 1; minute <= RawStoneTray.MINUTES; minute++) {
            assertFalse(tray.full());
            tray = tray.wait(Map.of("COBBLESTONE", 24, "COAL", 1));
            assertEquals(tray, RawStoneTray.read(tray.stored()), "zapis i odczyt");
        }
        assertTrue(tray.full());
        assertEquals(250, tray.amount());
        assertEquals(Map.of("COBBLESTONE", 240, "COAL", 10), tray.with(Map.of()));
        var full = tray;
        assertThrows(IllegalArgumentException.class, () -> full.wait(Map.of("COAL", 1)));
    }
    @Test void emptyAndLongestTraysFitTheColumn() {
        assertEquals("", RawStoneTray.EMPTY.stored());
        assertEquals(RawStoneTray.EMPTY, RawStoneTray.read(""));
        var tray = RawStoneTray.EMPTY;
        var every = new java.util.HashMap<String, Integer>(Map.of("COBBLESTONE", 99));
        RawStoneRules.minerals().forEach(material -> every.put(material, 99));
        for (int i = 0; i < RawStoneTray.MINUTES; i++) tray = tray.wait(every);
        assertTrue(tray.stored().length() < 512);
    }
    @Test void directionsAreReadable() {
        assertEquals("tuż obok", FarmPicker.distance(1, 1));
        assertEquals("12 m na północ", FarmPicker.distance(0, -12));
        assertEquals("14 m na południowy wschód", FarmPicker.distance(10, 10));
    }
}
