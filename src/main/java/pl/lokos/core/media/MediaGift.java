package pl.lokos.core.media;

import pl.lokos.core.crates.CrateType;

/** What the Media giveaway pack holds, once per edition; only for other players. */
public enum MediaGift {
    PREMIUM_1D("premium_1d", "Voucher Premium • 1 dzień", 20, null),
    PLUS_7D("plus_7d", "Premium Plus • 7 dni", 1, null),
    KEY_ZWYKLA("key_zwykla", "Klucz Zwykły", 20, CrateType.ZWYKLA),
    KEY_PREMIUM("key_premium", "Klucz Premium", 10, CrateType.PREMIUM),
    KEY_SPECJALNA("key_specjalna", "Klucz Specjalny", 5, CrateType.SPECJALNA),
    KEY_KOSMETYCZNA("key_kosmetyczna", "Klucz Kosmetyczny", 5, CrateType.KOSMETYCZNA);

    private final String id, title;
    private final int amount;
    private final CrateType key;

    MediaGift(String id, String title, int amount, CrateType key) {
        this.id = id;
        this.title = title;
        this.amount = amount;
        this.key = key;
    }

    public String id() { return id; }
    public String title() { return title; }
    /** Pieces in one pack. */
    public int amount() { return amount; }
    /** Crate key type, or null for vouchers / rank time. */
    public CrateType key() { return key; }

    public static MediaGift byId(String id) {
        for (MediaGift gift : values()) if (gift.id.equals(id)) return gift;
        return null;
    }
}
