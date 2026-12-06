package pl.lokos.core.zone;

import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ZoneRulesTest {
    private static final Set<String> PAIRS = Set.of("a|b", "b|c");

    private static boolean allied(String x, String y) {
        return PAIRS.contains(x + "|" + y) || PAIRS.contains(y + "|" + x);
    }

    @Test void alliedPlotsFormOneTeamAndKeepTheSmallestId() {
        List<ZoneRules.Team> teams = ZoneRules.teams(Map.of("a", 1, "b", 2, "c", 1, "z", 3), ZoneRulesTest::allied);
        assertEquals(2, teams.size());
        ZoneRules.Team pact = teams.get(0);
        assertEquals("a", pact.key());
        assertEquals(4, pact.players());
        assertEquals(List.of("a", "b", "c"), pact.plots());
        assertEquals("z", teams.get(1).key());
    }

    @Test void holderNeedsStrictMajority() {
        List<ZoneRules.Team> tie = ZoneRules.teams(Map.of("x", 2, "y", 2), (p, q) -> false);
        assertNull(ZoneRules.holder(tie));
        List<ZoneRules.Team> lead = ZoneRules.teams(Map.of("x", 3, "y", 2), (p, q) -> false);
        assertEquals("x", ZoneRules.holder(lead).key());
        assertNull(ZoneRules.holder(List.of()));
    }

    @Test void alliesTogetherBeatASingleLargerPlot() {
        List<ZoneRules.Team> teams = ZoneRules.teams(Map.of("a", 2, "b", 2, "z", 3), ZoneRulesTest::allied);
        assertEquals("a", ZoneRules.holder(teams).key());
    }

    @Test void weekKeyChangesOnMondayWarsawTime() {
        long sundayNight = ZonedDateTime.of(2026, 11, 15, 23, 59, 0, 0, ZoneRules.ZONE).toInstant().toEpochMilli();
        long mondayMorning = ZonedDateTime.of(2026, 11, 16, 0, 1, 0, 0, ZoneRules.ZONE).toInstant().toEpochMilli();
        assertEquals("2026-W46", ZoneRules.weekKey(sundayNight));
        assertEquals("2026-W47", ZoneRules.weekKey(mondayMorning));
    }

    @Test void podiumSkipsPlotsBelowTheMinimumAndOrdersByPoints() {
        List<Map.Entry<String, Long>> podium = ZoneRules.podium(Map.of("a", 50L, "b", 31L, "c", 10L, "d", 90L, "e", 40L));
        assertEquals(3, podium.size());
        assertEquals("d", podium.get(0).getKey());
        assertEquals("a", podium.get(1).getKey());
        assertEquals("e", podium.get(2).getKey());
    }

    @Test void rollingTheWeekClearsPointsAndRemembersWinners() {
        ZoneState state = new ZoneState().rolled("2026-W46", List.of());
        state = state.scored(List.of("a", "b"), 1).scored(List.of("a"), 2);
        assertEquals(3L, (long) state.points().get("a"));
        ZoneState next = state.rolled("2026-W47", List.of(new ZoneState.Winner("a", "Ala", 3)));
        assertTrue(next.points().isEmpty());
        assertEquals("2026-W46", next.lastWeek());
        assertEquals(1, next.lastWinners().size());
    }

    @Test void spawnRegionNamesAreRecognised() {
        assertTrue(ZoneRules.isSpawnName("spawn"));
        assertTrue(ZoneRules.isSpawnName("Main Spawn"));
        assertTrue(ZoneRules.isSpawnName("SPAWN_GLOWNY"));
        assertFalse(ZoneRules.isSpawnName("spawn_sklep"));
        assertFalse(ZoneRules.isSpawnName("dzicz"));
        assertFalse(ZoneRules.isSpawnName(null));
    }

    @Test void theEntireZoneIsBeyondTheNorthEdgeOfSpawn() {
        ZoneRules.Area wide = ZoneRules.areaOf(-100, 99, -30, 29);   // 200 x 60 blocks: limited by the shorter side
        assertEquals(0.0, wide.x(), 1e-9);
        assertEquals(-61.0, wide.z(), 1e-9);
        assertEquals(30, wide.radius());
        assertEquals(ZoneRules.MAX_RADIUS, ZoneRules.areaOf(-500, 499, -500, 499).radius());
        assertEquals(ZoneRules.MIN_RADIUS, ZoneRules.areaOf(0, 3, 0, 3).radius());
        ZoneRules.Area shifted = ZoneRules.areaOf(100, 139, 200, 239);
        assertEquals(120.0, shifted.x(), 1e-9);
        assertEquals(199.0, shifted.z() + shifted.radius(), 1e-9);
        assertEquals(20, shifted.radius());
        assertEquals(new ZoneRules.Area(0.5, -171.0, 60), ZoneRules.areaOf(-110, 110, -110, 110));
    }

    @Test void oldStoredZoneFieldsAreSimplyIgnored() {
        ZoneState state = new com.google.gson.Gson().fromJson(
                "{\"world\":\"w\",\"x\":1.0,\"radius\":20,\"week\":\"2026-W46\",\"points\":{\"a\":5}}", ZoneState.class);
        assertEquals("2026-W46", state.week());
        assertEquals(5L, (long) state.points().get("a"));
    }
}
