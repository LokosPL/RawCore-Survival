package pl.lokos.core.race;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Persistent Ghast race tracks (gates placed by administrators) and each rider's best time per track. */
public record RaceState(Map<String, Track> tracks) {
    public RaceState {
        tracks = tracks == null ? Map.of() : Map.copyOf(tracks);
    }

    public RaceState() {
        this(Map.of());
    }

    public record Gate(double x, double y, double z) {}

    public record Best(String name, long millis, long at) {}

    public record Track(String world, List<Gate> gates, Map<String, Best> best) {
        public Track {
            world = world == null ? "" : world;
            gates = gates == null ? List.of() : List.copyOf(gates);
            best = best == null ? Map.of() : Map.copyOf(best);
        }

        public Track withGate(Gate gate) {
            List<Gate> next = new ArrayList<>(gates);
            next.add(gate);
            return new Track(world, next, best);
        }

        /** Changing the layout invalidates old times: they were set on a different course. */
        public Track clearedBest() {
            return new Track(world, gates, Map.of());
        }

        public Track withBest(String uuid, Best value) {
            Map<String, Best> next = new HashMap<>(best);
            next.put(uuid, value);
            return new Track(world, gates, next);
        }

        public List<Best> top(int limit) {
            List<Best> rows = new ArrayList<>(best.values());
            rows.sort((a, b) -> Long.compare(a.millis(), b.millis()));
            return rows.subList(0, Math.min(limit, rows.size()));
        }
    }

    public RaceState with(String name, UnaryOperator<Track> edit, String worldIfNew) {
        Map<String, Track> next = new HashMap<>(tracks);
        Track current = next.getOrDefault(name, new Track(worldIfNew, List.of(), Map.of()));
        next.put(name, edit.apply(current));
        return new RaceState(next);
    }

    public RaceState without(String name) {
        Map<String, Track> next = new HashMap<>(tracks);
        next.remove(name);
        return new RaceState(next);
    }

    /** Records the time only when it is the rider's first or a better one. */
    public RaceState finished(String track, String uuid, String name, long millis, long now) {
        Track current = tracks.get(track);
        if (current == null) return this;
        Best old = current.best().get(uuid);
        if (old != null && old.millis() <= millis) return this;
        return with(track, t -> t.withBest(uuid, new Best(name, millis, now)), current.world());
    }

    public void validate() {
        if (tracks.size() > RaceRules.MAX_TRACKS) throw new IllegalArgumentException("Wyścigi: za dużo torów.");
        for (var entry : tracks.entrySet()) {
            if (!RaceRules.validName(entry.getKey()) || entry.getValue() == null
                    || entry.getValue().gates().size() > RaceRules.MAX_GATES)
                throw new IllegalArgumentException("Wyścigi: błędny tor.");
        }
    }
}
