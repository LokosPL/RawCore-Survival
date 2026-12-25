package pl.lokos.core.onboarding;

import java.util.Locale;
import java.util.Set;
import pl.lokos.core.registry.CommandCatalog;

/**
 * A real event that unlocks a contextual tip. Command-based signals are recognised from what the player actually types
 * (name or alias of the registered command); other signals are raised directly by the system that owns the mechanic.
 */
public enum Signal {
    CRAFT("craft", CommandCatalog.labelsOf("crafting")),
    PLOT_PLACED("plot_placed", Set.of()),
    MAP("map", CommandCatalog.labelsOf("warp", "mapa")),
    MARKET("market", CommandCatalog.labelsOf("market", "wystaw")),
    PASS("pass", CommandCatalog.labelsOf("karnet")),
    EVENTS("events", CommandCatalog.labelsOf("eventy")),
    ABYSS("abyss", CommandCatalog.labelsOf("otchlan")),
    DAILY("daily", CommandCatalog.labelsOf("codzienne"));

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
