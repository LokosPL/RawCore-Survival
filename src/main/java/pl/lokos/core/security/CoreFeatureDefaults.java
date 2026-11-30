package pl.lokos.core.security;

/**
 * Trwałe wartości bezpieczeństwa ustawiane w kodzie źródłowym Core.
 * Nie są przechowywane w dodatkowym Security.json i nie wolno ich wyłączać
 * przez usunięcie pliku albo błąd SQL/Discord.
 *
 * Ważne: pobranie skórki nicku premium nie stanowi potwierdzenia logowania.
 */
public final class CoreFeatureDefaults {
    private CoreFeatureDefaults() {}

    /** Skórki Mojang: Core działa sam, bez SkinsRestorer. */
    public static boolean premiumSkinsEnabled() { return true; }

    /** Ochrona antybotowa pozostaje aktywna na każdej instalacji. */
}
