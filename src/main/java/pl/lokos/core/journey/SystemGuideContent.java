package pl.lokos.core.journey;

import java.util.List;

/** The same goal -> requirement -> action -> result vocabulary for every module. */
public final class SystemGuideContent {
    private SystemGuideContent(){}
    public record Brief(String purpose,String first,String requirement,String result){}
    public static final java.util.Map<String,Brief> ALL=java.util.Map.of(
        "workshop",new Brief("Twórz wyposażenie do gry i na sprzedaż.","W panelu działki otwórz Rozwój, potem Warsztat działki.","Najpierw łupy Smoka i odpowiedni moduł reaktora własnej działki. Potem materiały, opłata i energia.","Gotowy wyrób odbierz w /odbierz. Możesz go sprzedać lub używać."),
        "relics",new Brief("Rozwijaj jedno ostrze przez kolejne osobiste próby.","Zacznij od uśpionego reliktu; potem wykonuj jego próby.","Przebudzenie zużywa poprzedni etap, materiały, opłatę i energię.","Nowy etap zachowuje sens Twoich osiągnięć; produkt czeka w /odbierz."),
        "orders",new Brief("Gracz płaci innemu graczowi za wyrób warsztatu.","Kupujący wybiera wyrób. Wykonawca wybiera ofertę poniżej.","Oddać można tylko prawdziwy wyrób z warsztatu.","Kupujący: wyrób w /odbierz. Wykonawca: 95% ceny; 5% to prowizja."),
        "campaign",new Brief("Cały serwer pracuje na wspólny cel świata.","Rób aktywności bieżącego rozdziału, wskazanego jako TERAZ.","Udział nalicza się sam. Nie zapisujesz się i niczego nie wpłacasz.","30 wkładu daje 500 $ po rozdziale. Po sukcesie świata: premia energii."),
        "expedition",new Brief("Wyrusz do Otchłani, wykonaj trasę i wróć po nagrodę.","Najpierw przygotuj bazę i ekwipunek. Osobno potwierdź podróż, potem płatny start przy obozie.","100 $, wyposażenie do walki, 20 minut. Maks. trzy starty dziennie.","Powrót po 3 punktach i 5 punktach walki: 500 $ (400 $ ponad opłatę) oraz esencja."),
        "settlement",new Brief("Osada to wspólny rozwój ekipy działki. Daje dostawy i stały bonus.","Właściciel lub zarządca wybiera Spichlerz, Kuźnię albo Strażnicę w /dzialka → Technologie i rozwój → Osada.","1 000 $ na start. Potem punkty aktywności całej ekipy i wpłaty na rozbudowę.","Zapłatę ze skarbca za dostawy, większą na każdym z "+pl.lokos.core.journey.Settlement.MAX_LEVEL+" poziomów.")
    );
    public static List<String> lines(String key){Brief b=ALL.get(key);if(b==null)throw new IllegalArgumentException(key);return List.of("&#89E5B0"+b.purpose(),"&#E8EEF6Jak zacząć: &#BBC8D7"+b.first(),"&#E8EEF6Potrzebujesz: &#BBC8D7"+b.requirement(),"&#E8EEF6Dostaniesz: &#BBC8D7"+b.result());}
}
