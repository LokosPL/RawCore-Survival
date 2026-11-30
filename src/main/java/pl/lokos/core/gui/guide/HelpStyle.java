package pl.lokos.core.gui.guide;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import pl.lokos.core.helpers.BrandGradientPolicy;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The handbook's display-only palette. Does not restyle other menus or player items. */
final class HelpStyle {
    static final int LORE_WIDTH = 42;
    private static final TextColor TEXT = TextColor.color(0xC8C7C2);
    private static final TextColor MUTED = TextColor.color(0x969B96);
    private static final TextColor COLON = TextColor.color(0x555555);
    private static final TextColor GOLD_START = TextColor.color(0xD6A947);
    private static final TextColor GOLD_END = TextColor.color(0xFFE7A3);
    private static final TextColor MINT_START = TextColor.color(0x91D8AB);
    private static final TextColor MINT_END = TextColor.color(0xC4F0C3);
    private static final Style BODY = Style.style(TEXT).decoration(TextDecoration.ITALIC, false);
    private static final Pattern HEX = Pattern.compile("(?i)&#([0-9a-f]{6})");
    private static final Pattern COMMAND = Pattern.compile("(?<![\\p{L}\\p{N}/:.])/[\\p{L}][\\p{L}\\p{N}_-]*");
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\p{L}\\p{N}])[-+]?\\d+(?:[ \\u00a0\\u202f]\\d{3})*(?:[.,]\\d+)?"
                    + "(?:[:/–-]\\d+(?:[.,]\\d+)?)*(?:%| ?(?:zł|PLN|\\$))?(?![\\p{L}\\p{N}])");
    private static final Pattern BRAND = Pattern.compile("(?i)(?<![\\p{L}\\p{N}./])RawCraft(?:\\.pl)?(?![\\p{L}\\p{N}])");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private record Glyph(String text, Style style) { }

    private HelpStyle() { }

    /** Inventory title in the Core frame: grey "» … «" around the gold handbook gradient (as in every Core menu). */
    static Component title(String caption) {
        Component arrows = Component.text("» ", TextColor.color(0x555555));
        return Component.empty().decoration(TextDecoration.ITALIC, false).append(arrows).append(name(caption))
                .append(Component.text(" «", TextColor.color(0x555555))).font(net.kyori.adventure.key.Key.key("minecraft", "default"));
    }
    /** Item name in the Core frame: "» Title «" with grey arrows and the handbook gradient inside. */
    static Component itemName(String caption) {
        return Component.empty().decoration(TextDecoration.ITALIC, false)
                .append(Component.text("» ", TextColor.color(0x555555)).decoration(TextDecoration.ITALIC, false))
                .append(name(caption))
                .append(Component.text(" «", TextColor.color(0x555555)).decoration(TextDecoration.ITALIC, false));
    }

    static Component name(String caption) {
        String clean = plain(caption).replaceAll("[»«←→⬅•✦✧★☆\\p{So}]", " ")
                .replaceAll("\\s+", " ").strip();
        List<Glyph> glyphs = parse(clean);
        gradient(glyphs, 0, clean.length(), GOLD_START, GOLD_END);
        brand(glyphs);
        punctuation(glyphs);
        return component(glyphs).decoration(TextDecoration.BOLD, true);
    }

    /** Wrap complete, styled paragraphs before attaching the final component lore. */
    static List<Component> lore(String... paragraphs) {
        List<Component> lines = new ArrayList<>();
        if (paragraphs == null) return List.of();
        for (String paragraph : paragraphs) {
            if (paragraph == null) continue;
            for (String logical : paragraph.split("\\R", -1)) {
                if (plain(logical).isBlank()) {
                    if (!lines.isEmpty() && !isBlank(lines.getLast())) lines.add(Component.empty().style(BODY));
                    continue;
                }
                List<Glyph> glyphs = parse(logical);
                highlight(glyphs, COMMAND, MINT_START, MINT_END);
                highlight(glyphs, NUMBER, MINT_START, MINT_END);
                brand(glyphs);
                punctuation(glyphs);
                // Core lore: the first line of a paragraph gets the grey "» " marker, wrapped lines are indented under it.
                List<Component> wrapped = wrap(glyphs, LORE_WIDTH - 2);
                for (int i = 0; i < wrapped.size(); i++)
                    lines.add(Component.empty().style(BODY).append(Component.text(i == 0 ? "» " : "   ", TextColor.color(0x555555)))
                            .append(wrapped.get(i)));
            }
        }
        while (!lines.isEmpty() && isBlank(lines.getLast())) lines.removeLast();
        return List.copyOf(lines);
    }

    /** Caller supplies a short, contextual instruction, such as "Otwórz dział". */
    /** The Core click hint, e.g. "Otwórz rozdział" → " » Kliknij, aby otworzyć rozdział! «" (same as GuiTheme). */
    static Component actionHint(String caption) {
        String text = plain(caption).strip();
        String lower = text.isEmpty() ? "" : Character.toLowerCase(text.charAt(0)) + text.substring(1);
        String verb = lower.startsWith("otwórz") ? "otworzyć" + lower.substring("otwórz".length())
                : lower.startsWith("wróć") || lower.startsWith("wstecz") ? "wrócić"
                : lower.startsWith("zamknij") ? "zamknąć okno"
                : lower.startsWith("dalej") || lower.startsWith("przejdź") ? "przejść dalej"
                : lower.startsWith("pomiń") ? "pominąć" + lower.substring("pomiń".length())
                : "wybrać: " + lower;
        return pl.lokos.core.helpers.Colors.color(pl.lokos.core.helpers.ProfileGuiStyle.hint("Kliknij, aby " + verb))
                .decoration(TextDecoration.ITALIC, false);
    }

    static Component stat(String label, Object value) {
        String caption = plain(label).strip().replaceFirst("[:：]$", "");
        return Component.empty().style(BODY)
                .append(Component.text("» ", TextColor.color(0x555555)))
                .append(Component.text(caption, MUTED))
                .append(Component.text(":", COLON))
                .append(Component.text(" ", TEXT))
                .append(number(value));
    }

    static Component number(Object value) {
        String display;
        if (value instanceof Number number) {
            NumberFormat format = NumberFormat.getNumberInstance(Locale.forLanguageTag("pl-PL"));
            format.setMaximumFractionDigits(8);
            display = format.format(number);
        } else display = value == null ? "" : plain(String.valueOf(value));
        return emphasis(display);
    }

    static Component command(String command) {
        return emphasis(command);
    }

    static Component emphasis(String value) {
        List<Glyph> glyphs = parse(value);
        gradient(glyphs, 0, content(glyphs).length(), MINT_START, MINT_END);
        punctuation(glyphs);
        return component(glyphs);
    }

    private static List<Glyph> parse(String source) {
        String raw = source == null ? "" : source.replace('§', '&')
                .replaceAll("[\\p{Co}\\uFE0F]", "");
        Matcher matcher = HEX.matcher(raw);
        StringBuilder normalized = new StringBuilder();
        while (matcher.find()) {
            StringBuilder replacement = new StringBuilder("&x");
            for (char digit : matcher.group(1).toCharArray()) replacement.append('&').append(digit);
            matcher.appendReplacement(normalized, Matcher.quoteReplacement(replacement.toString()));
        }
        matcher.appendTail(normalized);
        List<Glyph> glyphs = new ArrayList<>();
        flatten(LEGACY.deserialize(normalized.toString()), BODY, glyphs);
        return glyphs;
    }

    private static void flatten(Component node, Style parent, List<Glyph> result) {
        Style style = node.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET)
                .decoration(TextDecoration.ITALIC, false);
        if (node instanceof TextComponent text) text.content().codePoints()
                .forEach(cp -> result.add(new Glyph(new String(Character.toChars(cp)), style)));
        for (Component child : node.children()) flatten(child, style, result);
    }

    private static String plain(String source) { return content(parse(source)); }

    private static String content(List<Glyph> glyphs) {
        StringBuilder text = new StringBuilder();
        for (Glyph glyph : glyphs) text.append(glyph.text());
        return text.toString();
    }

    private static void highlight(List<Glyph> glyphs, Pattern pattern, TextColor from, TextColor to) {
        Matcher matcher = pattern.matcher(content(glyphs));
        while (matcher.find()) gradient(glyphs, matcher.start(), matcher.end(), from, to);
    }

    private static void gradient(List<Glyph> glyphs, int fromIndex, int toIndex, TextColor from, TextColor to) {
        int offset = 0;
        int first = -1;
        int last = -1;
        for (int i = 0; i < glyphs.size(); i++) {
            if (offset >= fromIndex && offset < toIndex) {
                if (first < 0) first = i;
                last = i;
            }
            offset += glyphs.get(i).text().length();
        }
        if (first < 0) return;
        for (int i = first; i <= last; i++) {
            float fraction = last == first ? 0 : (i - first) / (float) (last - first);
            Glyph glyph = glyphs.get(i);
            glyphs.set(i, new Glyph(glyph.text(), glyph.style().color(TextColor.lerp(fraction, from, to))));
        }
    }

    private static void brand(List<Glyph> glyphs) {
        String text = content(glyphs);
        Matcher matcher = BRAND.matcher(text);
        while (matcher.find()) {
            List<TextColor> colors = new ArrayList<>();
            for (BrandGradientPolicy.Part part : BrandGradientPolicy.server(matcher.group()))
                part.text().codePoints().forEach(cp -> colors.add(TextColor.color(Integer.parseInt(part.rgb(), 16))));
            int offset = 0;
            int color = 0;
            for (int i = 0; i < glyphs.size(); i++) {
                Glyph glyph = glyphs.get(i);
                if (offset >= matcher.start() && offset < matcher.end())
                    glyphs.set(i, new Glyph(glyph.text(), glyph.style().color(colors.get(color++))));
                offset += glyph.text().length();
            }
        }
    }

    private static void punctuation(List<Glyph> glyphs) {
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph glyph = glyphs.get(i);
            if (glyph.text().equals(":")) glyphs.set(i, new Glyph(":", glyph.style().color(COLON)));
            // The resource pack's coin carries its own colours and must retain a white tint.
            else if (glyph.text().equals("$"))
                glyphs.set(i, new Glyph("$", glyph.style().color(TextColor.color(0xFFFFFF))));
        }
    }

    private static List<Component> wrap(List<Glyph> glyphs, int width) {
        List<Component> result = new ArrayList<>();
        List<Glyph> line = new ArrayList<>();
        Glyph space = new Glyph(" ", BODY);
        for (int cursor = 0; cursor < glyphs.size();) {
            if (Character.isWhitespace(glyphs.get(cursor).text().codePointAt(0))) {
                space = new Glyph(" ", glyphs.get(cursor++).style());
                continue;
            }
            int end = cursor;
            while (end < glyphs.size() && !Character.isWhitespace(glyphs.get(end).text().codePointAt(0))) end++;
            int length = end - cursor;
            if (!line.isEmpty() && line.size() + 1 + length > width) {
                result.add(component(line));
                line.clear();
            }
            if (!line.isEmpty()) line.add(space);
            for (; cursor < end; cursor++) {
                if (line.size() == width) {
                    result.add(component(line));
                    line.clear();
                }
                line.add(glyphs.get(cursor));
            }
        }
        if (!line.isEmpty()) result.add(component(line));
        return result;
    }

    private static Component component(List<Glyph> glyphs) {
        Component result = Component.empty().style(BODY);
        for (Glyph glyph : glyphs) result = result.append(Component.text(glyph.text()).style(glyph.style()));
        return result;
    }

    private static boolean isBlank(Component component) {
        if (component instanceof TextComponent text && !text.content().isBlank()) return false;
        return component.children().stream().allMatch(HelpStyle::isBlank);
    }
}
