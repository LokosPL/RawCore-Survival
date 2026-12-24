package pl.lokos.core.market;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillagerEmeraldLimitTest {
    @Test void theCountStartsAgainEveryDay() {
        assertEquals(0, VillagerEmeraldLimit.taken(null, "2026-12-24"));
        assertEquals(7, VillagerEmeraldLimit.taken("2026-12-24 7", "2026-12-24"));
        assertEquals(0, VillagerEmeraldLimit.taken("2026-12-23 16", "2026-12-24"));
        assertEquals(0, VillagerEmeraldLimit.taken("2026-12-24 x", "2026-12-24"));
    }
}
