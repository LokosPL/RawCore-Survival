package pl.lokos.core.tutorial;

import pl.lokos.core.tutorial.BookText.BookPage;
import pl.lokos.core.tutorial.BookText.Face;
import pl.lokos.core.tutorial.BookText.Line;
import pl.lokos.core.tutorial.BookText.Run;

import java.util.ArrayList;
import java.util.List;

/**
 * The text of "Księga RawCraft": welcome page, table of contents and eleven chapters. Only facts the server already
 * teaches elsewhere (/pomoc, automessages, item and crate texts) are written here.
 *
 * <p>Block syntax, see {@link BookText#chapterLines}: plain paragraph; {@code "> /komenda | opis"} clickable command;
 * {@code "- "} bullet; {@code "! "} muted aside; {@code "~"} extra blank line.
 */
final class BookContent {
    /** Chapter titles (table of contents) and the five bookmark groups. */
    static final List<String> CHAPTERS = List.of(
            "Pierwsze kroki", "Zlecenia", "Wyprawy i mapa", "Dom i działka", "Otchłań", "Wydarzenia",
            "Skrzynie i klucze", "Pieniądze", "Rangi i Premium", "Kosmetyki", "Pomoc");
    /** Bookmark ribbons: name and the first chapter each one opens. */
    static final List<String> TAB_NAMES = List.of("Start", "Dom i świat", "Skarby", "Konto", "Pomoc");
    static final int[] TAB_FIRST_CHAPTER = {0, 3, 6, 8, 10};

    private final List<BookPage> pages = new ArrayList<>();
    private final int[] chapterPage = new int[CHAPTERS.size()];

    BookContent(String nick) {
        List<List<BookPage>> chapters = new ArrayList<>();
        int number = 3;                                   // 1 = welcome, 2 = contents
        for (int i = 0; i < CHAPTERS.size(); i++) {
            List<BookPage> chapter = BookText.spread((i + 1) + ". " + CHAPTERS.get(i),
                    BookText.chapterLines(blocks(i)), BookLayout.BODY_LINES, number);
            chapterPage[i] = number - 1;                  // zero-based index in the page list
            if (chapter.size() % 2 != 0) {                // a chapter always fills whole spreads
                chapter = new ArrayList<>(chapter);
                chapter.add(new BookPage(null, List.of(), number + chapter.size()));
            }
            number += chapter.size();
            chapters.add(chapter);
        }
        pages.add(welcome(nick));
        pages.add(contents());
        chapters.forEach(pages::addAll);
        // The book is printed in spreads: pad to an even number of pages.
        if (pages.size() % 2 != 0) pages.add(new BookPage(null, List.of(), pages.size() + 1));
    }

    List<BookPage> pages() {
        return pages;
    }

    int pageCount() {
        return pages.size();
    }

    int chapterPage(int chapter) {
        return chapterPage[chapter];
    }

    /** Index of the chapter a page belongs to (-1 for welcome/contents). */
    int chapterOf(int page) {
        int found = -1;
        for (int i = 0; i < chapterPage.length; i++) if (chapterPage[i] <= page) found = i;
        return page < chapterPage[0] ? -1 : found;
    }

    // ------------------------------------------------------------------------------------------------ pages
    private static BookPage welcome(String nick) {
        List<Line> lines = new ArrayList<>();
        lines.add(Line.BLANK);
        lines.add(centred("Księga nowego gracza", Face.ITALIC, BookText.MUTED));
        lines.add(Line.BLANK);
        lines.add(centred("Witaj,", Face.BODY, BookText.BODY));
        lines.add(centred(nick, Face.BOLD, BookText.HEAD));
        lines.add(Line.BLANK);
        lines.addAll(BookText.wrap("Tu znajdziesz wszystko, co przyda się na start: od pierwszych kroków po Otchłań.",
                BookText.BODY, BookLayout.LINE_LIMIT_PX, 0, 0, null));
        lines.add(Line.BLANK);
        lines.add(centred("Kółko myszy: kartkuj", Face.ITALIC, BookText.MUTED));
        lines.add(centred("Kliknięcie: wybierz", Face.ITALIC, BookText.MUTED));
        lines.add(centred("Shift: zamknij księgę", Face.ITALIC, BookText.MUTED));
        return new BookPage("Księga RawCraft", lines, 1);
    }

    private static Line centred(String text, Face face, int rgb) {
        String plain = text.replace("*", "");
        return new Line(List.of(new Run(plain, face, rgb)), 0, true, null);
    }

