package pl.lokos.core.onboarding;

import java.util.List;
import java.util.Objects;

/**
 * One conversation: the welcome of a new player or a contextual tip. Pages are paragraphs separated by {@code \n},
 * in {@link GuideMarkup} syntax; {@code {gracz}} is replaced with the player's name.
 */
public record GuideScene(String id, Kind kind, GuideVoice voice, List<String> pages, String finishLabel, boolean offerGuide) {
    public enum Kind {
        /** Shown once after the first login, resumable, always skippable. */
        WELCOME,
        /** A short tip shown after the first real use of a mechanic. */
        CONTEXT,
        /** A conversation the player started himself by talking to an NPC. */
        NPC
    }

    public static final int MAX_PAGE_CHARS = 340;
    public static final int MAX_PARAGRAPHS = 4;

    public GuideScene {
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(voice);
        pages = List.copyOf(pages);
        if (pages.isEmpty()) throw new IllegalArgumentException("scene " + id + " has no pages");
        Objects.requireNonNull(finishLabel);
    }

    public int size() { return pages.size(); }

    public boolean last(int page) { return page >= pages.size() - 1; }

    /** Page text for the player, with the name substituted. */
    public String text(int page, String player) {
        int index = Math.max(0, Math.min(page, pages.size() - 1));
        return pages.get(index).replace("{gracz}", player == null ? "" : player);
    }
}
