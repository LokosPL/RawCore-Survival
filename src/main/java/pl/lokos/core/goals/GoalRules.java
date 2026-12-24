package pl.lokos.core.goals;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import pl.lokos.core.crates.CrateType;

/** Three small daily tasks and long achievements. Both count ordinary play, so there is nothing to accept or hand in. */
public final class GoalRules {
    /** One thing the server counts for a player. {@code daily} 0: only an achievement. */
    public enum Track {
        ORES("Rudy", "Wykop rudy", "IRON_PICKAXE", 40, "rud", 100, 500, 2_500, 10_000, 30_000, 75_000),
        STONE("Kamień", "Wykop kamień lub łupek", "STONE", 256, "bloków", 1_000, 5_000, 25_000, 80_000, 200_000, 500_000),
        LOGS("Drewno", "Zetnij pnie", "OAK_LOG", 80, "pni", 200, 1_000, 5_000, 15_000, 40_000, 100_000),
        CROPS("Plony", "Zbierz plony z pola", "WHEAT", 128, "plonów", 500, 2_500, 10_000, 40_000, 120_000, 300_000),
        MOBS("Potwory i zwierzęta", "Pokonaj moby", "IRON_SWORD", 30, "mobów", 100, 500, 2_000, 7_500, 20_000, 50_000),
        FISH("Ryby", "Złów ryby", "FISHING_ROD", 12, "ryb", 25, 100, 400, 1_200, 3_000, 8_000),
        DISTANCE("Podróże", "Przejdź lub przepłyń", "LEATHER_BOOTS", 2_500, "m", 10_000, 50_000, 200_000, 600_000, 1_500_000, 4_000_000),
        CONTRACTS("Zlecenia NPC", "Oddaj zlecenie u NPC", "WRITABLE_BOOK", 1, "zleceń", 5, 25, 75, 150, 300, 800),
        DAYS("Pełne dni zadań", "", "CLOCK", 0, "dni", 3, 14, 45, 100, 200, 300);

        public final String title, task, icon, unit;
        public final int daily;
        private final long[] tiers;
        Track(String title, String task, String icon, int daily, String unit, long... tiers) {
            this.title = title; this.task = task; this.icon = icon; this.daily = daily; this.unit = unit; this.tiers = tiers;
        }
        public long tier(int number) { return tiers[number - 1]; }
        /** Tiers reached with this value, 0-6. */
        public int reached(long value) { int n = 0; while (n < tiers.length && value >= tiers[n]) n++; return n; }
    }
    public static final int TASKS = 3, TIERS = 6, WEEK_GOAL = 5, PASS_UNITS = 500;
    public static final long TASK_CENTS = 5_000;
    public static final CrateType DAY_KEY = CrateType.ZWYKLA, WEEK_KEY = CrateType.PREMIUM;
    private static final String[] RANKS = {"Nowicjusz", "Uczeń", "Fachowiec", "Ekspert", "Mistrz", "Legenda"};

    public record Reward(CrateType key, int amount) { public String text() { return amount + "× klucz " + key.title(); } }
    private GoalRules() {}

    public static String rank(int tier) { return RANKS[tier - 1]; }
    public static Reward reward(int tier) {
        return switch (tier) {
            case 1 -> new Reward(CrateType.ZWYKLA, 1);
            case 2 -> new Reward(CrateType.ZWYKLA, 3);
            case 3 -> new Reward(CrateType.PREMIUM, 1);
            case 4 -> new Reward(CrateType.PREMIUM, 2);
            case 5 -> new Reward(CrateType.SPECJALNA, 1);
            case 6 -> new Reward(CrateType.SPECJALNA, 2);
            default -> throw new IllegalArgumentException("Próg osiągnięcia");
        };
    }
    /** A stable order of all daily tasks for one player and day: the first three are his tasks, the next one is the swap. */
    static List<Track> order(UUID player, String day) {
        var pool = new ArrayList<Track>();
        for (Track track : Track.values()) if (track.daily > 0) pool.add(track);
        Collections.shuffle(pool, new Random(player.getMostSignificantBits() ^ player.getLeastSignificantBits() ^ LocalDate.parse(day).toEpochDay() * 0x9E3779B97F4A7C15L));
        return pool;
    }
    public static String monday(String day) { return LocalDate.parse(day).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString(); }

