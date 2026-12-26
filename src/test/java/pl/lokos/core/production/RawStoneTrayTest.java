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

    @Test void aPartOfTheGoodsMayLeave() {
        var goods = Map.of("COBBLESTONE", 100, "RAW_IRON", 8);
        assertEquals(RawStoneTray.EMPTY, RawStoneTray.rest(goods, goods, 10));
        var half = RawStoneTray.rest(goods, Map.of("COBBLESTONE", 54), 10);
        assertEquals(new RawStoneTray(5, Map.of("COBBLESTONE", 46, "RAW_IRON", 8)), half);
        assertFalse(half.full(), "the generator digs again");
        assertEquals(new RawStoneTray(10, goods), RawStoneTray.rest(goods, Map.of(), 10));
        assertEquals(1, RawStoneTray.rest(goods, Map.of("COBBLESTONE", 100, "RAW_IRON", 7), 10).minutes());
    }
    @Test void aStandingGeneratorExplainsItself() {
        var plot = new pl.lokos.core.plots.PlotsState.Plot(java.util.UUID.randomUUID().toString(), java.util.UUID.randomUUID().toString(), "Jan", java.util.UUID.randomUUID().toString(),
                0, 64, 0, 0, 1, 0, 0, 0, 1, Map.of(), Map.of(), Map.of(), null, 20).withWarehouse(Map.of("RAW_IRON", 640, "COBBLESTONE", 16 * 64, "COAL", 64));
        var text = String.join("\n", RawStoneService.jammed(plot, new pl.lokos.core.plots.PlotMeta(), 108)).replaceAll("&#[0-9A-Fa-f]{6}", "");
        assertTrue(text.contains("stoi, bo magazyn działki jest pełny") && text.contains("Zajęte miejsca: 27 z 27"), text);
        assertTrue(text.contains("• bruk, 16 miejsc (1024 szt.)") && text.contains("• surowe żelazo, 10 miejsc (640 szt.)") && text.contains("• węgiel, 1 miejsce (64 szt.)"), text);
        assertTrue(text.contains("czeka 108 szt.") && text.contains("Co zrobić?"), text);
        assertEquals("surowe żelazo, 3 miejsca (150 szt.)", RawStoneService.taken(new pl.lokos.core.plots.PlotWarehouseCapacity.Taken("RAW_IRON", 3, 150)));
        assertEquals("surowe żelazo, 12 miejsc (768 szt.)", RawStoneService.taken(new pl.lokos.core.plots.PlotWarehouseCapacity.Taken("RAW_IRON", 12, 768)));
    }

    /** From a real plot: 108 pieces waited, 100 of them cobblestone, the warehouse had room and the generator stood for ever. */
    @Test void aFullGeneratorAlwaysEmptiesWhenThereIsRoom() {
        var random = new java.util.Random(26);
        for (int tier = 1; tier <= 5; tier++) for (var module : RawStoneModule.values()) {
            var plot = new pl.lokos.core.plots.PlotsState.Plot(java.util.UUID.randomUUID().toString(), java.util.UUID.randomUUID().toString(), "Jan", java.util.UUID.randomUUID().toString(),
                    0, 64, 0, 0, 1, 0, 0, 0, 1, Map.of(), Map.of(), Map.of(), null, 20).withWarehouse(Map.of("WHEAT", 27 * 64));
            var state = new pl.lokos.core.plots.PlotsState(Map.of(plot.id(), plot));
            var tray = RawStoneTray.EMPTY;
            while (!tray.full()) {
                var goods = tray.with(module.produce(tier, random));
                var fits = pl.lokos.core.plots.PlotWarehouseCapacity.fitting(state.plots().get(plot.id()), state.meta(plot.id()), goods);
                assertTrue(fits.isEmpty());
                tray = RawStoneTray.rest(goods, fits, tray.minutes() + 1);
            }
            if (tier >= 2 && module == RawStoneModule.BRAK) assertTrue(tray.goods().get("COBBLESTONE") > 64, "more than one stack waits");
            // The player takes ten stacks of wheat out.
            state = state.update(plot.id(), old -> old.withWarehouse(Map.of("WHEAT", 13 * 64)));
            var fits = pl.lokos.core.plots.PlotWarehouseCapacity.fitting(state.plots().get(plot.id()), state.meta(plot.id()), tray.goods());
            assertEquals(tray.goods(), fits, tier + " " + module);
            var after = state.production(plot.id(), plot.owner(), Map.of(), fits, java.util.List.of(), 10, 1_800_000_000_000L);
            assertEquals(RawStoneTray.EMPTY, RawStoneTray.rest(tray.goods(), fits, tray.minutes()));
            for (var entry : tray.goods().entrySet()) assertEquals(entry.getValue(), after.plots().get(plot.id()).warehouse().get(entry.getKey()), entry.getKey());
        }
    }
    @Test void onlyAFullWarehouseIsCalledFull() {
        var plot = new pl.lokos.core.plots.PlotsState.Plot(java.util.UUID.randomUUID().toString(), java.util.UUID.randomUUID().toString(), "Jan", java.util.UUID.randomUUID().toString(),
                0, 64, 0, 0, 1, 0, 0, 0, 1, Map.of(), Map.of(), Map.of(), null, 20).withWarehouse(Map.of("WHEAT", 27 * 64));
        var state = new pl.lokos.core.plots.PlotsState(Map.of(plot.id(), plot));
        var none = java.util.List.<String>of();
        assertThrows(pl.lokos.core.plots.PlotWarehouseCapacity.Full.class, () -> state.production(plot.id(), plot.owner(), Map.of(), Map.of("COAL", 1), none, 1, 1L));
        var wrong = assertThrows(IllegalArgumentException.class, () -> state.production(plot.id(), plot.owner(), Map.of(), Map.of("BEDROCK", 1), none, 1, 1L));
        assertFalse(wrong instanceof pl.lokos.core.plots.PlotWarehouseCapacity.Full);
        assertFalse(assertThrows(IllegalArgumentException.class, () -> state.production(plot.id(), "ktoś", Map.of(), Map.of("COAL", 1), none, 1, 1L)) instanceof pl.lokos.core.plots.PlotWarehouseCapacity.Full);
        // A warehouse above its limit still gives coal to the generator.
        var old = state.update(plot.id(), p -> p.withWarehouse(Map.of("WHEAT", 40 * 64, "COAL", 20)));
        assertEquals(16, old.production(plot.id(), plot.owner(), Map.of("COAL", 4), Map.of(), none, 1, 1L).plots().get(plot.id()).warehouse().get("COAL"));
    }
}
