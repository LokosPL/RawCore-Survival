package pl.lokos.core.race;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RaceRulesTest {
    @Test void gateIsSphericalAroundItsCentre() {
        assertTrue(RaceRules.inGate(0, 0, 0, 3, 3, 3));
        assertFalse(RaceRules.inGate(0, 0, 0, 5, 5, 5));
        assertTrue(RaceRules.inGate(10, 64, 10, 10, 70, 10));
        assertFalse(RaceRules.inGate(10, 64, 10, 10, 72, 10));
    }

    @Test void trackNames() {
        assertTrue(RaceRules.validName("piekielny-tor"));
        assertFalse(RaceRules.validName("A"));
        assertFalse(RaceRules.validName("za dlugi nazwa toru!!"));
        assertFalse(RaceRules.validName(null));
    }

    @Test void timeFormat() {
        assertEquals("01:23.4", RaceRules.format(83_456));
        assertEquals("00:00.0", RaceRules.format(-5));
        assertEquals("10:00.0", RaceRules.format(600_000));
    }

    @Test void onlyBetterTimesReplaceTheBest() {
        RaceState state = new RaceState().with("tor", t -> t, "w");
        state = state.finished("tor", "u1", "Ala", 60_000, 1);
        state = state.finished("tor", "u1", "Ala", 70_000, 2);
        assertEquals(60_000, state.tracks().get("tor").best().get("u1").millis());
        state = state.finished("tor", "u1", "Ala", 50_000, 3);
        assertEquals(50_000, state.tracks().get("tor").best().get("u1").millis());
    }

    @Test void topIsSortedAndLimited() {
        RaceState state = new RaceState().with("tor", t -> t, "w");
        state = state.finished("tor", "a", "A", 90_000, 1).finished("tor", "b", "B", 50_000, 1).finished("tor", "c", "C", 70_000, 1);
        List<RaceState.Best> top = state.tracks().get("tor").top(2);
        assertEquals(2, top.size());
        assertEquals("B", top.get(0).name());
        assertEquals("C", top.get(1).name());
    }

    @Test void changingGatesClearsTimes() {
        RaceState state = new RaceState().with("tor", t -> t, "w").finished("tor", "a", "A", 1000, 1);
        state = state.with("tor", t -> t.withGate(new RaceState.Gate(1, 2, 3)).clearedBest(), "w");
        assertTrue(state.tracks().get("tor").best().isEmpty());
        assertEquals(1, state.tracks().get("tor").gates().size());
    }

    @Test void finishOnUnknownTrackIsIgnored() {
        RaceState state = new RaceState();
        assertSame(state, state.finished("nic", "a", "A", 1, 1));
    }
}
