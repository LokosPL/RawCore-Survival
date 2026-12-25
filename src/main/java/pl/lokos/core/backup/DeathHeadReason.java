package pl.lokos.core.backup;

/** Why a death has no head (or that it has one). Shown to staff in /glowkadiag; the player text says what to do. */
public enum DeathHeadReason {
    GLOWKA("główka stoi",false),
    BRAK_MIEJSCA("nie ma bezpiecznego miejsca w pobliżu",false),
    CHUNK("część terenu wokół nie była wczytana (chunk)",true),
    SQL("baza nie potwierdziła zapisu",true),
    LIMIT("osiągnięto limit "+DeathRemainsService.MAX_ACTIVE+" główek",true),
    START("stan główek jeszcze się wczytywał po starcie",true),
    SWIAT("w tym świecie główki nie stoją",false),
    ZAMKNIETA("główka stała w Otchłani, gdy ta się zamknęła",false);

    public final String label;
    /** The cause may pass in a few seconds, so another try makes sense. */
    public final boolean passing;
    DeathHeadReason(String label,boolean passing){this.label=label;this.passing=passing;}
}
