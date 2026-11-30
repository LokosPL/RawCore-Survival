package pl.lokos.core.tutorial;

import java.util.ArrayList;
import java.util.List;

/**
 * Text engine of the reading book: a tiny markup, exact glyph widths (from the font files), word wrapping and
 * pagination. Everything here is pure (no Bukkit), so it is unit-tested.
 *
 * <p>Markup inside a paragraph: {@code *italic*}, {@code **bold**}, {@code `/komenda`} (bold, link colour).
 * Single-letter Polish words ("w", "z", "i", "o", "u", "a") are glued to the next word so no line ends with them.
 */
final class BookText {
    static final int BODY = 0x2B2118;
    static final int MUTED = 0x6B5B45;
    static final int HEAD = 0x7A4B12;
    static final int LINK = 0x1B5E8C;
    static final int LINK_HOT = 0x0B8F5A;
    static final int TITLE = 0x6B3E0E;

    enum Face {
        BODY("book", BookFontMetrics.BOOK, BookFontMetrics.BOOK_PRE, BookFontMetrics.BOOK_POST),
        ITALIC("book_italic", BookFontMetrics.BOOK_ITALIC, BookFontMetrics.BOOK_ITALIC_PRE, BookFontMetrics.BOOK_ITALIC_POST),
        BOLD("book_bold", BookFontMetrics.BOOK_BOLD, BookFontMetrics.BOOK_BOLD_PRE, BookFontMetrics.BOOK_BOLD_POST),
        TITLE("book_title", BookFontMetrics.BOOK_TITLE, BookFontMetrics.BOOK_TITLE_PRE, BookFontMetrics.BOOK_TITLE_POST);

        final String font;
        final float[] advances;
        private final String pre;
        private final String post;

        Face(String font, float[] advances, String pre, String post) {
            this.font = font;
            this.advances = advances;
            this.pre = pre;
            this.post = post;
        }

        float width(char c) {
            int i = BookFontMetrics.index(c == ' ' ? ' ' : c);
            if (i < 0) throw new IllegalArgumentException("No glyph metrics for U+" + Integer.toHexString(c) + " in book text");
            return advances[i];
        }

        float width(String s) {
            float w = 0;
            for (int i = 0; i < s.length(); i++) w += width(s.charAt(i));
            return w;
        }

        /**
         * The text as the client must receive it. The glyph sheets carry whole-unit advances, so every character is
         * surrounded by invisible space-provider characters that move the pen to the typeface's own advance
         * (see tools/resourcepack/book_fonts.py); {@link #width} is what the client ends up with.
         */
        String encode(String text) {
            int base = BookFontMetrics.PEN_BASE + 0x200 * ordinal();
            StringBuilder out = new StringBuilder(text.length() * 2);
            for (int k = 0; k < text.length(); k++) {
                char c = text.charAt(k);
                int i = BookFontMetrics.index(c);
                if (i < 0) throw new IllegalArgumentException("No glyph metrics for U+" + Integer.toHexString(c) + " in book text");
                if (pre.charAt(i) == '1') out.append((char) (base + 0x100 + i));
                out.append(c);
                if (post.charAt(i) == '1') out.append((char) (base + i));
            }
            return out.toString();
        }
    }

    record Run(String text, Face face, int rgb) {
        float width() {
            return face.width(text);
        }

        Run with(int colour) {
            return new Run(text, face, colour);
        }
    }

    /** What a click on a line does. */
    sealed interface Action permits Page, Command {}

    record Page(int page) implements Action {}

    record Command(String command) implements Action {}

    /** One visual line: runs left to right, an indent in pixels and an optional click action. */
    record Line(List<Run> runs, float indent, boolean centred, Action action) {
        static final Line BLANK = new Line(List.of(), 0, false, null);

        float width() {
            float w = indent;
            for (Run r : runs) w += r.width();
            return w;
        }

        boolean blank() {
            return runs.isEmpty();
        }

        Line recoloured(int rgb) {
            List<Run> out = new ArrayList<>();
            for (Run r : runs) out.add(r.with(rgb));
            return new Line(out, indent, centred, action);
        }
    }

    /** A page of the book: optional title, body lines (at most {@link BookLayout#BODY_LINES}) and the printed number. */
    record BookPage(String title, List<Line> lines, int number) {}

