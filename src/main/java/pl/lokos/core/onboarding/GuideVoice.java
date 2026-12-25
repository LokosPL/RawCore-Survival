package pl.lokos.core.onboarding;

import java.util.Locale;

/**
 * Speaker of an onboarding dialog. The glyph is the portrait in the {@code core:dialog} bitmap font; ids and glyphs are
 * generated from the real NPC skins by {@code tools/resourcepack/dialog_portraits.py} and checked against this
 * file by {@code test_dialog_portraits.py}, so the two sides cannot drift apart.
 */
public enum GuideVoice {
    FARMER("farmer", "\uEA00", "Farmer", "plony i zlecenia", "#F2B134"),
    INZYNIER("inzynier", "\uEA01", "Inżynier", "stół rzemieślniczy", "#89E5B0"),
    KARTOGRAF("kartograf", "\uEA02", "Kartograf", "miejsca i mapa", "#8FC7FF"),
    HANDLARZ("handlarz", "\uEA03", "Handlarz", "rynek graczy", "#FFBB58"),
    PRZEPUSTKA("przepustka", "\uEA04", "Przepustka", "karnet i nagrody", "#C77DFF"),
    WYDARZENIA("wydarzenia", "\uEA05", "Wydarzenia", "konkursy i nagrody", "#FF727F"),
    OTCHLAN("otchlan", "\uEA06", "Strażnik Pieczęci", "Otchłań", "#B58CFF"),
    KUZNIA("kuznia", "\uEA07", "Mistrz Gniewko", "mistrz kuźni", "#FF9D63");

    private final String id;
    private final String glyph;
    private final String speaker;
    private final String role;
    private final String color;

    GuideVoice(String id, String glyph, String speaker, String role, String color) {
        this.id = id;
        this.glyph = glyph;
        this.speaker = speaker;
        this.role = role;
        this.color = color;
    }

    /** Stable id, also the file name of the portrait texture. */
    public String id() { return id; }

    /** The single private-use character that draws the portrait in the dialog font. */
    public String glyph() { return glyph; }

    /** Name shown in the dialog title. */
    public String speaker() { return speaker; }

    /** Short description under which the speaker is known on the server. */
    public String role() { return role; }

    /** Accent colour of the speaker name, {@code #RRGGBB}. */
    public String color() { return color; }

    public static GuideVoice byId(String id) {
        if (id == null) return null;
        String key = id.toLowerCase(Locale.ROOT);
        for (GuideVoice voice : values()) if (voice.id.equals(key)) return voice;
        return null;
    }
}
