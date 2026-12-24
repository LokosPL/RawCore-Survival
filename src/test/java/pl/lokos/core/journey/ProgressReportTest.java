package pl.lokos.core.journey;

import java.util.List;
import org.junit.jupiter.api.Test;
import pl.lokos.core.journey.ProgressReport.Mark;
import pl.lokos.core.journey.ProgressReport.Totals;
import pl.lokos.core.pass.BattlePassRules;

import static org.junit.jupiter.api.Assertions.*;

class ProgressReportTest {
    @Test void anHourListsOnlyWhatGrew() {
        var a = new Totals(0, 3, 10_000, BattlePassRules.threshold(3), 100, 10, 5, "a");
        var b = new Totals(ProgressReport.HOUR, 12, 80_000, BattlePassRules.threshold(5), 160, 94, 5, "a");
        String text = String.join("\n", ProgressReport.hour(a, b));
        for (String part : List.of("700", "9 zleceń", "3 → 5", "+60 pkt", "Wykopane rudy: &#FFE47A84")) assertTrue(text.contains(part), part + "\n" + text);
        assertFalse(text.contains("moby"));
        assertTrue(ProgressReport.hour(a, a).isEmpty(), "kto stał, nic nie dostaje");
        // Another plot has other points; that is not progress.
        assertFalse(String.join("\n", ProgressReport.hour(a, new Totals(1, 12, 80_000, 9_000_00, 9_000, 10, 5, "b"))).contains("Działka"));
    }
    @Test void returningPlayerSeesWhatHisPlotEarned() {
        var left = new Mark("a", 0, 10_000, 5);
        assertEquals(left, Mark.read(left.write()));
        assertNull(Mark.read("stary zapis"));
        long hours = 8 * ProgressReport.HOUR;
        var lines = ProgressReport.returned(left, new Mark("a", hours, 44_000, 1205));
        assertEquals("Nie było Cię 8 h.", lines.getFirst());
        assertTrue(lines.get(1).contains("340") && lines.get(2).contains("1.200"), lines.toString());
        assertTrue(ProgressReport.returned(left, new Mark("b", hours, 44_000, 1205)).isEmpty(), "inna działka");
        assertTrue(ProgressReport.returned(left, new Mark("a", 60_000, 44_000, 5)).isEmpty(), "krótka przerwa");
    }
}
