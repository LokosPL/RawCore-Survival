package pl.lokos.core.region;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.lokos.core.config.CoreConfig;
import pl.lokos.core.config.RegionsFile;

import static org.junit.jupiter.api.Assertions.*;

class SurvivalSpawnRegionTest {
    private final UUID world = UUID.randomUUID();
    private final Region.Spawn fallback = new Region.Spawn(0.5, 65, 0.5, 90, 0);

    @Test void createsAndKeepsSpawnOnAnEmptyEdition() {
        RegionsFile ready = SurvivalSpawnRegion.reconcile(new RegionsFile(), world, fallback);
        assertEquals("spawn", ready.mainSpawn());
        assertEquals(50, ready.settings().spawnProtectionOutside());
        var spawn = ready.regions().getFirst();
        assertEquals(new Region("spawn", world, -110, 110, -110, 110, null, null,
                Map.of(RegionFlag.PVP, false, RegionFlag.DAMAGE, false, RegionFlag.BUILD, false,
                        RegionFlag.BREAK, false, RegionFlag.CUSHIONS, true), fallback), spawn);
        assertSame(ready, SurvivalSpawnRegion.reconcile(ready, world, fallback));
    }

    @Test void convertsOldProtectionAndKeepsOtherRegions() {
        Region.Spawn saved = new Region.Spawn(20.5, 70, 5.5, 180, 0);
        Region spawn = new Region("spawn", world, -150, 150, -150, 150, null, null, Map.of(), saved);
        Region legacy = new Region("spawn_ochrona", world, -150, 150, -150, 150, "spawn", null,
                Map.of(RegionFlag.CUSHIONS, false), null);
        Region stall = new Region("stall", world, 0, 5, 0, 5, "spawn_ochrona", null, Map.of(), null);
        Region mine = new Region("mine", UUID.randomUUID(), -50, 50, -50, 50, null, null, Map.of(), null);
        RegionsFile old = RegionsFile.from(List.of(spawn, legacy, stall, mine), "spawn",
                new CoreConfig.Regions().withSpawnProtectionOutside(12));
        RegionsFile ready = SurvivalSpawnRegion.reconcile(old, world, fallback);
        RegionIndex index = new RegionIndex(ready.regions());
        assertNull(index.byName("spawn_ochrona"));
        assertEquals("spawn", index.byName("stall").parent());
        assertEquals(saved, index.byName("spawn").spawn());
        assertEquals(Boolean.FALSE, index.byName("spawn").flags().get(RegionFlag.CUSHIONS));
        assertEquals(mine, index.byName("mine"));
        assertEquals(50, ready.settings().spawnProtectionOutside());

        UUID replacement = UUID.randomUUID();
        RegionIndex reset = new RegionIndex(SurvivalSpawnRegion.reconcile(ready, replacement, fallback).regions());
        assertEquals(replacement, reset.byName("spawn").world());
        assertEquals(replacement, reset.byName("stall").world());
        assertEquals(fallback, reset.byName("spawn").spawn());
        assertEquals(mine, reset.byName("mine"));
    }
}
