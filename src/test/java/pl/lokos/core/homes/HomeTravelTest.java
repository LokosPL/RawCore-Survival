package pl.lokos.core.homes;

import org.junit.jupiter.api.Test;
import pl.lokos.core.helpers.SafeLanding.Problem;

import static org.junit.jupiter.api.Assertions.*;

class HomeTravelTest {
    @Test void aJumpOrAPushDoesNotCancelTheJourneyButWalkingDoes() {
        assertFalse(HomeService.movedAway(0, 1.25, 0));
        assertFalse(HomeService.movedAway(.4, 0, .4));
        assertTrue(HomeService.movedAway(1, 0, 0));
        assertTrue(HomeService.movedAway(0, -3, 0));
    }
    @Test void everyRefusalSaysWhereAndWhatToDo() {
        for (Problem problem : new Problem[]{Problem.BLOCKED, Problem.NO_FLOOR, Problem.DANGER}) {
            String text = HomeService.trouble(problem, "X: 1, Y: 64, Z: 2", "baza");
            assertTrue(text.contains("X: 1, Y: 64, Z: 2") && text.contains("/ustawdom baza"), text);
        }
        assertNotEquals(HomeService.trouble(Problem.BLOCKED, "", "a"), HomeService.trouble(Problem.DANGER, "", "a"));
    }
}
