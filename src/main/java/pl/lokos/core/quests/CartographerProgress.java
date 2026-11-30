package pl.lokos.core.quests;

import java.util.*;
import static pl.lokos.core.quests.QuestData.*;

/** Read-only projection of accepted SQL events, never of queued exploration observations. */
public final class CartographerProgress {
    private CartographerProgress() {}

    public record Sector(UUID world, int x, int z) {
        public Sector { Objects.requireNonNull(world); }
    }

    public record View(UUID player, String job, long revision, List<QuestCatalog.Goal> goals,
                       Map<String, Integer> progress, Map<Sector, Set<String>> credited) {
        public View {
            Objects.requireNonNull(player);
            Objects.requireNonNull(job);
            goals = List.copyOf(goals);
            progress = Map.copyOf(progress);
            Map<Sector, Set<String>> copy = new HashMap<>();
            credited.forEach((sector, keys) -> copy.put(sector, Set.copyOf(keys)));
            credited = Map.copyOf(copy);
        }
        public boolean visited(Sector sector) { return credited.containsKey(sector); }
        public List<String> labels(Sector sector) {
            Set<String> keys = credited.getOrDefault(sector, Set.of());
            return goals.stream().filter(g -> keys.contains(g.key())).map(QuestCatalog.Goal::label).toList();
        }
    }

    public static boolean active(Board board, UUID player) {
        if (board == null || board.account() == null || board.job() == null || player == null) return false;
        Account account = board.account();
        Job job = board.job();
        return player.toString().equals(account.player) && job.id != null && !job.id.isBlank()
                && job.id.equals(account.active) && account.pending != null && account.pending.isBlank()
                && "ACTIVE".equals(job.state) && "kartograf".equals(job.patron)
                && job.members != null && job.members.stream().anyMatch(m -> m != null && player.toString().equals(m.player))
                && job.goals != null && !job.goals.isEmpty();
    }

    /** Journal IDs are job:member:world:sectorX:sectorZ:goal. No lore/PDC/client input is accepted. */
    public static View fromJournal(Board board, UUID player, Collection<String> events) {
        if (!active(board, player)) return null;
        Job job = board.job();
        Member member = job.member(player);
        List<QuestCatalog.Goal> goals = job.goalsFor(member).stream()
                .filter(g -> g.key().startsWith("explore_")).toList();
        if (goals.isEmpty()) return null;
        Set<String> allowed = new HashSet<>();
        goals.forEach(g -> { if (member.progress.getOrDefault(g.key(), 0) > 0) allowed.add(g.key()); });
        String prefix = job.id + ":" + player + ":";
        Map<Sector, Set<String>> credited = new HashMap<>();
        for (String event : events) {
            if (event == null || !event.startsWith(prefix)) continue;
            String[] fields = event.substring(prefix.length()).split(":", -1);
            if (fields.length != 4 || !allowed.contains(fields[3])) continue;
            try {
                UUID world = UUID.fromString(fields[0]);
                int x = Integer.parseInt(fields[1]), z = Integer.parseInt(fields[2]);
                if (!world.toString().equals(fields[0]) || !Integer.toString(x).equals(fields[1])
                        || !Integer.toString(z).equals(fields[2])) continue;
                credited.computeIfAbsent(new Sector(world, x, z), ignored -> new HashSet<>()).add(fields[3]);
            } catch (IllegalArgumentException malformed) {
                // Old/non-exploration journal sources do not describe a sector.
            }
        }
        return new View(player, job.id, job.revision, goals, member.progress, credited);
    }
}
