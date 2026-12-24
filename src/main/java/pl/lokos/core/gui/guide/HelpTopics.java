package pl.lokos.core.gui.guide;

import org.bukkit.Material;
import pl.lokos.core.economy.MarketFeePolicy;
import pl.lokos.core.ghast.GhastRules;
import pl.lokos.core.plots.PlotFuel;
import pl.lokos.core.plots.PlotRules;
import pl.lokos.core.plots.PlotWar;
import java.util.List;
import java.util.Locale;

/** One canonical set of player-facing explanations, shared by welcome and /pomoc. */
public final class HelpTopics {
    public record Article(Material icon, String title, List<String> lines) {
        public Article { lines = List.copyOf(lines); }
    }
    public record Section(String id, Material icon, String title, String description, List<Article> articles) {
        public Section { articles = List.copyOf(articles); }
    }
    private HelpTopics() { }
    private static Article a(Material icon, String title, String... lines) { return new Article(icon, title, List.of(lines)); }
    private static Section s(String id, Material icon, String title, String description, Article... articles) {
        return new Section(id, icon, title, description, List.of(articles));
    }

    private static final List<Section> ALL = List.of(
        s("spawn", Material.COMPASS, "Spawn i mieszkańcy", "Co robią NPC i od czego zacząć.",
            a(Material.GRASS_BLOCK, "Od czego zacząć?", "Spawn to bezpieczne miejsce. Wrócisz tu komendą /spawn.", "Kliknij prawym jednego z mieszkańców i weź pierwsze zlecenie. Zarobisz pieniądze i zdobędziesz materiały.", "Nie musisz robić wszystkiego naraz. Wybierz zlecenia, handel albo budowę bazy."),
            a(Material.OAK_LOG, "Drwal i Farmer", "Drwal zleca ścinanie drzew, a Farmer uprawę i zbiory.", "Przed przyjęciem sprawdź cel, czas i zapłatę.", "Po wykonaniu wróć do tego samego NPC. Postęp pokazuje /zlecenie."),
            a(Material.IRON_PICKAXE, "Górnik i Kowal", "Górnik zleca kopanie, a Kowal wytapianie i wyrób przedmiotów.", "Zapłatę dostajesz dopiero po wykonaniu celu i oddaniu zlecenia.", "Postęp i czas sprawdzisz w /zlecenie."),
            a(Material.NETHER_STAR, "Zlecenia mistrza", "Po 50 zleceniach u jednego NPC możesz brać u niego trudne zlecenia bez końca.", "Najwyżej "+pl.lokos.core.quests.QuestRules.MASTER_DAILY+" dziennie, razem u wszystkich NPC. Codziennie są inne cele, a zapłata jest 1,5 raza wyższa.", "Możesz przy tym pracować u kolejnego NPC. Zlecenie mistrza porzucisz za darmo."),
            a(Material.FISHING_ROD, "Kartograf i Wędkarz", "Kartograf zleca odkrywanie mapy, a Wędkarz łowienie ryb.", "Zlecenie mówi, gdzie i co się liczy, np. sektor na mapie albo gatunek ryby.", "Licznik, czas i miejsce sprawdzisz w /zlecenie."),
            a(Material.EMERALD, "Rynek i Wymiana", "Handlarz rynku otwiera oferty graczy. To samo pokaże /rynek.", "U NPC Wymiana zamienisz czas gry na voucher Premium. Czas w strefie AFK się nie liczy.", "Pieniądze z gry i portfel ItemShop to dwa osobne konta."),
            a(Material.CRAFTING_TABLE, "Inżynier i Mistrz Ghastów", "Inżynier pokazuje receptury specjalne, w tym rdzeń działki: /crafting.", "U Mistrza Ghastów wyklujesz i rozwiniesz latającego towarzysza.", "Więcej o nim przeczytasz w dziale Ghast i inkubator."),
            a(Material.NETHER_STAR, "Karnet, Codzienne i Wydarzenia", "NPC Karnetu pokazuje poziomy i nagrody. NPC Codzienne ma nagrodę na każdy dzień.", "NPC Wydarzeń pokazuje, co trwa teraz i co będzie później.", "Klucze i przedmioty odbierzesz przez /odbierz."),
            a(Material.CRYING_OBSIDIAN, "Strażnik Otchłani", "Opowie o Netherze, Smoku i wyprawach.", "Godziny otwarcia i wymagania sprawdzisz w /otchlan.", "Weź dobry sprzęt, jedzenie i ekipę."),
            a(Material.SUNFLOWER, "Szczęście, Coinflip i ItemShop", "NPC Szczęście prowadzi do wymiany i bitew skrzyń.", "Coinflip to rzut monetą z innym graczem albo z bankiem. Możesz stracić całą stawkę.", "ItemShop ma dodatki za prawdziwe pieniądze. Grać można bez zakupów."),
            a(Material.SLIME_BALL, "Strefa AFK", "Za każdą godzinę w strefie AFK dostajesz 1 klucz AFK. Najwyżej 3 klucze dziennie.", "Limit odnawia się o północy. W tej strefie nie zdobywasz pieniędzy ani czasu gry.", "/afk pokazuje postęp i muzykę. Klucze odbierzesz przez /odbierz."),
            a(Material.ALLAY_SPAWN_EGG, "Maskotki i wspólne głaskanie", "Głaszcz maskotki na spawnie. Wszyscy gracze zbierają na jeden wspólny licznik.", "Gdy się zapełni, zaczyna się zabawa: Piñata, Spawn Party albo Berek.", "Między głaskaniami jest krótka przerwa. Podczas zabawy licznik stoi."),
            a(Material.SUNFLOWER, "Co dają zabawy maskotek", "Piñata rozrzuca pieniądze, doświadczenie i czasem klucze. Klucze czekają w /odbierz.", "Spawn Party to skakanie, kucanie na dzwonek i bieg do kręgów. Dostajesz krótkie efekty i bonus do doładowania portfela.", "W Berku zbierasz komety i punkty. Zwycięzca dostaje klucz."),
            a(Material.CHEST_MINECART, "Zaginione Skarby Spawna", "/smieci otwiera wspólną skrzynię na spawnie. Trafiają do niej cenne przedmioty porzucone na ziemi.", "Kto pierwszy weźmie, ten ma. To nie jest prywatny schowek.", "Lewy klik bierze cały stos, prawy połowę, a Shift i klik przenosi do ekwipunku."),
            a(Material.FILLED_MAP, "Odkryte miejscówki", "Na świecie są ukryte miejsca. Gdy do nich dojdziesz, trafią na listę /warp.", "Ze spawnu wrócisz do nich jednym kliknięciem.", "Skrzynie z nagrodami to co innego: pokazuje je /skrzynie.")
        ),
        s("ekonomia", Material.EMERALD, "Jak zarabiać?", "Jak zarobić, sprzedać i kupić.",
            a(Material.WRITABLE_BOOK, "Pierwsze pieniądze", "Weź zlecenie u jednego z sześciu NPC, wykonaj je i wróć po zapłatę.", "Zbieraj surowce i sprzedawaj je innym na /rynek.", "W nocy wybrany NPC płaci 1,5 raza więcej i daje więcej punktów karnetu."),
            a(Material.GOLD_INGOT, "Pieniądze ($)", "To pieniądze, które zarabiasz w grze.", "Wydasz je w /sklep, na /rynek i na rozwój działki.", "Ile masz, pokaże /pieniadze."),
            a(Material.GOLD_NUGGET, "Portfel ItemShop (zł)", "To osobne konto w złotówkach na zakupy w ItemShopie.", "Kupisz za nie rangi, klucze i dodatki.", "Nie wymienisz go na pieniądze z gry ($) wprost i nie wypłacisz do banku. Możesz kupić voucher w /wymiana."),
            a(Material.CHEST, "Sprzedaż na rynku", "Weź przedmiot do ręki i wpisz /wystaw <ilość> <cena>.", "Oferta wisi 7 dni. W ostatniej godzinie jest tańsza o 5%.", "Dostajesz pieniądze, gdy ktoś kupi. Niesprzedany przedmiot wraca do skrzynki w /rynek."),
            a(Material.BRICKS, "Sklep serwera", "Wpisz /sklep i kliknij Kup. Znajdziesz tam bloki, drewno, jedzenie, rzeczy z mobów, redstone i wiele innych.", "Wybierz dział, rzecz i 1, 16 lub 64 sztuki. Sprawdź cenę i potwierdź. Zakupy odbierzesz od razu w tym samym oknie.", "Podczas okazji jeden dział jest tańszy o 20–30% przez 90 minut: /sklep promocje."),
            a(Material.SPAWNER, "Produkcja na działce", "Generator sam wydobywa surowce do magazynu. Potrzebuje tylko węgla w magazynie. Zrobisz go według /crafting.", "Spawnery kupisz w /sklep, w dziale Spawnery.", "AutoSprzedawca sam sprzedaje nadwyżki, a za Twoją zgodą wystawia je też na rynek. Wszystko ustawisz w /dzialka → Przemysł."),
            a(Material.BEACON, "Rzadkie rzeczy", "W /sklep, w dziale Rzadkie, kupisz drogie rzeczy: totem, magiczną latarnię, trójząb, netheryt, a nawet elytrę.", "To dobry cel na większe pieniądze."),
            a(Material.EMERALD, "Rotacja skupu", "Wpisz /sklep i kliknij Rotacja skupu. Serwer kupuje na raz 22 surowce, a lista zmienia się co 2–3 dni.", "Za sztukę dostaniesz ponad 7 razy więcej niż w AutoSprzedawcy. Każda oferta ma limit sztuk dla Ciebie i całego serwera.", "Podczas boosta cena jest wyższa o 30%, a Ty nie masz limitu sztuk. Trwa do godziny albo do wydania 5 000 $."),
            a(Material.HOPPER, "Zamówienia kupna", "Gracze piszą, czego potrzebują i ile płacą. Znajdziesz to w /rynek → Zamówienia kupna.", "Masz ten surowiec? Kliknij i od razu dostajesz pieniądze.", "Sam też możesz zamówić: /rynek kupie <przedmiot> <ilość> <cena>."),
            a(Material.PAPER, "Ile dostanę po sprzedaży?", "Rynek bierze " + MarketFeePolicy.FEE_BASIS_POINTS / 100 + "% ceny. Za przedmiot sprzedany za 100 $ dostajesz 97 $.", "Za wyrób z warsztatu zrobiony na zamówienie dostajesz 95% ceny.", "Kwotę zawsze zobaczysz przed potwierdzeniem."),
            a(Material.PIG_SPAWN_EGG, "Skarbonka", "Zbiera 1% z każdej sprzedaży na rynku. Dostaje też nadwyżkę banku, gdy ma on ponad 25 000 $.", "Codziennie o 20:00 jest losowanie. Trwa 3 minuty, a wygrywa ktoś, kto jest online.", "Każda sprzedana sztuka daje jeden los więcej. Szanse pokazuje /skarbonka."),
            a(Material.CLOCK, "Co daje czas gry?", "U NPC Wymiana zamienisz czas gry na voucher Premium.", "10 godzin to Premium na dzień, a 40 godzin na 5 dni.", "Czas nie rośnie w strefie AFK ani po 5 minutach bez ruchu."),
            a(Material.MAP, "Vouchery", "Voucher to przedmiot, który kliknięciem zamienisz na nagrodę: rangę, pieniądze albo kosmetyk.", "Na voucherze napisane jest, co dostaniesz i na jak długo.", "Możesz go użyć, podarować albo sprzedać na rynku.")
        ),
        s("podroz", Material.ENDER_PEARL, "Podróże i mapa", "Teleporty, domy i mapa.",
            a(Material.COMPASS, "Odkrywanie i /warp", "Najpierw dojdź do miejscówki pieszo. Potem pojawi się w /warp.", "Podróż zaczynasz na spawnie.", "Ukrytych miejsc szukaj sam. Pomoc ich nie zdradza."),
            a(Material.HEAVY_WEIGHTED_PRESSURE_PLATE, "Losowy teleport", "Stań na płycie na spawnie, a przeniesie Cię w losowe miejsce w dziczy.", "Płyta grupowa rusza sama, gdy stoją na niej co najmniej 2 osoby.", "Po lądowaniu znajdź teren z dala od cudzych działek."),
            a(Material.RED_BED, "Zapisz dom", "Stań w wybranym miejscu i wpisz /ustawdom <nazwa>.", "Wrócisz przez /dom. Gracz ma 1 dom, Premium 2, a Premium Plus i Pro 3.", "Domu nie ustawisz na spawnie ani tuż przy granicy mapy."),
            a(Material.ENDER_EYE, "Podróż do znajomego", "Wpisz /tpa <nick>. Druga osoba musi się zgodzić.", "Podczas walki teleport nie działa.", "Umówcie się w bezpiecznym miejscu."),
            a(Material.FILLED_MAP, "Mapa i granica", "/mapa pokazuje, gdzie jesteś, i sektory dookoła. Jeden sektor to 256 × 256 bloków.", "Kliknij sektor, a strzałka na ekranie poprowadzi Cię do celu.", "Mapa nie teleportuje. Sektor odkryjesz, gdy zbadasz jego część."),
            a(Material.COOKED_BEEF, "Przygotuj wyprawę", "Weź jedzenie, broń, bloki i wolne miejsce w ekwipunku. Zapisz dom w bazie.", "Poza spawnem inni gracze mogą Cię zaatakować.", "Przed drogą sprawdź, na ile wystarczy ochrona działki.")
        ),
        s("dzialki", Material.LODESTONE, "Działka i rozwój bazy", "Ochrona, magazyn, ulepszenia i przemysł.",
            a(Material.LODESTONE, "Jak założyć działkę", "1. Zrób rdzeń działki według /crafting.", "2. Znajdź wolne miejsce, co najmniej " + PlotRules.MIN_SPAWN_GAP + " bloków od spawnu i granicy mapy.", "3. Postaw rdzeń. Dostajesz teren 20 × 20 i 24 godziny ochrony.", "Działką zarządzasz przez /dzialka."),
            a(Material.SHIELD, "Co daje działka", "Nikt obcy nie zniszczy i nie postawi na niej bloków.", "Masz wspólny magazyn, ulepszenia, przemysł i ekipę.", "Magazyn można okraść tylko w godzinach napadów. Zasady pokazuje /napad."),
            a(Material.CHEST, "Jak utrzymać ochronę?", "Ochrona zużywa surowce z magazynu działki. Listę zobaczysz w /dzialka. Drewnem jest każda kłoda, też okorowana. Deski się nie liczą.", "Panel pokazuje zużycie na " + PlotFuel.PERIODS * PlotFuel.STEP / 3_600_000L + " godzin i na ile wystarczy zapasów.", "Większa działka zużywa więcej. Gdy surowce się skończą, ochrona zgaśnie."),
            a(Material.REDSTONE, "Serca działki", "Serca to czas ratunkowy, gdy ochrona już wygasła.", "Każde serce daje 24 godziny, zanim działka zniknie. Możesz mieć od 1 do 5.", "Nie zastępują surowców na ochronę. Ulepszysz je w /dzialka → Ulepszenia."),
            a(Material.EXPERIENCE_BOTTLE, "Teren i magazyn", "Większy teren powiększa działkę aż do " + PlotRules.MAX_SIZE + " × " + PlotRules.MAX_SIZE + " bloków, dodaje miejsca w magazynie i miejsca dla ekipy.", "Magazyn możesz też powiększyć osobno: /dzialka → Ulepszenia → Magazyn działki. Każdy poziom to 9 nowych miejsc.", "Doświadczenie w magazynie liczy się w punktach: wyjmiesz dokładnie tyle, ile włożysz. Jedna butelka to 100 pkt.", "Większy teren zużywa więcej surowców na ochronę. Ulepszenie samego magazynu nie podnosi tego kosztu."),
            a(Material.COMPARATOR, "Radar, teleport i Zaplecze wypraw", "Radar ostrzega ekipę, gdy na działkę wejdzie obcy gracz. Na sojuszników nie reaguje.", "/dzialka tp przenosi Cię na działkę po 5 sekundach. Od 1. poziomu Zaplecza każdy członek może ustawić na działce swoje łóżko.", "Każdy poziom Zaplecza daje całej ekipie 5% więcej czasu na wykonanie zlecenia i 2% więcej punktów karnetu. Najwyższy poziom to 5.", "Bonusy działają, gdy działka jest chroniona. Są nieaktywne podczas wojny działek."),
            a(Material.PLAYER_HEAD, "Trofeum: zleceniodawca na działce", "Po 50 zleceniach u jednego NPC dostajesz trofeum. Czeka w /odbierz.", "Postaw je na działce, a cała ekipa weźmie i odda tam zlecenia tego NPC.", "Możesz mieć jedno trofeum każdego NPC. Zdjęte wraca do właściciela."),
            a(Material.GOLDEN_HOE, "Duszek Farmer i generator ochrony", "Duszek szuka dojrzałych plonów, zbiera je, sadzi nowe i zanosi zbiory do magazynu. Napis nad nim mówi, co teraz robi.", "Potrzebuje nasion w magazynie i wolnego miejsca. Wyższy poziom obsługuje więcej pól naraz.", "Duszek zbiera tylko z jednej farmy. W panelu Duszka otwórz „Wybór farm” i kliknij tę, którą wolisz. Ścieżka między polami dzieli je na osobne farmy, a woda nie.", "Generator ochrony daje ekipie na działce szybsze kopanie, bieganie i odzyskiwanie zdrowia."),
            a(Material.PLAYER_HEAD, "Ekipa i role", "Zaproś graczy przez /dzialka → Ekipa i role.", "Daj każdemu rolę: Gość, Pomocnik, Mechanik, Zaufany albo Zarządca. Każde z 10 praw możesz też włączyć osobno.", "Mechanik ustawia urządzenia, Zaufany może wszystko oprócz zmiany praw, a Zarządca ma te same prawa co właściciel."),
            a(Material.FURNACE, "Technologie, reaktor i warsztat", "Wejdź w /dzialka → Technologie i rozwój. Zobaczysz 7 kroków i to, co zrobić teraz.", "Reaktor zrobisz z 8 łusek Smoka i Esencji Otchłani. Daje energię do warsztatu.", "W warsztacie powstają kompasy, toniki i narzędzia. Gotowy wyrób odbierzesz przez /odbierz."),
            a(Material.BLAST_FURNACE, "Przemysł działki", "/dzialka → Przemysł pokazuje wszystkie urządzenia, ich stan i zarobki z 24 godzin oraz 7 dni.", "Generatory wydobywają surowce do magazynu i same biorą z niego węgiel: 4 sztuki na 30 minut, a na 5. poziomie 12. Same wykopią tylko część potrzebnego węgla, resztę dołóż Ty. Każdy poziom kopie dużo więcej rud, a od 4. trafiają się szmaragdy. Od 3. poziomu możesz włożyć jeden moduł: Górnika, Rudnika, Oszczędny albo Geologa.", "Port magazynu podaje wybrane materiały do AutoSprzedawcy, a on je sprzedaje. Ustaw minimalny zapas, aby zawsze coś zostało na działce.", "Coś stoi? /dzialka → Przemysł → Schemat pokaże, gdzie jest korek i co z nim zrobić. Gdy magazyn jest pełny, urobek czeka 10 minut na tacy generatora, a potem generator się zapycha."),
            a(Material.BARREL, "Port magazynu i AutoSprzedawca", "1. Postaw na działce AutoSprzedawcę, port magazynu i Skarbiec działki. Mogą stać w dowolnych miejscach.", "2. Kliknij port prawym i wybierz, co ma wysyłać. Przy każdym materiale widać, ile jest wart.", "3. W AutoSprzedawcy dodaj ten sam materiał, ustaw cenę i włącz sprzedaż. Kafelek „Co teraz zrobić?” zawsze pokaże, czego brakuje.", "Gracze płacą za swoje zamówienia kupna. Skup serwera kupuje od razu wszystko za 20% ceny bazowej. Gdy jednego dnia sprzedasz dużo tego samego, cena spada, więc sprzedawaj różne materiały. O północy wraca pełna cena. Pieniądze trafiają do skarbca działki."),
            a(Material.GOLD_BLOCK, "Skarbiec działki", "To blok, który musisz postawić na działce, aby zarabiać. Zrobisz go w /crafting z 4 sztabek złota, 4 żelaza i skrzyni.", "Trafiają do niego pieniądze z AutoSprzedawcy i klucze za rangi działki. Otworzysz go kliknięciem albo przez /dzialka skarbiec. Gdy go zdejmiesz, nic nie przepadnie, ale działka przestanie zarabiać.", "Każdy może wpłacić. Członkowie wypłacają do dziennego limitu, na start 1.000 $. Właściciel zmienia limit wszystkim albo jednej osobie.", "Właściciel i zarządca wypłacają bez limitu. Mogą też podzielić pieniądze po równo i rozdać klucze ekipie."),
            a(Material.SPAWNER, "Spawnery i ich poziomy", "Kupisz je w /sklep, dziale Spawnery. Na działce mogą stać 4, a jeden gracz może mieć 6.", "/dzialka → Ulepszenia → Spawnery pokazuje każdy spawner. Poziom od 1 do 5 skraca przerwę i dodaje moby.", "Poziom zostaje, gdy zdejmiesz spawner i postawisz go gdzie indziej."),
            a(Material.BELL, "Osada i dostawy", "Osada to wspólny rozwój ekipy. Wybierasz Spichlerz, Kuźnię albo Strażnicę i zbieracie punkty aktywności.", "Aby awansować, osada potrzebuje punktów i wpłat na rozbudowę. Awans jest automatyczny. Poziomów jest 10, a od czwartego do skarbca działki wpada klucz na każdą osobę.", "Skarbiec to osobne pieniądze: z niego kurier dostaje zapłatę za dostawę.", "Dostawa: zanieś zapasy na spawn świata i wróć na działkę w 20 minut. Bez teleportu i bez śmierci."),
            a(Material.TRIPWIRE_HOOK, "Napad na magazyn", "Zrób wytrych według /crafting i kliknij nim na cudzej działce w godzinach napadów.", "Zatrzaskuj zapadki w zielonym polu. Wygrana to część surowców z magazynu, przegrana to strata kaucji.", "Swój magazyn obronisz ulepszeniem Strażnik zamka. Zasady i ranking: /napad.")
        ),
        s("sojusze", Material.IRON_SWORD, "Ekipa, sojusze i wojny", "Gra ze znajomymi i walka między działkami.",
            a(Material.PLAYER_HEAD, "Zbierz dobrą ekipę", "Podzielcie się pracą: surowce, handel, sprzęt, budowa i walka.", "Na wspólną wyprawę zbierzecie się przez /tpa.", "Na Smoka idźcie razem i z zapasami."),
            a(Material.WHITE_BANNER, "Sojusze działek", "Zaproś inną działkę w /dzialka → Sojusze. Druga strona musi się zgodzić.", "Możesz mieć 5 sojuszy. Radar nie alarmuje o sojusznikach, a czat to !! wiadomość.", "Sojusznik nie ma dostępu do magazynu. Budować może tylko, gdy na to pozwolisz."),
            a(Material.DIAMOND_SWORD, "Wojna działek", "To walka 3 na 3, na którą zgadzają się obie działki.", "Na przyjęcie wyzwania jest 5 minut. Walka trwa " + PlotWar.DURATION / 60_000L + " minut, a wygrywa strona z większą liczbą zabójstw.", "Bloki i magazyn są cały czas chronione. Podczas wojny nie działają bonusy Zaplecza wypraw."),
            a(Material.SHIELD, "Zanim przyjmiesz wojnę", "Potrzebujesz 3 osób z ekipy online.", "Przygotujcie sprzęt, jedzenie i miejsce zbiórki.", "Wojna to nie napad. Nikt nie okradnie przez nią magazynu."),
            a(Material.RED_BANNER, "Wojna o Strefę", "Strefa jest obok spawnu. Walcząc w niej, zdobywasz punkty dla swojej działki.", "Godziny bonusów, ranking i nagrody pokazuje /strefa.", "To co innego niż wojna 3 na 3.")
        ),
        s("otchlan", Material.CRYING_OBSIDIAN, "Otchłań, Nether i Smok", "Droga krok po kroku od portalu do Smoka.",
            a(Material.OBSIDIAN, "1. Wejście do Netheru", "Zbuduj zwykły portal z obsydianu. Gdy Nether jest otwarty, przeniesie Cię na bezpieczną wyspę Piekło.", "Nether działa w wybranych godzinach. Sprawdzisz je w /otchlan.", "Zejdź z wyspy, aby szukać ruin i ołtarza. Wrócisz przez /spawn."),
            a(Material.COMPASS, "2. Znajdź ołtarz", "Kompas Szczeliny pokazuje drogę do ołtarza.", "Zrobisz go z 4 płaczących obsydianów, 4 płomiennych różdżek i magnetytu.", "Do ołtarza trzeba dojść. Nie ma tam teleportu."),
            a(Material.GILDED_BLACKSTONE, "3. Cztery regiony Netheru", "Region Strażników: Przeklęte Pigliny i ruiny. Region Magmy: Magmowe Kolosy i lawa.", "Dolina Dusz: grobowce i strażnicy strzelający z daleka. Ruiny Płomieni: skarby i Płomienni Strażnicy.", "Weź łuk, jedzenie i mikstury odporności na ogień."),
            a(Material.BLAZE_ROD, "4. Zbierz składniki", "Pokonuj silnych przeciwników. Wypadają z nich Runy, Płomienne Serca i Esencje.", "Swoje łupy odbierzesz przez /otchlan nagrody.", "Do receptur działają tylko te przedmioty, a nie zwykłe o tej samej nazwie."),
            a(Material.ECHO_SHARD, "5. Zrób Amulet", "Potrzebujesz 2 Run, 2 Płomiennych Serc i Oka Endera.", "W stole: Runa nad Okiem i pod nim, Serca po bokach.", "Dokładny układ pokazuje /crafting."),
            a(Material.LODESTONE, "6. Uruchom i obroń rytuał", "Właściciel lub zarządca działki klika magnetyt ołtarza z Amuletem w ręce.", "Kosztuje to Amulet i pieniądze. Kwotę pokazuje /otchlan rytual.", "Pokonajcie 4 fale przed końcem czasu. Każda skraca rytuał o 2 minuty. Porażka oznacza, że brama się nie otworzy."),
            a(Material.END_STONE, "7. Brama do Endu", "Po wygranym rytuale brama otworzy się w Netherze przy ołtarzu.", "Zwykły portal do Endu tam nie prowadzi.", "Wejść może każdy, także bez działki."),
            a(Material.FIRE_CHARGE, "8. Rozbij cztery pieczęcie", "Zrób Ładunek Otchłani: 4 Runy wokół Kuli Ognia.", "W Endzie kliknij nim kryształ z odległości do 14 bloków. Jeden Ładunek rozbija jedną pieczęć.", "Po rozbiciu wszystkich 4 można ranić Smoka."),
            a(Material.DRAGON_BREATH, "9. Fazy Smoka i nagrody", "Smok ma 4 fazy i w każdej atakuje inaczej. Uciekaj z oznaczonych miejsc.", "Liczą się Twoje obrażenia i pomoc drużynie.", "Dostajesz łuski i materiały żywiołu. Odbierz je przez /otchlan nagrody."),
            a(Material.RESPAWN_ANCHOR, "10. Reaktor na działce", "Z 8 łusek Smoka i Esencji zrobisz Serce Reaktora. Zainstaluj je w /dzialka → Technologie i rozwój.", "Jedna Esencja daje 200 energii. Energię zużywa warsztat.", "Reaktor ma 5 poziomów. Wyższy odblokowuje lepsze wyroby."),
            a(Material.DRAGON_EGG, "11. Trofea, wyprawy i kampania", "Zwycięstwa nad Smokiem zapisują się w /topki.", "Wyprawa Otchłani kosztuje 100 $ i trwa do 20 minut. Za udaną dostajesz 500 $ i Esencję.", "W kampanii świata cały serwer pracuje na wspólny cel.")
        ),
        s("nagrody", Material.CHEST, "Wydarzenia i nagrody", "Eventy, skrzynie, karnet i kosmetyki.",
            a(Material.CLOCK, "Plan wydarzeń", "/wydarzenia pokazuje, co jest dziś i w kolejnych dniach.", "Pasek u góry ekranu przypomina o zbliżającym się wydarzeniu.", "Każde ma swój cel. Nagrodę dostajesz za wykonanie zadań, nie za samo wejście."),
            a(Material.SUNFLOWER, "Nagrody codzienne", "/codzienne to kalendarz na 31 dni. Każdego dnia czeka inna nagroda.", "Masz 24 godziny na odbiór, potem nagroda przepada.", "Opuszczony dzień nie kasuje następnych."),
            a(Material.NETHER_STAR, "Karnet edycji", "Za grę zdobywasz punkty i kolejne poziomy. Każdy poziom daje nagrodę.", "Nagrody odbierasz w /karnet. Darmową ścieżkę ma każdy.", "Punkty lecą cały dzień. Pierwsze 150 pkt. dziennie liczy się w całości, potem coraz wolniej, ale nigdy nie stają.", "Karnet Premium dodaje drugą nagrodę na każdym poziomie.", "Po poziomie 50 grasz dalej: co "+pl.lokos.core.pass.BattlePassRules.points(pl.lokos.core.pass.BattlePassRules.MASTERY_STEP)+" pkt. dostajesz poziom mistrzowski i klucz w /odbierz."),
            a(Material.TRIPWIRE_HOOK, "Skrzynie i klucze", "Klucz otwiera skrzynię tego samego rodzaju na spawnie.", "Nagrody i szanse zobaczysz w /skrzynie, a swoje klucze w /klucze.", "Klucze zdobędziesz za poziomy karnetu, wydarzenia, strefę AFK i nagrody codzienne."),
            a(Material.CHEST_MINECART, "Gdzie są moje nagrody?", "Wpisz /odbierz. Czekają tam przedmioty, klucze i zakupy.", "Zrób miejsce w ekwipunku i kliknij nagrodę.", "Zakupy z rynku są osobno: /rynek → Skrzynka odbiorcza."),
            a(Material.LEATHER_HELMET, "Kosmetyki", "Czapki, skrzydła i efekty zmieniają tylko wygląd. Założysz je w /profil.", "Zdobędziesz je w skrzyni kosmetycznej, wydarzeniach i karnecie. Niektóre działają przez określony czas.", "Nie widzisz modeli? Wpisz /paczka."),
            a(Material.DRAGON_HEAD, "Nagrody za edycję", "Edycja to jeden sezon gry, około pół roku. Na końcu najlepsi z rankingów dostają nagrody.", "Miejsce sprawdzisz w /topki.", "Każda nagroda ma swój warunek, np. miejsca 1–3 w wybranym rankingu."),
            a(Material.BOOK, "Projekty i kampania świata", "W kampanii cały serwer zbiera punkty na wspólny cel. Za 30 punktów wkładu dostaniesz 500 $.", "Projekty osady odblokowują pamiątki z wydarzeń.", "Punkty liczą się same podczas gry. Stanie AFK ich nie daje.")
        ),
        s("ghast", Material.GHAST_TEAR, "Ghast i inkubator", "Jak wykluć, karmić i rozwijać Ghasta.",
            a(Material.GHAST_SPAWN_EGG, "Czym jest Ghast", "To latający towarzysz, na którym możesz latać.", "Wykluwasz go u Mistrza Ghastów na spawnie, potem karmisz i rozwijasz.", "Im więcej lata, tym jest szybszy."),
            a(Material.EGG, "Jak wykluć Ghasta?", "1. Zdobądź Wyschniętego Ghasta ze Skrzyni Ghasta.", "2. Podejdź do Mistrza Ghastów i kliknij wolny inkubator. Pierwszy jest darmowy.", "3. Poczekaj " + GhastRules.HATCH / 3_600_000L + " godziny. Czas płynie też, gdy Cię nie ma."),
            a(Material.PISTON, "Przyspieszenie i odbiór", "Zestaw Napędowy skraca czekanie o " + GhastRules.BOOST / 60_000L + " minut. Użyjesz najwyżej " + GhastRules.MAX_BOOSTS + " na jedno wyklucie.", "Gotowego Ghasta odbierz u Mistrza. Sakiewka trafi do /odbierz.", "Potem inkubator czyści się przez " + GhastRules.CLEAN / 3_600_000L + " godzin."),
            a(Material.CHEST, "Więcej inkubatorów", "Jeden inkubator masz za darmo. Możesz dokupić najwyżej " + (GhastRules.MAX_SLOTS - 1) + ".", "Kupisz je w ItemShopie za złotówki z portfela.", "Klucze do Skrzyni Ghasta są też w nagrodach karnetu."),
            a(Material.SADDLE, "Lot, poziom i uprzęże", "Poziom rośnie od przelecianych kilometrów: 1, 3, 6, 10, 15, 25, 40, 60 i 100 km.", "Każdy poziom to 3% więcej prędkości, najwyżej 27%.", "Na poziomach 3, 5, 7 i 10 odblokujesz nowe uprzęże."),
            a(Material.WHEAT, "Karmienie Ghasta", "Karma odnawia sytość, a Esencja Płynnej Lawy nawodnienie. Dostaniesz je ze Skrzyni Ghasta.", "Jedna porcja to 40%. Od 5. poziomu 50%, a od 8. poziomu 60%.", "Głodny lub spragniony Ghast lata wolniej, ale nie umiera z głodu."),
            a(Material.COMPASS, "Gdzie można latać", "Możesz latać po świecie poza spawnem i cudzymi działkami.", "Nad swoją działką Ghast sam pilnuje granic.", "Róg Przyzwania woła Twojego Ghasta z daleka."),
            a(Material.CLOCK, "Wyścigi i nagrody", "Na torze lecisz Ghastem przez bramy na czas.", "Tory i najlepsze czasy pokazuje /wyscig.", "Terminy wyścigów z nagrodami są w /wydarzenia.")
        ),
        s("topki", Material.GOLD_BLOCK, "Rankingi", "Co liczy każdy ranking w /topki.",
            a(Material.LODESTONE, "Punkty działki", "Dają je ulepszenia, generatory, AutoSprzedawca, osada, trofea mistrzów, wojny i dary. Wyższe poziomy są warte dużo więcej.", "Surowce w magazynie i pieniądze nie dają punktów.", "W /dzialka punkty zobaczysz, co ile daje, i oddasz surowce za punkty: najwyżej " + pl.lokos.core.plots.PlotPoints.DAILY + " dziennie.", "Za każdą rangę, od Drewnianej do Legendarnej, cała ekipa dostaje klucze."),
            a(Material.IRON_SWORD, "Punkty walki", "Za pokonanie gracza dostajesz " + pl.lokos.core.rankings.CombatPoints.KILL + " pkt, a za asystę " + pl.lokos.core.rankings.CombatPoints.ASSIST + " pkt.", "Za tego samego gracza punkty dostaniesz znowu po 20 minutach. Gracze z tym samym adresem internetowym nie dają punktów.", "Wojny działek i Strefa mają osobne punkty."),
            a(Material.DIAMOND_SWORD, "Zabójstwa graczy", "Ilu graczy pokonałeś.", "Śmierć od potwora nikomu się tu nie liczy.", "Potwory mają osobny ranking."),
            a(Material.ROTTEN_FLESH, "Pokonane moby", "Ile potworów i zwierząt pokonałeś.", "Liczą się wszystkie zaliczone przez serwer."),
            a(Material.LODESTONE, "Działki", "Punkty całej działki.", "Dają je zasoby w magazynie, ulepszenia, generatory i trofea NPC.", "W szczegółach zobaczysz teren, serca i ekipę."),
            a(Material.DRAGON_BREATH, "Smok Otchłani", "Zwycięstwa działek nad Smokiem.", "Trudniejszy Smok daje więcej prestiżu.", "Wynik zostaje, nawet gdy działki już nie ma."),
            a(Material.NETHER_STAR, "Eventy 100%", "Ile wydarzeń ukończyłeś w całości.", "Trzeba wykonać wszystkie trzy wyzwania wydarzenia."),
            a(Material.CLOCK, "Czas gry", "Ile czasu grasz na serwerze.", "Czas w strefie AFK się nie liczy.", "Wymiana czasu na voucher nie obniża miejsca w rankingu."),
            a(Material.CHEST, "Otwarte skrzynie", "Ile skrzyń otworzyłeś.", "Swoje klucze sprawdzisz w /klucze."),
            a(Material.LEATHER_BOOTS, "Przebyty dystans", "Ile bloków przeszedłeś, przepłynąłeś i przejechałeś.", "Lot Ghastem ma osobny ranking. Teleport się nie liczy."),
            a(Material.DIAMOND_PICKAXE, "Wykopane rudy", "Ile naturalnych rud wykopałeś.", "Szczegóły pokazują każdą rudę osobno."),
            a(Material.TRIPWIRE_HOOK, "Wygrane pojedynki skrzyń", "Ile pojedynków skrzyń wygrałeś.", "To gra o klucze i przedmioty, a nie walka z graczami."),
            a(Material.GOLD_NUGGET, "Wydatki na serwerze", "Ile złotówek z portfela wydałeś w ItemShopie.", "To suma zakupów, a nie obecny stan portfela."),
            a(Material.EMERALD, "Pieniądze ($) w rankingu", "Ile pieniędzy z gry masz teraz.", "Portfel ItemShop się tu nie liczy."),
            a(Material.FILLED_MAP, "Odkryte sektory", "Ile sektorów mapy odkryłeś.", "Sektor zaliczysz, gdy zbadasz 30% jego terenu. Swoje sektory widzisz w /mapa."),
            a(Material.GHAST_TEAR, "Przelot Ghastami", "Ile kilometrów przeleciałeś Ghastami.", "Liczą się loty na wszystkich Twoich Ghastach."),
            a(Material.BOOK, "Kiedy odświeża się ranking?", "Co kilka minut. Panel pokazuje godzinę ostatniej zmiany.", "Nagrody za miejsca są na koniec edycji.")
        ),
        s("konto", Material.SHIELD, "Konto, ustawienia i pomoc", "Logowanie, Premium i pomoc administracji.",
            a(Material.SHIELD, "Bezpieczne konto", "Logujesz się w Lobby: /login <hasło>. Za pierwszym razem: /register <hasło> <hasło>.", "Konto premium Minecraft wchodzi bez hasła. Hasło zmienisz przez /changepassword.", "Nikomu nie podawaj hasła. Administracja nigdy o nie nie prosi.", "Połącz Discorda przez /nagroda. Dostaniesz nagrody i odzyskasz zapomniane hasło."),
            a(Material.GOLD_INGOT, "Premium i dodatki", "Premium daje więcej domów, ofert na rynku, darmowe klucze i kolor nicku.", "Rangi i ich korzyści porównasz w /premium.", "Zwykła gra nie wymaga zakupów."),
            a(Material.PAINTING, "Paczka zasobów", "Dodaje modele czapek, przedmiotów i dźwięki serwera.", "Nie widzisz ich? Wpisz /paczka i zaakceptuj pobieranie."),
            a(Material.BELL, "Powiadomienia i ekran", "W /powiadomienia wybierasz, które ogłoszenia widzisz na czacie.", "Ważne wiadomości o koncie zostają zawsze włączone."),
            a(Material.WRITABLE_BOOK, "Zgłoszenie problemu", "Wpisz /helpop <wiadomość>: co się stało, gdzie i kiedy.", "Jeśli coś zginęło, napisz, co to było i przy jakiej czynności.", "Nie wysyłaj haseł ani kodów logowania."),
            a(Material.BOOK, "Wszystkie komendy", "Przycisk Katalog komend pokazuje każdą komendę z przykładem.", "Zobaczysz tylko te, których możesz używać.")
        )
    );

    public static List<Section> sections() { return ALL; }
    public static Section get(String id) {
        if (id == null) return null;
        String key = id.toLowerCase(Locale.ROOT);
        return ALL.stream().filter(section -> section.id().equals(key)).findFirst().orElse(null);
    }
}
