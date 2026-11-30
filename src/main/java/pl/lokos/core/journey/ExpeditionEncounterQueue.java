package pl.lokos.core.journey;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;

/** Main-thread retry outbox. SQL source receipts remain the authority for deduplication. */
public final class ExpeditionEncounterQueue {
    public record Encounter(UUID run, UUID player, String source, int points, long expires) {
        public Encounter {
            Objects.requireNonNull(run); Objects.requireNonNull(player);
            if (source == null || !source.matches("[A-Za-z0-9_:.-]{1,100}") || points < 1 || points > 5)
                throw new IllegalArgumentException("Spotkanie wyprawy.");
        }
    }
    public record Attempt(Encounter encounter, int number) {}
    private record Key(UUID run, String source) {}
    private static final class Pending {
        final Encounter encounter;
        long due;
        int attempts;
        Attempt flight;
        Pending(Encounter encounter, long now) { this.encounter = encounter; due = now; }
    }
    private final Map<Key, Pending> pending = new LinkedHashMap<>();
    private final int capacity, parallel;

    public ExpeditionEncounterQueue() { this(4096, 8); }
    public ExpeditionEncounterQueue(int capacity, int parallel) {
        if (capacity < 1 || parallel < 1 || parallel > capacity) throw new IllegalArgumentException("Queue limits");
        this.capacity = capacity; this.parallel = parallel;
    }
    public boolean offer(Encounter event, long now) {
        if (now >= event.expires()) return false;
        Key key = new Key(event.run(), event.source());
        if (pending.containsKey(key)) return true;
        expire(now);
        if (pending.size() >= capacity) return false;
        pending.put(key, new Pending(event, now));
        return true;
    }
    public List<Attempt> drain(long now) {
        expire(now);
        int slots = parallel - (int) pending.values().stream().filter(p -> p.flight != null).count();
        List<Attempt> out = new ArrayList<>();
        for (Pending p : pending.values()) {
            if (slots <= 0) break;
            if (p.flight != null || p.due > now) continue;
            p.flight = new Attempt(p.encounter, ++p.attempts);
            out.add(p.flight); slots--;
        }
        return List.copyOf(out);
    }
    public void complete(Attempt attempt, boolean retry, long now) {
        Encounter event = attempt.encounter(); Key key = new Key(event.run(), event.source());
        Pending p = pending.get(key);
        // A callback from a discarded attempt must not remove a newer entry with the same source.
        if (p == null || p.flight != attempt) return;
        if (!retry || now >= event.expires()) { pending.remove(key); return; }
        p.flight = null;
        p.due = now + Math.min(30_000L, 5_000L * Math.min(attempt.number(), 6));
    }
    public void discard(UUID run) { pending.entrySet().removeIf(e -> e.getKey().run().equals(run)); }
    public void clear() { pending.clear(); }
    public int size() { return pending.size(); }
    private void expire(long now) { pending.values().removeIf(p -> now >= p.encounter.expires()); }
    public static boolean retryable(Throwable error) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = error; cause != null && seen.add(cause); cause = cause.getCause())
            if (cause instanceof SQLException || cause instanceof RejectedExecutionException) return true;
        return false;
    }
}
