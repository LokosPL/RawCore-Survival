package pl.lokos.core.gui.guide;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HelpStyleTest {
    private record Visible(String text, Style style) { }

    @Test void polishParagraphWrapsWithoutLosingWordsSpacesOrPunctuation() {
        String paragraph = "Godzina pobytu w oficjalnej strefie daje 1 klucz AFK, maksymalnie 2 klucze na dzień."
                + " Panel /afk pokazuje postęp i muzykę, a klucze odbierzesz w /odbierz.";
        List<Component> lines = HelpStyle.lore(paragraph);
        assertTrue(lines.size() > 2);
        assertEquals(paragraph, String.join(" ", lines.stream().map(l -> plain(content(l))).toList()));
        assertTrue(plain(lines.getFirst()).startsWith("» "), "Core marker on the first line");
        for (int i = 0; i < lines.size(); i++) {
            Component line = lines.get(i);
            String text = plain(content(line));
            assertEquals(text.strip(), text);
            assertTrue(plain(line).codePointCount(0, plain(line).length()) <= 42, plain(line));
            if (i > 0) assertTrue(plain(line).startsWith("   "), "wrapped lines are indented under the marker");
            assertTrue(visible(line).stream().allMatch(g -> g.style().decoration(TextDecoration.ITALIC)
                    == TextDecoration.State.FALSE));
        }
    }

    @Test void authoredHexAndBoldSurviveWrappingInBothLegacyFormats() {
        String words = "Ten opis zachowuje przypisany kolor oraz pogrubienie również po przejściu do następnego wiersza";
        for (String color : List.of("&#A1B2C3", "&x&A&1&B&2&C&3", "§x§A§1§B§2§C§3")) {
            List<Component> lines = HelpStyle.lore(color + "&l&o" + words);
            assertTrue(lines.size() > 1);
            assertEquals(words, String.join(" ", lines.stream().map(l -> plain(content(l))).toList()));
            for (Component line : lines) for (Visible glyph : visible(content(line))) {
                assertEquals(TextColor.color(0xA1B2C3), glyph.style().color());
                assertEquals(TextDecoration.State.TRUE, glyph.style().decoration(TextDecoration.BOLD));
                assertEquals(TextDecoration.State.FALSE, glyph.style().decoration(TextDecoration.ITALIC));
            }
        }
    }

    @Test void numbersCommandsAndTimeStayIsolatedFromSurroundingDescription() {
        List<Component> lines = HelpStyle.lore("Saldo: 1200 zł, użyj /pomoc. Start: 20:00. Dalej opis.");
        List<Visible> glyphs = new ArrayList<>();
        for (Component line : lines) {
            if (!glyphs.isEmpty()) glyphs.add(new Visible(" ", Style.empty()));
            glyphs.addAll(visible(content(line)));
        }
        String text = glyphs.stream().map(Visible::text).reduce("", String::concat);
        assertEquals("Saldo: 1200 zł, użyj /pomoc. Start: 20:00. Dalej opis.", text);
        assertEquals(TextColor.color(0xC8C7C2), glyphs.get(text.indexOf("użyj")).style().color());
        assertEquals(TextColor.color(0xC8C7C2), glyphs.get(text.indexOf("Dalej")).style().color());
        assertEquals(TextColor.color(0x91D8AB), glyphs.get(text.indexOf("1200")).style().color());
        assertEquals(TextColor.color(0x91D8AB), glyphs.get(text.indexOf("/pomoc")).style().color());
        assertNotEquals(glyphs.get(text.indexOf("/pomoc")).style().color(),
                glyphs.get(text.indexOf("/pomoc") + 5).style().color());
        for (Visible glyph : glyphs) if (glyph.text().equals(":"))
            assertEquals(TextColor.color(0x555555), glyph.style().color());
    }

    @Test void titleHasReadableDefaultFontAndNoDecorativeOrPrivateUseGlyphs() {
        Component title = HelpStyle.title("&6» \ue90f RAWCRAFT • Pomoc «");
        assertEquals("» RAWCRAFT Pomoc «", plain(title));
        for (Visible glyph : visible(title)) {
            assertEquals(Key.key("minecraft", "default"), glyph.style().font());
            assertEquals(TextDecoration.State.FALSE, glyph.style().decoration(TextDecoration.ITALIC));
            assertTrue(glyph.text().codePoints().noneMatch(cp -> Character.getType(cp) == Character.PRIVATE_USE));
        }
        assertTrue(visible(title).stream().map(g -> g.style().color()).distinct().count() > 2);
    }

    @Test void summaryUsesPolishNumberFormattingAndDarkColonWithoutTintingCoin() {
        assertEquals("» Tematów: 12", plain(HelpStyle.stat("Tematów:", 12)));
        assertEquals("1\u00a0234,5", plain(HelpStyle.number(new BigDecimal("1234.50"))));
        Component price = HelpStyle.number("1 200 $");
        assertEquals("1 200 $", plain(price));
        assertEquals(TextColor.color(0xFFFFFF), visible(price).getLast().style().color());
        assertEquals(" » Kliknij, aby otworzyć dział! «", plain(HelpStyle.actionHint("Otwórz dział")));
    }

    @Test void freshParagraphResetsFormattingAndBlankSeparatorsRemainDeliberate() {
        List<Component> lines = HelpStyle.lore("&c&lWażna informacja", " ", "Zwykły opis", " ");
        assertEquals(3, lines.size());
        assertEquals("", plain(lines.get(1)));
        assertEquals("Zwykły opis", plain(content(lines.getLast())));
        for (Visible glyph : visible(content(lines.getLast()))) {
            assertEquals(TextColor.color(0xC8C7C2), glyph.style().color());
            assertNotEquals(TextDecoration.State.TRUE, glyph.style().decoration(TextDecoration.BOLD));
        }
        assertEquals(List.of(), HelpStyle.lore((String[]) null));
    }

    @Test void semanticHighlightsRemainReadableAgainstMinecraftTooltipBackground() {
        for (Component component : List.of(HelpStyle.number(1234), HelpStyle.command("/pomoc"),
                HelpStyle.name("Poradnik RAWCRAFT"), HelpStyle.actionHint("Otwórz dział"))) {
            for (Visible glyph : visible(component))
                assertTrue(contrast(glyph.style().color(), TextColor.color(0x100010)) >= 7.0,
                        glyph.text() + ": " + glyph.style().color());
        }
    }

    /** A lore line is [marker or indent, content]; the content keeps the authored style. */
    private static Component content(Component line) {
        return line.children().size() == 2 ? line.children().get(1) : line;
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static List<Visible> visible(Component component) {
        List<Visible> glyphs = new ArrayList<>();
        flatten(component, Style.empty(), glyphs);
        return glyphs;
    }

    private static void flatten(Component component, Style parent, List<Visible> glyphs) {
        Style style = component.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text) text.content().codePoints()
                .forEach(cp -> glyphs.add(new Visible(new String(Character.toChars(cp)), style)));
        for (Component child : component.children()) flatten(child, style, glyphs);
    }

    private static double contrast(TextColor foreground, TextColor background) {
        return (luminance(foreground) + 0.05) / (luminance(background) + 0.05);
    }

    private static double luminance(TextColor color) {
        return 0.2126 * linear(color.red()) + 0.7152 * linear(color.green()) + 0.0722 * linear(color.blue());
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