    private BookText() {}

    // ------------------------------------------------------------------------------------------------ markup
    /** Splits marked-up text into styled words; each word is a list of runs that must stay together. */
    private static List<List<Run>> words(String markup, int colour) {
        List<List<Run>> words = new ArrayList<>();
        List<Run> current = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        Face face = Face.BODY;
        int rgb = colour;
        boolean code = false;
        int i = 0;
        while (i < markup.length()) {
            char c = markup.charAt(i);
            if (c == '`') {
                flush(current, text, face, rgb);
                code = !code;
                face = code ? Face.BOLD : Face.BODY;
                rgb = code ? LINK : colour;
                i++;
                continue;
            }
            if (!code && c == '*') {
                boolean bold = i + 1 < markup.length() && markup.charAt(i + 1) == '*';
                flush(current, text, face, rgb);
                if (bold) {
                    face = face == Face.BOLD ? Face.BODY : Face.BOLD;
                    i += 2;
                } else {
                    face = face == Face.ITALIC ? Face.BODY : Face.ITALIC;
                    i++;
                }
                continue;
            }
            if (c == ' ' || c == '\n') {
                flush(current, text, face, rgb);
                if (!current.isEmpty()) {
                    words.add(current);
                    current = new ArrayList<>();
                }
                i++;
                continue;
            }
            text.append(c);
            i++;
        }
        flush(current, text, face, rgb);
        if (!current.isEmpty()) words.add(current);
        return glueShortWords(words);
    }

    private static void flush(List<Run> into, StringBuilder text, Face face, int rgb) {
        if (!text.isEmpty()) {
            into.add(new Run(text.toString(), face, rgb));
            text.setLength(0);
        }
    }

    private static boolean shortWord(List<Run> word) {
        if (word.size() != 1) return false;
        String t = word.get(0).text();
        return t.length() == 1 && "wzioua".indexOf(Character.toLowerCase(t.charAt(0))) >= 0;
    }

