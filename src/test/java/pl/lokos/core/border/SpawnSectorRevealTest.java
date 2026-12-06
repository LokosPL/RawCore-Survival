package pl.lokos.core.border;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.lokos.core.border.ExplorationService.Sector;
import pl.lokos.core.region.Region;

import static org.junit.jupiter.api.Assertions.*;

class SpawnSectorRevealTest {
    @Test void allFourSpawnSectorsAreVisibleEvenWithoutPersonalHistory() {
        UUID world = UUID.randomUUID();
        Region spawn = new Region("spawn", world, -110, 110, -110, 110, null, null, Map.of(), null);
        Set<Sector> starters = Set.of(new Sector(world, -1, -1), new Sector(world, 0, -1),
                new Sector(world, -1, 0), new Sector(world, 0, 0));
        assertEquals(starters, ExplorationService.includeSpawn(Set.of(), spawn, world, -5, 5, -5, 5));
        assertTrue(starters.stream().allMatch(sector -> ExplorationService.isSpawnSector(spawn, sector)));
        assertFalse(ExplorationService.isSpawnSector(spawn, new Sector(world, 1, 0)));
        assertEquals(Set.of(new Sector(world, 0, -1), new Sector(world, 0, 0)),
                ExplorationService.includeSpawn(Set.of(), spawn, world, 0, 2, -2, 1));
        assertTrue(ExplorationService.includeSpawn(Set.of(), spawn, UUID.randomUUID(), -5, 5, -5, 5).isEmpty());
    }
}
