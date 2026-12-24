package pl.lokos.core.journey;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.lokos.core.journey.DevelopmentPath.State;
import pl.lokos.core.journey.DevelopmentPath.Status;
import pl.lokos.core.journey.DevelopmentPath.Step;
import pl.lokos.core.plots.PlotsState;

import static org.junit.jupiter.api.Assertions.*;

class DevelopmentPathTest {
    private static PlotsState.Plot plot(int farmer) {
        return new PlotsState.Plot(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "Jan", UUID.randomUUID().toString(),
                0, 64, 0, 0, 1, 0, 0, farmer, 1, Map.of(), Map.of(), Map.of(), null, 20);
    }

    @Test void newPlotSeesEveryStepWithReasonAndNextAction() {
        var state = new State(plot(0), 0, false, null, 0, 0);
        assertEquals(Step.GENERATOR, DevelopmentPath.next(state));
        assertEquals(Status.LOCKED, DevelopmentPath.status(Step.WORKSHOP, state));
        assertEquals(Status.LOCKED, DevelopmentPath.status(Step.DELIVERIES, state));
        for (Step step : Step.values()) {
            String text = String.join("\n", DevelopmentPath.lines(step, state));
            assertTrue(text.contains(step.purpose) && text.contains("Zyskasz") && text.contains("Kliknij"), step.name());
            if (DevelopmentPath.status(step, state) == Status.LOCKED) assertTrue(text.contains("Najpierw"), step.name());
        }
    }

    @Test void finishedPathHasNoNextStep() {
        var state = new State(plot(1), 1, true, SettlementText.blank("FORGE", 1), 1, 1);
        assertNull(DevelopmentPath.next(state));
        for (Step step : Step.values()) assertEquals(Status.DONE, DevelopmentPath.status(step, state));
    }

    @Test void settlementTextsUseTheRealRules() {
        var fresh = new Settlement("", "FARM", 0, 0, 50_000, 0, 0);
        String progress = String.join("\n", SettlementText.progress(fresh));
        for (String part : List.of("0/" + Settlement.MAX_LEVEL, "0/1000", "Brakuje: 1000 punktów i ")) assertTrue(progress.contains(part), progress);
        for (String focus : List.of("FARM", "FORGE", "WATCH")) for (String activity : List.of("harvest", "hunt", "workshop", "abyss", "contract", "explore")) {
            int weight = SettlementText.blank(focus, 0).weight(activity);
            long lines = SettlementText.points(focus).size();
            assertTrue(lines > 0);
            String row = SettlementText.WORK.stream().filter(r -> r[0].equals(activity)).findFirst().orElseThrow()[1];
            assertEquals(weight > 0, SettlementText.points(focus).stream().anyMatch(l -> l.contains("+" + weight + " ") && l.contains(row)));
        }
        assertNotNull(SettlementText.blocker(fresh, false));
        assertNull(SettlementText.blocker(new Settlement("", "FARM", 1, 0, 0, 75_000, 50), false));
        // The guide quotes these three levels literally.
        for (int level = 0; level < 3; level++) {
            assertEquals(1000L * (level + 1), SettlementText.blank("FARM", level).goal(), "pierwsze trzy poziomy bez zmian");
            assertEquals(300_000L * (level + 1), SettlementText.blank("FARM", level).cost());
        }
    }
}