    /** The tasks of one day. {@code base} is the counter from the moment the day started for this player. */
    public record Day(String day, List<Track> tracks, List<Long> base, int done, boolean swapped) {
        public Day {
            tracks = List.copyOf(tracks); base = List.copyOf(base);
            if (tracks.size() != TASKS || base.size() != TASKS || done < 0 || done > 7) throw new IllegalArgumentException("Zadania dnia");
        }
        static Day fresh(UUID player, String day, Map<Track, Long> now) {
            var tracks = order(player, day).subList(0, TASKS);
            return new Day(day, tracks, tracks.stream().map(t -> now.getOrDefault(t, 0L)).toList(), 0, false);
        }
        public boolean done(int task) { return (done & 1 << task) != 0; }
        public int finished() { return Integer.bitCount(done); }
        public boolean full() { return done == 7; }
        /** A counter lower than its start means a new world or restored player data: count from zero. */
        public long progress(int task, Map<Track, Long> now) {
            long goal = tracks.get(task).daily;
            if (done(task)) return goal;
            long value = now.getOrDefault(tracks.get(task), base.get(task)), start = base.get(task);
            return Math.min(goal, value < start ? value : value - start);
        }
        /** The same day with one unfinished task replaced by the next one in the order. */
        Day swap(UUID player, int task, Map<Track, Long> now) {
            if (swapped || done(task)) throw new IllegalArgumentException("Tego zadania nie można już wymienić.");
            Track next = order(player, day).stream().filter(t -> !tracks.contains(t)).findFirst().orElseThrow();
            var newTracks = new ArrayList<>(tracks); var newBase = new ArrayList<>(base);
            newTracks.set(task, next); newBase.set(task, now.getOrDefault(next, 0L));
            return new Day(day, newTracks, newBase, done, true);
        }
        String write() {
            var out = new StringBuilder();
            for (int i = 0; i < TASKS; i++) out.append(i == 0 ? "" : ",").append(tracks.get(i).name()).append(':').append(base.get(i));
            return out.toString();
        }
        static Day read(String day, String tasks, int done, boolean swapped) {
            var tracks = new ArrayList<Track>(); var base = new ArrayList<Long>();
            for (String part : tasks.split(",")) {
                String[] pair = part.split(":");
                tracks.add(Track.valueOf(pair[0])); base.add(Long.parseLong(pair[1]));
            }
            return new Day(day, tracks, base, done, swapped);
        }
    }
    public record Tier(Track track, int number) {}
    /** Reached and not yet paid, lowest first. */
    static List<Tier> due(Map<Track, Long> now, java.util.Set<Tier> paid) {
        var out = new ArrayList<Tier>();
        for (Track track : Track.values()) for (int n = 1; n <= track.reached(now.getOrDefault(track, 0L)); n++)
            if (!paid.contains(new Tier(track, n))) out.add(new Tier(track, n));
        return out;
    }
    static Map<Track, Long> values() { return new EnumMap<>(Track.class); }
    /** Distances are shown in kilometres from one kilometre up. */
    public static String amount(Track track, long value) {
        if (track == Track.DISTANCE && value >= 1000) return (value % 1000 == 0 ? String.valueOf(value / 1000) : String.format(java.util.Locale.forLanguageTag("pl-PL"), "%.1f", Math.floor(value / 100d) / 10)) + " km";
        return String.format(java.util.Locale.ROOT, "%,d", value).replace(',', ' ') + " " + (track == Track.DISTANCE ? "m" : track == Track.CONTRACTS && value == 1 ? "zlecenie" : track.unit);
    }
}