    /** "w domu" must not break after "w": the short word and its successor become one unit (joined by a space run). */
    private static List<List<Run>> glueShortWords(List<List<Run>> words) {
        List<List<Run>> out = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            List<Run> word = words.get(i);
            while (shortWord(word) && i + 1 < words.size()) {
                List<Run> glued = new ArrayList<>(word);
                glued.add(new Run(" ", Face.BODY, word.get(0).rgb()));
                glued.addAll(words.get(++i));
                word = glued;
            }
            out.add(word);
        }
        return out;
    }

    private static float width(List<Run> word) {
        float w = 0;
        for (Run r : word) w += r.width();
        return w;
    }

    // ------------------------------------------------------------------------------------------------ wrapping
    /** Wraps one paragraph into lines no wider than {@code limit} pixels; continuation lines get {@code hanging} px indent. */
    static List<Line> wrap(String markup, int colour, float limit, float firstIndent, float hanging, Action action) {
        List<Line> lines = new ArrayList<>();
        List<Run> runs = new ArrayList<>();
        float x = firstIndent;
        float indent = firstIndent;
        float space = Face.BODY.width(' ');
        for (List<Run> word : words(markup, colour)) {
            float w = width(word);
            float gap = runs.isEmpty() ? 0 : space;
            if (!runs.isEmpty() && x + gap + w > limit) {
                lines.add(new Line(runs, indent, false, action));
                runs = new ArrayList<>();
                x = hanging;
                indent = hanging;
                gap = 0;
            }
            if (gap > 0) runs.add(new Run(" ", Face.BODY, colour));
            if (w > limit - x) {
                // A single word longer than the line (should not occur in the content): cut it by characters.
                for (Run r : word) {
                    StringBuilder part = new StringBuilder();
                    for (char c : r.text().toCharArray()) {
                        if (x + r.face().width(part.toString()) + r.face().width(c) > limit && !part.isEmpty()) {
                            runs.add(new Run(part.toString(), r.face(), r.rgb()));
                            lines.add(new Line(runs, indent, false, action));
                            runs = new ArrayList<>();
                            part.setLength(0);
                            x = hanging;
                            indent = hanging;
                        }
                        part.append(c);
                    }
                    runs.add(new Run(part.toString(), r.face(), r.rgb()));
                    x += r.face().width(part.toString());
                }
                continue;
            }
            runs.addAll(word);
            x += gap + w;
        }
        if (!runs.isEmpty()) lines.add(new Line(runs, indent, false, action));
        return lines;
    }

    // ------------------------------------------------------------------------------------------------ authoring
    /** Content of one chapter as flowing blocks; see {@link #chapterLines}. */
    static List<Line> chapterLines(List<String> blocks) {
        List<Line> out = new ArrayList<>();
        boolean previousCommand = false;
        boolean previousBullet = false;
        for (String block : blocks) {
            if (block.equals("~")) {
                out.add(Line.BLANK);
                previousCommand = false;
                previousBullet = false;
                continue;
            }
            boolean command = block.startsWith("> ");
            boolean bullet = block.startsWith("- ");
            boolean tight = (command && previousCommand) || (bullet && previousBullet);
            if (!tight && !out.isEmpty() && !out.get(out.size() - 1).blank()) out.add(Line.BLANK);
            if (command) {
                // "> /komenda | opis" : a clickable command line (only when it needs no arguments)
                String[] parts = block.substring(2).split("\\|", 2);
                String name = parts[0].strip();
                String markup = "`" + name + "`" + (parts.length > 1 ? "  *" + parts[1].strip() + "*" : "");
                Action action = name.contains("<") ? null : new Command(name);
                out.addAll(wrap(markup, BODY, BookLayout.LINE_LIMIT_PX, 0, 8 * BookLayout.UNIT, action));
            } else if (bullet) {
                String mark = "\u2022\u00a0";
                out.addAll(wrap(mark + block.substring(2), BODY, BookLayout.LINE_LIMIT_PX, 0, Face.BODY.width(mark), null));
            } else if (block.startsWith("! ")) {
                out.addAll(wrap("*" + block.substring(2) + "*", MUTED, BookLayout.LINE_LIMIT_PX, 0, 0, null));
            } else {
                out.addAll(wrap(block, BODY, BookLayout.LINE_LIMIT_PX, 0, 0, null));
            }
            previousCommand = command;
            previousBullet = bullet;
        }
        return out;
    }

    /**
     * Flows lines onto pages of {@code capacity} lines each. A page never starts with a blank line; the first page
     * of a chapter keeps its title, the following ones get "title (n)".
     */
    static List<BookPage> paginate(String title, List<Line> lines, int capacity, int firstNumber) {
        List<BookPage> pages = new ArrayList<>();
        List<Line> current = new ArrayList<>();
        int number = firstNumber;
        for (Line line : lines) {
            if (current.isEmpty() && line.blank()) continue;
            if (current.size() >= capacity) {
                pages.add(new BookPage(pages.isEmpty() ? title : title + " (" + (pages.size() + 1) + ")", trim(current), number++));
                current = new ArrayList<>();
                if (line.blank()) continue;
            }
            current.add(line);
        }
        if (!current.isEmpty() || pages.isEmpty()) {
            pages.add(new BookPage(pages.isEmpty() ? title : title + " (" + (pages.size() + 1) + ")", trim(current), number));
        }
        return pages;
    }

    /**
     * Lays a chapter out on one spread: the text is split at a paragraph break so both pages are about equally full.
     * Longer chapters fall back to plain {@link #paginate}.
     */
    static List<BookPage> spread(String title, List<Line> lines, int capacity, int firstNumber) {
        List<Line> all = trim(lines);
        int n = all.size();
        if (n > 2 * capacity + 1 || n < 4) return paginate(title, all, capacity, firstNumber);
        int best = -1;
        for (int k = 2; k < n - 2; k++) {
            if (!all.get(k).blank()) continue;
            int left = k, right = n - k - 1;
            if (left > capacity || right > capacity) continue;
            if (best < 0 || Math.abs(left - right) < Math.abs(best - (n - best - 1))) best = k;
        }
        if (best < 0) return paginate(title, all, capacity, firstNumber);
        return List.of(new BookPage(title, trim(all.subList(0, best)), firstNumber),
                new BookPage(title + " (2)", trim(all.subList(best + 1, n)), firstNumber + 1));
    }

    private static List<Line> trim(List<Line> lines) {
        List<Line> out = new ArrayList<>(lines);
        while (!out.isEmpty() && out.get(out.size() - 1).blank()) out.remove(out.size() - 1);
        return out;
    }
}
