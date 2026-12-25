package pl.lokos.core.items.forge;

import java.util.List;
import java.util.random.RandomGenerator;
import pl.lokos.core.onboarding.GuideScene;
import pl.lokos.core.onboarding.GuideScene.Kind;
import pl.lokos.core.onboarding.GuideVoice;

/** Everything Master Gniewko says: conversations in a window and short lines while he works. */
public final class SmithTalk {
    private SmithTalk() {}
    public static final String NAME = "Mistrz Gniewko";
    public static final GuideScene WELCOME = scene("kuznia_powitanie", "Pokaż kuźnię",
            "Cofnij się, **{gracz}**, bo iskry lecą! Jestem **Gniewko**. Ten piec nie zgasł od czterdziestu lat.\n"
                    + "Zwykłe kowadło nie ruszy **przedmiotów specjalnych**. Pęka. Moje nie.",
            "Daj mi broń, narzędzie albo część zbroi z mocą serwera, a ja ją **wzmocnię**.\n"
                    + "Każdy przedmiot zniesie najwyżej **" + ForgeRules.MAX_UPGRADES + " ulepszeń**. Potem metal ma dość, więc wybieraj z głową.",
            "Do pracy potrzebuję **Eliksiru Kuźni** i Twojego doświadczenia.\n"
                    + "Eliksir uwarzymy razem. Po składniki pójdziesz do Netheru, do pradawnych miast i do kopalni.\n"
                    + "To co, pokażesz mi, co tam masz?");
    public static final GuideScene NO_PLOT = scene("kuznia_bez_dzialki", "Do zobaczenia",
            "Dobry sprzęt, **{gracz}**. Ale ja pracuję tylko dla gospodarzy.\n"
                    + "Załóż **działkę** albo dołącz do czyjejś ekipy. Rdzeń działki zrobisz według `/crafting`.\n"
                    + "Potem wróć. Piec poczeka, on i tak nie zgaśnie.");
    public static final GuideScene ASK = scene("kuznia_pytania", "Wracam do kucia",
            "Oprzyj się o ścianę, byle nie o tę gorącą. O co chcesz zapytać, **{gracz}**?");
    public static final GuideScene WORK = scene("kuznia_praca", "Rozumiem",
            "Kliknij w swoim ekwipunku przedmiot specjalny. Położę go na kowadle, a na dole zobaczysz, co mogę zrobić.\n"
                    + "Każde ulepszenie to **jeden poziom** zaklęcia. Płacisz eliksirem i poziomami doświadczenia.\n"
                    + "Umiem też **naprawić** przedmiot i przekuć diament w **netheryt**.");
    public static final GuideScene ELIXIR = scene("kuznia_eliksir", "Rozumiem", elixirText());
    public static final GuideScene ADVICE = scene("kuznia_rada", "Dzięki, mistrzu",
            "Masz pięć ulepszeń na przedmiot, więc ustal, do czego ma służyć.\n"
                    + "Kilof? Najpierw **Wydajność**, potem **Szczęście**. Zbroja? **Ochrona**.\n"
                    + "Na koniec zostaw miejsce na **Naprawę**. Kosztuje więcej, ale przedmiot sam wraca do formy.");
    public static final GuideScene STORY = scene("kuznia_mlot", "Niezła historia",
            "Ten młot wykuł mój dziadek ze **spadającej gwiazdy**. Bił w nią trzy noce, a gwiazda biła jego.\n"
                    + "Raz mi go ukradli. Złodzieja znalazłem po śladach: trzy stopione kowadła i jedna bardzo smutna krowa.\n"
                    + "Młot oddał sam. Mówił, że w nocy **nuci**.");
    public static final GuideScene JOKE = scene("kuznia_zart", "Ha, dobre",
            "Wiesz, czemu creeper nie ma kuźni? Bo każda robota mu się **rozlatuje**.\n"
                    + "Śmiej się, śmiej. Czterdzieści lat go dopracowuję.");

    public static List<GuideScene> scenes() { return List.of(WELCOME, NO_PLOT, ASK, WORK, ELIXIR, ADVICE, STORY, JOKE); }

    private static GuideScene scene(String id, String finish, String... pages) {
        return new GuideScene(id, Kind.NPC, GuideVoice.KUZNIA, List.of(pages), finish, false);
    }
    /** Read from the rules, so the smith never asks for something else than the window does. */
    private static String elixirText() {
        StringBuilder list = new StringBuilder();
        ForgeRules.ingredients().forEach((material, amount) -> list.append(list.isEmpty() ? "" : ", ").append(amount).append("× ").append(ForgeRules.ingredientName(material).toLowerCase(java.util.Locale.forLanguageTag("pl"))));
        return "**Eliksir Kuźni** rozgrzewa metal od środka. Bez niego zaklęcie spłynie jak woda.\n"
                + "Na jeden potrzebuję: " + list + ". Do tego **" + ForgeRules.BREW_LEVELS + " poziomów** doświadczenia.\n"
                + "Nosisz składniki przy sobie? Kliknij butelkę w oknie kuźni.";
    }

    enum Mood { HELLO, ITEM, POOR, FULL, DONE, BREWED, REPAIRED, NETHERITE, WRONG, WAIT }
    static List<String> lines(Mood mood) {
        return switch (mood) {
            case HELLO -> List.of("No, pokaż, co tam masz.", "Piec gorący, ręce wolne. Co kujemy?", "Tylko nie dotykaj kowadła. Ostatni klient dotknął.",
                    "Uważaj na iskry. Brwi odrastają powoli.");
            case ITEM -> List.of("Uuu, ładna robota. Zobaczmy, co da się zrobić.", "Czuć w tym moc. Co wzmacniamy?", "Porządny kawałek metalu. Wybieraj.");
            case POOR -> List.of("Bez eliksiru i doświadczenia nie podejdę do kowadła.", "Czegoś tu brakuje. Zajrzyj na czerwone linijki.", "Chciałbym, ale nie mam z czego.");
            case FULL -> List.of("Ten metal ma już dość. Jeszcze jedno uderzenie i pęknie.", "Więcej nie zniesie. Zostaw go tak, jest piękny.");
            case DONE -> List.of("Gotowe! Ostrożnie, jeszcze ciepłe.", "Dziadek byłby dumny. No, prawie.", "I to jest robota! Następny!", "Słyszysz, jak dzwoni? Tak brzmi dobry metal.");
            case BREWED -> List.of("Eliksir gotowy. Nie pij tego!", "Bulgocze jak trzeba. Trzymaj prosto.");
            case REPAIRED -> List.of("Jak nowy. Tym razem dbaj o niego.", "Załatane. Co Ty nim robiłeś, kopałeś bedrock?");
            case NETHERITE -> List.of("Netheryt! Lawa mu już niestraszna.", "Czarny jak noc i twardy jak mój chleb.");
            case WRONG -> List.of("To zwykła rzecz. Zanieś ją do zwykłego kowadła.", "Ja robię tylko przy przedmiotach specjalnych: /przedmioty.");
            case WAIT -> List.of("Chwila, jeszcze kuję!", "Nie popędzaj, bo wyjdzie krzywo.");
        };
    }
    static String line(Mood mood, RandomGenerator random) {
        var all = lines(mood);
        return all.get(random.nextInt(all.size()));
    }
}
