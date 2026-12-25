package pl.lokos.core.onboarding;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import pl.lokos.core.onboarding.GuideScene.Kind;

/**
 * Every onboarding text of RawCraft. Only mechanics that exist in the plugin are described, and the wording follows
 * the in-game book ({@code tutorial.BookContent}) and the plot messages; {@code GuideScenesTest} checks that each
 * {@code `/command`} used here is registered in {@code CommandCatalog}.
 */
public final class GuideScenes {
    public static final String WELCOME_ID = "welcome";

    private static final Map<String, GuideScene> ALL = new LinkedHashMap<>();

    static {
        add(new GuideScene(WELCOME_ID, Kind.WELCOME, GuideVoice.FARMER, List.of(
                "Witaj, **{gracz}**! Jestem Farmer, jeden z mistrzów na spawnie.\n"
                        + "Pokażę Ci w kilku krótkich krokach, jak zacząć na **RawCraft**. To zajmie około minuty.\n"
                        + "Przerwiesz w każdej chwili, a wrócisz tu komendą `/pomoc samouczek`.",
                "**RawCraft** to survival. Rozwijasz się przez zlecenia, wyprawy, wydarzenia i handel z innymi graczami.\n"
                        + "Zbudujesz własną chronioną bazę, a z czasem sięgniesz po **Otchłań**: Smoka i Nether.",
                "Jesteś na **spawnie**. Czeka tu sześciu mistrzów zleceń: Drwal, Farmer, Górnik, Kowal, Kartograf i Wędkarz.\n"
                        + "Są tu też NPC z pozostałymi usługami.\n"
                        + "Spawn jest chroniony, więc bazę postawisz dalej od niego.",
                "**Pierwszy cel: zlecenie.** Podejdź do któregoś z mistrzów i przyjmij zlecenie.\n"
                        + "Cele, postęp i pozostały czas zobaczysz w panelu po boku ekranu, a szczegóły pod `/zlecenie`.\n"
                        + "Po wykonaniu wróć do mistrza po wypłatę.",
                "**Własna baza.** Gdy zbierzesz zasoby, wykonaj rdzeń działki. Jego recepturę znajdziesz w `/crafting`.\n"
                        + "Rdzeń postawisz tam, gdzie chcesz mieć bazę, co najmniej 150 bloków od spawnu i granicy świata.\n"
                        + "Działka chroni budowle i pozwala zarządzać dostępem znajomych.",
                "Zanim ruszysz w świat, zapisz **dom**: `/ustawdom <nazwa>` w bezpiecznym miejscu, a wrócisz tam komendą `/dom`.\n"
                        + "Resztę poznasz w trakcie. Gdy pierwszy raz użyjesz mapy, rynku czy karnetu, pojawi się krótka podpowiedź.\n"
                        + "Pomoc zawsze czeka pod `/pomoc`, a pełna księga pod `/pomoc przewodnik`."),
                "Zaczynam!", true));

        add(single("craft", GuideVoice.INZYNIER,
                "To **Crafting**: warsztat specjalnych przedmiotów serwera. Zrobisz tu rzeczy, których nie złożysz na zwykłym stole.\n"
                        + "Przejrzyj receptury. Znajdziesz wśród nich **rdzeń działki**, z którego powstaje Twoja chroniona baza."));

        add(new GuideScene("plot_placed", Kind.CONTEXT, GuideVoice.INZYNIER, List.of(
                "Rdzeń stoi, a Twoja działka jest **aktywna przez pierwsze 24 godziny**.\n"
                        + "Kliknij rdzeń, aby otworzyć panel: członkowie, magazyn i rozwój.",
                "Potem ochronę utrzymują zapasy w **magazynie działki**. Gdy się skończą, działka traci ochronę, więc zaglądaj do panelu.\n"
                        + "Zapisz też dom przy bazie: `/ustawdom <nazwa>`."),
                "Rozumiem", false));

        add(single("map", GuideVoice.KARTOGRAF,
                "**Warp** to odkryte, publiczne miejsce, a `/mapa` pokazuje sektory i granicę świata.\n"
                        + "Kolejne warpy odblokujesz, eksplorując. Do znajomego dotrzesz komendą `/tpa`."));

        add(single("market", GuideVoice.HANDLARZ,
                "**Rynek** to handel między graczami. Oferty przeglądasz w `/market`, a przedmiot z ręki wystawisz komendą `/wystaw`.\n"
                        + "Zanim kupisz, porównaj ceny kilku ofert. Saldo pieniędzy w grze sprawdzisz pod `/pieniadze`."));

        add(single("pass", GuideVoice.PRZEPUSTKA,
                "**Karnet** ma 50 poziomów nagród. Rośnie, gdy grasz i wykonujesz zlecenia, a każdy poziom daje kolejną nagrodę.\n"
                        + "Zdobyte nagrody i klucze odbierzesz komendą `/odbierz`."));

        add(single("events", GuideVoice.WYDARZENIA,
                "Na serwerze regularnie odbywają się **wydarzenia** z nagrodami. Plan i aktywne wydarzenia zobaczysz w panelu.\n"
                        + "Nagrody i klucze odbierzesz komendą `/odbierz`."));

        add(single("abyss", GuideVoice.OTCHLAN,
                "**Otchłań** to wyzwania dla odważnych: Smok, Nether i technologie działkowe. Odblokowujesz je stopniowo.\n"
                        + "Przed wyprawą zadbaj o jedzenie, zapasowy sprzęt i dom blisko miejsca walki."));

        add(single("daily", GuideVoice.FARMER,
                "**Codzienne nagrody** czekają w Twoim osobistym kalendarzu `/codzienne`.\n"
                        + "Zaglądaj regularnie, a pozostałe nagrody i klucze znajdziesz pod `/odbierz`."));

        pl.lokos.core.items.forge.SmithTalk.scenes().forEach(GuideScenes::add);
    }

    private GuideScenes() { }

    private static GuideScene single(String id, GuideVoice voice, String page) {
        return new GuideScene(id, Kind.CONTEXT, voice, List.of(page), "Rozumiem", false);
    }

    private static void add(GuideScene scene) {
        ALL.put(scene.id(), scene);
    }

    public static GuideScene get(String id) {
        return ALL.get(id);
    }

    public static GuideScene welcome() {
        return ALL.get(WELCOME_ID);
    }

    public static Map<String, GuideScene> all() {
        return java.util.Collections.unmodifiableMap(ALL);
    }
}
