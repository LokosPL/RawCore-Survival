package pl.lokos.core.onboarding;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What a player has already been shown. Stored as one short string in the player's persistent data, so it survives
 * restarts, relogs and server moves, and is tolerant: unreadable data is treated as "nothing shown yet".
 *
 * <p>Format: {@code v1|w=<NEW|STARTED|DONE|SKIPPED>|p=<page>|t=<0|1>|s=<scene,scene>}.
 */
public record OnboardingState(Welcome welcome, int page, boolean tips, Set<String> seen) {
    public enum Welcome { NEW, STARTED, DONE, SKIPPED }

    public static final int MAX_SEEN = 64;

    public OnboardingState {
        if (welcome == null) welcome = Welcome.NEW;
        page = Math.max(0, page);
        seen = seen == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(seen));
    }

    public static OnboardingState fresh() {
        return new OnboardingState(Welcome.NEW, 0, true, Set.of());
    }

    /** A player who knew the server before onboarding existed: nothing is pushed on them, tips stay off until asked. */
    public static OnboardingState veteran() {
        return new OnboardingState(Welcome.DONE, 0, false, Set.of());
    }

    public boolean welcomeFinished() {
        return welcome == Welcome.DONE || welcome == Welcome.SKIPPED;
    }

    public boolean has(String scene) { return seen.contains(scene); }

    public OnboardingState withWelcome(Welcome value, int pageIndex) {
        return new OnboardingState(value, pageIndex, tips, seen);
    }

    public OnboardingState withTips(boolean value) {
        return new OnboardingState(welcome, page, value, seen);
    }

    public OnboardingState withSeen(String scene) {
        if (seen.contains(scene)) return this;
        Set<String> next = new LinkedHashSet<>(seen);
        next.add(scene);
        while (next.size() > MAX_SEEN) next.remove(next.iterator().next());
        return new OnboardingState(welcome, page, tips, next);
    }

    public String encode() {
        return "v1|w=" + welcome.name() + "|p=" + page + "|t=" + (tips ? 1 : 0) + "|s=" + String.join(",", seen);
    }

    /** Parses stored data; null, empty or damaged text gives {@link #fresh()}. */
    public static OnboardingState decode(String raw) {
        if (raw == null || !raw.startsWith("v1|")) return fresh();
        Welcome welcome = Welcome.NEW;
        int page = 0;
        boolean tips = true;
        Set<String> seen = new LinkedHashSet<>();
        for (String part : raw.substring(3).split("\\|")) {
            int eq = part.indexOf('=');
            if (eq < 1) continue;
            String key = part.substring(0, eq);
            String value = part.substring(eq + 1);
            switch (key) {
                case "w" -> {
                    try { welcome = Welcome.valueOf(value.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ignored) { }
                }
                case "p" -> {
                    try { page = Math.max(0, Math.min(Integer.parseInt(value), 99)); } catch (NumberFormatException ignored) { }
                }
                case "t" -> tips = !value.equals("0");
                case "s" -> {
                    for (String id : value.split(",")) if (id.matches("[a-z_]{1,24}")) seen.add(id);
                }
                default -> { }
            }
        }
        return new OnboardingState(welcome, page, tips, seen);
    }
}