    private BookPage contents() {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < CHAPTERS.size(); i++) {
            String number = (i + 1) + ".";
            String title = CHAPTERS.get(i);
            // dotted leader up to the page number, right aligned at the limit
            String page = String.valueOf(chapterPage[i] + 1);
            float used = Face.BODY.width(number + " " + title) + Face.BODY.width(page) + Face.BODY.width(' ') * 2;
            float dot = Face.BODY.width('·') + Face.BODY.width(' ') * 0.5f;
            int dots = Math.max(1, (int) ((BookLayout.LINE_LIMIT_PX - used) / dot));
            String leader = " " + "·".repeat(dots) + " ";
            List<Run> runs = new ArrayList<>();
            runs.add(new Run(number + " ", Face.BOLD, BookText.HEAD));
            runs.add(new Run(title, Face.BODY, BookText.LINK));
            runs.add(new Run(leader, Face.BODY, BookText.MUTED));
            runs.add(new Run(page, Face.BOLD, BookText.HEAD));
            lines.add(new Line(runs, 0, false, new BookText.Page(chapterPage[i])));
        }
        lines.add(Line.BLANK);
        lines.add(centred("Kliknij rozdział, by go otworzyć", Face.ITALIC, BookText.MUTED));
        return new BookPage("Spis treści", lines, 2);
    }

    // ------------------------------------------------------------------------------------------------ chapters
    static List<String> blocks(int chapter) {
        return switch (chapter) {
            case 0 -> List.of(
                    "Witaj na **RawCraft**! Zacznij od **spawnu**: czekają tam mistrzowie zleceń, NPC Wymiana czasu i wszystko, czego potrzebujesz na start.",
                    "Trzy komendy na dobry początek:",
                    "> /codzienne | nagroda za dzień",
                    "> /odbierz | klucze i przesyłki",
                    "> /pomoc | przewodnik",
                    "Plan na pierwszą godzinę:",
                    "- przyjmij zlecenie u mistrza na spawnie,",
                    "- zapisz swój dom komendą `/ustawdom`,",
                    "- zabezpiecz bazę działką.",
                    "Kolejność jest dowolna, ale dom i działka oszczędzą Ci najwięcej nerwów.",
                    "! Nie musisz poznać wszystkiego naraz. Ta księga zawsze czeka pod komendą /pomoc przewodnik.");
            case 1 -> List.of(
                    "Zlecenia to Twój główny sposób na rozwój. Na spawnie czeka sześciu mistrzów: **Drwal, Farmer, Górnik, Kowal, Kartograf** i **Wędkarz**.",
                    "Każdy daje inne cele. Przyjmij zlecenie u mistrza, wykonaj je i wróć po wypłatę.",
                    "Cele, postęp i pozostały czas widzisz w panelu po boku ekranu.",
                    "Za samą obecność na serwerze nic nie dostajesz. Nagrody płyną za to, co faktycznie zrobisz.",
                    "> /zlecenie | szczegóły celu",
                    "> /karnet | 50 poziomów nagród",
                    "Karnet rośnie, gdy grasz i wykonujesz zlecenia, a każdy poziom to kolejna nagroda.",
                    "! Nocą, między 22:00 a 06:00, obowiązują bonusy.");
            case 2 -> List.of(
                    "Świat jest duży i pełen sekretnych miejsc. Eksploruj go, a kolejne warpy zostaną odblokowane.",
                    "> /warp | miejsca odkryte",
                    "> /mapa | sektory i granica",
                    "> /tpa | do znajomego",
                    "Mapa pokazuje podział świata na sektory oraz granicę, za którą nie wyjdziesz.",
                    "**Kartograf** liczy tylko zlecenie przyjęte samodzielnie. Spawn i działki nie naliczają postępu.",
                    "! Przed wyprawą zabierz jedzenie i dobry sprzęt. Ustaw też dom, żeby było dokąd wracać.");
            case 3 -> List.of(
                    "Dom to punkt, do którego zawsze wrócisz. Ustaw go w bezpiecznym miejscu: poza spawnem, jego ochroną i granicą świata.",
                    "> /ustawdom <nazwa> | zapisz dom",
                    "> /dom | wróć do bazy",
                    "**Działka** chroni Twoją bazę i pozwala zarządzać dostępem. Zaprosisz na nią znajomych, ustawisz magazyn i rozwiniesz ją z czasem.",
                    "> /dzialka | panel działki",
                    "W panelu znajdziesz członków, magazyn i rozwój.",
                    "Recepturę rdzenia działki sprawdzisz w `/crafting`.",
                    "! Działka to Twoja twierdza. Zadbaj o nią, zanim wyruszysz daleko.");
            case 4 -> List.of(
                    "**Otchłań** to wyzwania dla odważnych: Smok, Nether i technologie działkowe.",
                    "Zanim wyruszysz dalej, przygotuj wyposażenie i poznaj zasady walki. Dobry sprzęt i zapas jedzenia robią tu ogromną różnicę.",
                    "> /otchlan | lista wyzwań",
                    "Wyzwania odblokowujesz stopniowo, więc każdy krok jest nowym celem.",
                    "Przed każdą wyprawą sprawdź trzy rzeczy:",
                    "- czy masz jedzenie i zapasowy sprzęt,",
                    "- czy dom jest ustawiony blisko,",
                    "- czy znasz zasady walki z celem.",
                    "! Nie spiesz się. Otchłań nie ucieka, a przygotowanie to połowa sukcesu.");
            case 5 -> List.of(
                    "Na serwerze regularnie odbywają się wydarzenia z nagrodami. Plan i aktywne wydarzenia zobaczysz w panelu.",
                    "> /wydarzenia | plan i aktywne",
                    "Godziny bywają różne, więc zaglądaj tu od czasu do czasu.",
                    "Nagrody oraz klucze zdobyte w wydarzeniach odbierzesz komendą:",
                    "> /odbierz | nagrody i klucze",
                    "Najlepsi uczestnicy niektórych wydarzeń zdobywają ekskluzywne kosmetyki. Warto zawalczyć o miejsce w rankingu.",
                    "! Wydarzenia to świetna okazja, by zdobyć coś wyjątkowego.");
            case 6 -> List.of(
                    "Skrzynie to losowe nagrody. Jest ich siedem typów: **zwykła, premium, specjalna, AFK, Ghast, kosmetyczna** i **eventowa**.",
                    "> /skrzynie | podgląd nagród",
                    "Klucze odbierzesz w `/odbierz`. Gdy masz ich więcej, otworzysz do **8 skrzyń naraz**.",
                    "> /klucze | stan kluczy",
                    "> /premium | klucz co 12 h",
                    "Skrzynia kosmetyczna daje wygląd na określony czas, a nagrody każdej skrzyni możesz podejrzeć przed otwarciem.",
                    "! Zbieraj klucze spokojnie. Nie musisz otwierać wszystkiego od razu.");
            case 7 -> List.of(
                    "Masz dwa osobne salda. Pierwsze to **pieniądze survival**, które zdobywasz w grze i w handlu. Drugie to **portfel WWW** w złotówkach.",
                    "> /pieniadze | saldo w grze",
                    "> /itemshop | portfel WWW",
                    "Handel z graczami:",
                    "> /market | oferty graczy",
                    "> /wystaw | wystaw przedmiot",
                    "> /przelej <nick> <kwota>",
                    "U NPC **Wymiana czasu** zamienisz godziny gry na klucze i Premium.",
                    "Na rynku i przy przelewie wybierz RawCoins, portfel (zł) albo pieniądze Survivalu ($).",
                    "! Pieniądze survival i portfel WWW to dwa osobne światy. Nie mieszaj ich.");
            case 8 -> List.of(
                    "Każdy zaczyna jako **Gracz**. Pomocnik, Admin i Właściciel to obsługa serwera. Rangi mają małą czcionkę, a wyższe ruchomy gradient na liście graczy.",
                    "**Premium** to dodatki dla wspierających:",
                    "- podwójne punkty karnetu z gry,",
                    "- klucz co 12 godzin,",
                    "- 30 ofert na rynku,",
                    "- 3 domy.",
                    "Media mają korzyści Premium.",
                    "> /itemshop | sklep",
                    "! Nic nie musisz kupować, by grać w pełni.");
            case 9 -> List.of(
                    "Czapki, skrzydła i zbroja Disco to tylko wygląd, bez żadnego wpływu na rozgrywkę.",
                    "Zdobędziesz je w skrzyni kosmetycznej na określony czas, a włączysz w `/profil`.",
                    "> /przedmioty | katalog",
                    "> /paczka | brak modeli?",
                    "Skrzydła potrafią machać, a czapki zmienisz, kiedy tylko chcesz. Część kosmetyków trafia też jako nagroda za wydarzenia i karnet.",
                    "! Jeśli zamiast kosmetyków widzisz zwykłe przedmioty, użyj komendy /paczka.");
            default -> List.of(
                    "W razie pytań nie wahaj się pytać. Obsługa chętnie pomoże, a ta księga zawsze czeka pod ręką.",
                    "> /pomoc przewodnik | ta księga",
                    "> /helpop <wiadomość>",
                    "> /discord | nasz Discord",
                    "Strona: **www.rawcraft.pl**",
                    "! Logowanie potwierdzaj wyłącznie przez bota serwera.",
                    "~",
                    "**Miłej gry!**");
        };
    }
}
