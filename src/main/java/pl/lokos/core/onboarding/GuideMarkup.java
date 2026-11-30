package pl.lokos.core.onboarding;

import java.util.ArrayList;
import java.util.List;

/**
 * Tiny markup of the dialog texts: {@code **emphasis**} and {@code `/command`}. Pure string logic, so it is testable
 * without the server; {@link DialogView} turns the runs into adventure components.
 */
public final class GuideMarkup {
    public enum Style { PLAIN, EMPHASIS, COMMAND }

    public record Run(String text, Style style) { }

    private GuideMarkup() { }

    /** Splits a paragraph into styled runs. A marker without its closing partner stays literal text. */
    public static List<Run> parse(String text) {
        List<Run> runs = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("**", i)) {
                int end = text.indexOf("**", i + 2);
                if (end > i + 2) {
                    flush(runs, plain);
                    runs.add(new Run(text.substring(i + 2, end), Style.EMPHASIS));
                    i = end + 2;
                    continue;
                }
            } else if (text.charAt(i) == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > i + 1) {
                    flush(runs, plain);
                    runs.add(new Run(text.substring(i + 1, end), Style.COMMAND));
                    i = end + 1;
                    continue;
                }
            }
            plain.append(text.charAt(i));
            i++;
        }
        flush(runs, plain);
        return runs;
    }

    /** The text as the player reads it, without markers. */
    public static String plain(String text) {
        StringBuilder out = new StringBuilder();
        for (Run run : parse(text)) out.append(run.text());
        return out.toString();
    }

    /** Every {@code `...`} token of the text, e.g. {@code /ustawdom <nazwa>}. */
    public static List<String> commands(String text) {
        List<String> out = new ArrayList<>();
        for (Run run : parse(text)) if (run.style() == Style.COMMAND) out.add(run.text());
        return out;
    }

    private static void flush(List<Run> runs, StringBuilder plain) {
        if (plain.length() > 0) {
            runs.add(new Run(plain.toString(), Style.PLAIN));
            plain.setLength(0);
        }
    }
}
