package pl.lokos.core.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pl.lokos.core.tutorial.BookText.BookPage;
import pl.lokos.core.tutorial.BookText.Face;
import pl.lokos.core.tutorial.BookText.Line;
import pl.lokos.core.tutorial.BookText.Run;

import java.util.List;

class BookContentTest {
    private final BookContent content = new BookContent("Nowogar");

    @Test void bookIsPrintedInWholeSpreads() {
        assertEquals(0, content.pageCount() % 2);
        for (int chapter = 0; chapter < BookContent.CHAPTERS.size(); chapter++)
            assertEquals(0, content.chapterPage(chapter) % 2, "chapter " + chapter + " starts on a left page");
    }

    @Test void everyPageFitsAndEveryLineIsNarrowerThanTheColumn() {
        for (BookPage page : content.pages()) {
            assertTrue(page.lines().size() <= BookLayout.BODY_LINES, "too many lines on page " + page.number());
            for (Line line : page.lines()) {
                assertTrue(line.width() <= BookLayout.RULER_PX, "line too wide on page " + page.number() + ": " + line.width());
                for (Run run : line.runs()) assertTrue(run.width() > 0 || run.text().isEmpty());
            }
            if (page.title() != null) assertTrue(Face.TITLE.width(page.title()) > 0);
        }
    }

    @Test void chaptersFillAtMostOneSpread() {
        for (int chapter = 0; chapter < BookContent.CHAPTERS.size(); chapter++) {
            int end = chapter + 1 < BookContent.CHAPTERS.size() ? content.chapterPage(chapter + 1) : content.pageCount();
            assertEquals(2, end - content.chapterPage(chapter), "chapter " + chapter + " should be one spread");
        }
    }

    @Test void contentsLinesJumpToTheirChapters() {
        BookPage toc = content.pages().get(1);
        List<Line> links = toc.lines().stream().filter(l -> l.action() != null).toList();
        assertEquals(BookContent.CHAPTERS.size(), links.size());
        for (int i = 0; i < links.size(); i++)
            assertEquals(new BookText.Page(content.chapterPage(i)), links.get(i).action());
    }

    @Test void welcomePageGreetsThePlayer() {
        boolean found = content.pages().get(0).lines().stream()
                .flatMap(l -> l.runs().stream()).anyMatch(r -> r.text().equals("Nowogar"));
        assertTrue(found);
    }

    @Test void commandLinesAreClickableUnlessTheyNeedArguments() {
        long clickable = content.pages().stream().flatMap(p -> p.lines().stream())
                .filter(l -> l.action() instanceof BookText.Command).count();
        assertTrue(clickable >= 10, "expected many clickable commands, got " + clickable);
        for (BookPage page : content.pages())
            for (Line line : page.lines())
                if (line.action() instanceof BookText.Command c) assertFalse(c.command().contains("<"));
    }

    @Test void wrappingNeverLeavesAShortWordAtTheEndOfALine() {
        List<Line> lines = BookText.wrap("Idź w stronę domu i wróć z lasu o świcie, a potem z radością zapisz wszystko.",
                BookText.BODY, 60f, 0, 0, null);
        for (Line line : lines) {
            String text = String.join("", line.runs().stream().map(Run::text).toList()).strip();
            for (String lone : new String[]{" w", " z", " i", " o", " u", " a"})
                assertFalse(text.endsWith(lone) && text.length() > 2, "dangling short word: " + text);
        }
    }

    @Test void paginationBalancesChapterSpreads() {
        List<Line> lines = BookText.chapterLines(List.of("Pierwszy akapit tekstu, który zajmie kilka linii na stronie.",
                "Drugi akapit, również dość długi, żeby wypełnić miejsce.", "Trzeci akapit.", "Czwarty akapit na koniec rozdziału."));
        List<BookPage> pages = BookText.spread("Test", lines, 15, 7);
        assertEquals(2, pages.size());
        assertEquals(7, pages.get(0).number());
        assertEquals(8, pages.get(1).number());
        assertFalse(pages.get(0).lines().isEmpty());
        assertFalse(pages.get(1).lines().isEmpty());
    }

    @Test void encodedTextOnlyGainsPenCharactersAndKeepsEveryLetter() {
        String text = "Zażółć gęślą jaźń, fajny język — „Księga” RawCraft";
        for (Face face : Face.values()) {
            String encoded = face.encode(text);
            StringBuilder letters = new StringBuilder();
            for (char c : encoded.toCharArray()) {
                boolean pen = c >= BookFontMetrics.PEN_BASE && c < BookFontMetrics.PEN_BASE + 0x200 * Face.values().length;
                if (!pen) letters.append(c);
                else assertTrue(c >= 0xE000 && c <= 0xF8FF, "pen characters live in the private-use area");
            }
            assertEquals(text, letters.toString(), face + " must keep the text itself untouched");
        }
    }

    @Test void everyCharacterOfTheBookHasMetricsAndAnEncoding() {
        for (Face face : Face.values())
            for (char c : BookFontMetrics.CHARS.toCharArray()) {
                assertTrue(face.width(c) > 0, face + " width of U+" + Integer.toHexString(c));
                assertTrue(face.encode(String.valueOf(c)).indexOf(c) >= 0);
            }
    }

    @Test void layoutConstantsAreConsistent() {
        assertEquals(BookLayout.TEXT_W, BookLayout.RULER_PX * BookLayout.PX * BookLayout.TEXT_SCALE, 1e-9);
        assertTrue(BookLayout.BODY_TOP - BookLayout.BODY_LINES * BookLayout.LINE_H > BookLayout.FOLIO_Y,
                "the body must end above the page number");
        assertTrue(BookLayout.LINE_LIMIT_PX < BookLayout.RULER_PX);
    }
}
