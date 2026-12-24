package pl.lokos.core.production;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RawStoneModuleTest {
    @Test void everyModuleHasAGainAndALoss() {
        for (var module : RawStoneModule.values()) {
            if (module == RawStoneModule.BRAK) continue;
            double stone = module.hourly(5, "COBBLESTONE") - RawStoneModule.BRAK.hourly(5, "COBBLESTONE");
            double iron = module.hourly(5, "RAW_IRON") - RawStoneModule.BRAK.hourly(5, "RAW_IRON");
            assertTrue(stone < 0 || iron < 0, module + " musi mieć wadę");
        }
        assertTrue(RawStoneModule.GORNIK.hourly(5, "COBBLESTONE") > RawStoneModule.BRAK.hourly(5, "COBBLESTONE"));
        assertTrue(RawStoneModule.RUDNIK.hourly(5, "RAW_IRON") > RawStoneModule.BRAK.hourly(5, "RAW_IRON"));
    }

    @Test void diamondsStayRare() {
        double plain = RawStoneModule.BRAK.hourly(5, "DIAMOND");
        for (var module : RawStoneModule.values()) assertTrue(module.hourly(5, "DIAMOND") <= plain * 1.5 + 1e-9, module.name());
        for (var module : RawStoneModule.values()) {
            int sum = RawStoneRules.minerals().stream().mapToInt(m -> module.weight(m, RawStoneRules.weight(5, m))).sum();
            assertTrue(sum < RawStoneRules.SCALE, module.name());
        }
    }

    @Test void economicalModuleSavesEveryThirdMinute() {
        int burned = 0;
        for (long cycle = 1; cycle <= 300; cycle++) if (RawStoneModule.OSZCZEDNY.burns(cycle)) burned++;
        assertEquals(200, burned);
        for (long cycle = 1; cycle <= 10; cycle++) assertTrue(RawStoneModule.BRAK.burns(cycle));
    }

    @Test void drawsFollowTheTable() {
        Map<String, Integer> sum = new HashMap<>();
        var random = new Random(7);
        for (int i = 0; i < 6000; i++) RawStoneModule.RUDNIK.produce(5, random).forEach((k, v) -> sum.merge(k, v, Integer::sum));
        assertEquals(RawStoneModule.RUDNIK.hourly(5, "COPPER_INGOT") * 100, sum.get("COPPER_INGOT"), 900);
        assertEquals(6000 * 12, sum.get("COBBLESTONE"));
    }
}
