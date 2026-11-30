package pl.lokos.core.onboarding;

import java.util.Locale;
import java.util.Set;

/**
 * A real event that unlocks a contextual tip. Command-based signals are recognised from what the player actually types
 * (name or alias of the registered command); other signals are raised directly by the system that owns the mechanic.
 */
public enum Signal {
    CRAFT("craft", Set.of("crafting", "receptury")),
    PLOT_PLACED("plot_placed", Set.of()),
    MAP("map", Set.of("warp", "miejsce", "miejsca", "mapa", "sektory")),
    MARKET("market", Set.of("market", "rynek", "wystaw")),
    PASS("pass", Set.of("karnet", "przepustka")),
    EVENTS("events", Set.of("eventy", "wydarzenia")),
    ABYSS("abyss", Set.of("otchlan", "smok", "otchaln")),
    DAILY("daily", Set.of("codzienne", "daily"));

    private final String scene;
    private final Set<String> commands;

    Signal(String scene, Set<String> commands) {
        this.scene = scene;
        this.commands = commands;
    }

    /** Id of the {@link GuideScene} this signal unlocks. */
    public String scene() { return scene; }

    /** Command labels (name and aliases) that raise this signal. */
    public Set<String> commands() { return commands; }

    /** The signal raised by a typed command line such as {@code /Warp spawn}, or null. */
    public static Signal ofCommandLine(String line) {
        if (line == null) return null;
        String text = line.strip();
        if (text.startsWith("/")) text = text.substring(1);
        int space = text.indexOf(' ');
        String label = (space < 0 ? text : text.substring(0, space)).toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        for (Signal signal : values()) if (signal.commands.contains(label)) return signal;
        return null;
    }
}
