package pl.lokos.core.zone;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Persistent zone war data: the current week's points per plot and last week's winners. The zone itself is not stored:
 * it follows the spawn region (see {@link ZoneService}); fields written by older versions are ignored when loading.
 */
public record ZoneState(String week, Map<String, Long> points, String lastWeek, List<Winner> lastWinners) {
    public record Winner(String plotId, String ownerName, long points) {}

    public ZoneState {
        week = week == null ? "" : week;
        lastWeek = lastWeek == null ? "" : lastWeek;
        points = points == null ? Map.of() : Map.copyOf(points);
        lastWinners = lastWinners == null ? List.of() : List.copyOf(lastWinners);
    }

    public ZoneState() {
        this("", Map.of(), "", List.of());
    }

    public ZoneState scored(Iterable<String> plotIds, int amount) {
        Map<String, Long> next = new HashMap<>(points);
        for (String id : plotIds) next.merge(id, (long) amount, Long::sum);
        return new ZoneState(week, next, lastWeek, lastWinners);
    }

    /** Starts a new competition week: remembers the finished one and clears the points. */
    public ZoneState rolled(String newWeek, List<Winner> winners) {
        return new ZoneState(newWeek, Map.of(), week.isEmpty() ? lastWeek : week, week.isEmpty() ? lastWinners : winners);
    }

    public void validate() {
        if (points.size() > 100_000) throw new IllegalArgumentException("Strefa: zbyt wiele wpisów.");
    }
}
