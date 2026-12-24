package pl.lokos.core.crates;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KeyRainTest {
    @Test void onlyOrdinaryAndSpecialKeysForTenMinutes() {
        int special = 0;
        for (int roll = 0; roll < 100; roll++) {
            var type = KeyRain.pick(roll);
            assertTrue(type == CrateType.ZWYKLA || type == CrateType.SPECJALNA);
            if (type == CrateType.SPECJALNA) special++;
        }
        assertEquals(KeyRain.SPECIAL_PERCENT, special);
        assertEquals("10:00", KeyRain.clock(KeyRain.SECONDS));
        assertEquals("0:09", KeyRain.clock(9));
    }

    @org.junit.jupiter.api.Test void bestCollectorsAreRanked(){
        var a=java.util.UUID.randomUUID();var b=java.util.UUID.randomUUID();var c=java.util.UUID.randomUUID();var d=java.util.UUID.randomUUID();
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(c,a,d),KeyRain.ranking(java.util.Map.of(a,5,b,1,c,9,d,3)));
        org.junit.jupiter.api.Assertions.assertTrue(KeyRain.ranking(java.util.Map.of()).isEmpty());
    }
}
