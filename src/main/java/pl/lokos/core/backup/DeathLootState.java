package pl.lokos.core.backup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Items that dropped at a death and now lie in the player's head instead of on the ground. Any player may take them
 * one by one while the head is visible; whatever is left falls to the ground when the head expires.
 * Items are Paper {@code serializeAsBytes} in Base64; an empty string is a slot already taken.
 * Stored as one JSON document through StateFile, so no SQL migration is needed.
 */
public record DeathLootState(Map<String, Entry> entries) {
    public static final int MAX_SLOTS = 54;

    public DeathLootState {
        entries = entries == null ? Map.of() : Map.copyOf(entries);
    }

    public DeathLootState() {
        this(Map.of());
    }

    public record Entry(String owner, String ownerName, String world, double x, double y, double z, long expires,
                        List<String> items) {
        public Entry {
            ownerName = ownerName == null ? "" : ownerName;
            items = items == null ? List.of() : List.copyOf(items.stream().map(s -> s == null ? "" : s).toList());
        }

        public boolean empty() {
            for (String item : items) if (!item.isEmpty()) return false;
            return true;
        }

        public int left() {
            int count = 0;
            for (String item : items) if (!item.isEmpty()) count++;
            return count;
        }

        /** The same entry with {@code slot} taken; null when the slot no longer holds exactly {@code expected}. */
        public Entry take(int slot, String expected) {
            if (slot < 0 || slot >= items.size() || expected == null || expected.isEmpty()
                    || !items.get(slot).equals(expected)) return null;
            List<String> next = new ArrayList<>(items);
            next.set(slot, "");
            return new Entry(owner, ownerName, world, x, y, z, expires, next);
        }
    }

    public Entry entry(UUID death) {
        return death == null ? null : entries.get(death.toString());
    }

    public DeathLootState with(UUID death, Entry entry) {
        Map<String, Entry> next = new HashMap<>(entries);
        if (entry == null) next.remove(death.toString());
        else next.put(death.toString(), entry);
        return new DeathLootState(next);
    }

    public void validate() {
        for (var e : entries.entrySet()) {
            UUID.fromString(e.getKey());
            Entry entry = e.getValue();
            if (entry == null || entry.items().size() > MAX_SLOTS || entry.world() == null || entry.owner() == null)
                throw new IllegalArgumentException("Łup z głowy: błędny wpis " + e.getKey());
            UUID.fromString(entry.world());
            UUID.fromString(entry.owner());
        }
    }
}
