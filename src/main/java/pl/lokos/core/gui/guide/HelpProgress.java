package pl.lokos.core.gui.guide;

import java.util.LinkedHashSet;
import java.util.Set;

/** Reading state only. Legacy tutorial rewards are deliberately never modified here. */
public record HelpProgress(boolean welcomed, String topic, int page, Set<String> read) {
    public HelpProgress {
        topic = topic != null && topic.matches("[a-z_]{1,24}") ? topic : "spawn";
        page = Math.max(0, Math.min(99, page));
        read = read == null ? Set.of() : Set.copyOf(read);
    }

    public static HelpProgress fresh() { return new HelpProgress(false, "spawn", 0, Set.of()); }

    public HelpProgress greeted() { return new HelpProgress(true, topic, page, read); }

    public HelpProgress visit(String topic, int page) {
        Set<String> seen = new LinkedHashSet<>(read);
        seen.add(topic);
        return new HelpProgress(true, topic, page, seen);
    }

    public String encode() {
        return "v1|w=" + (welcomed ? 1 : 0) + "|t=" + topic + "|p=" + page + "|r="
                + String.join(",", read.stream().sorted().toList());
    }

    public static HelpProgress decode(String raw) {
        if (raw == null || !raw.startsWith("v1|")) return fresh();
        boolean welcomed = false;
        String topic = "spawn";
        int page = 0;
        Set<String> read = new LinkedHashSet<>();
        for (String entry : raw.substring(3).split("\\|")) {
            int separator = entry.indexOf('=');
            if (separator < 1) continue;
            String value = entry.substring(separator + 1);
            switch (entry.substring(0, separator)) {
                case "w" -> welcomed = value.equals("1");
                case "t" -> topic = value;
                case "p" -> { try { page = Integer.parseInt(value); } catch (NumberFormatException ignored) { } }
                case "r" -> {
                    for (String id : value.split(","))
                        if (read.size() < 64 && id.matches("[a-z_]{1,24}")) read.add(id);
                }
                default -> { }
            }
        }
        return new HelpProgress(welcomed, topic, page, read);
    }

    /** Existing players retain their decision to finish/skip the previous introduction. */
    public static boolean legacySeen(String path, String onboarding, boolean oldSeen, boolean veteran) {
        return oldSeen || veteran || path != null && !path.isBlank()
                || onboarding != null && (onboarding.contains("|w=DONE|") || onboarding.contains("|w=SKIPPED|"));
    }
}
