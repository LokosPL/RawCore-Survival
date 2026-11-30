package pl.lokos.core.notifications;

/**
 * One short game-event post to the Discord events channel. Wired in CorePlugin to
 * {@code DiscordAuthBot.publishGameEvent}; when the bot is off this is a no-op.
 */
@FunctionalInterface
public interface DiscordFeed {
    DiscordFeed NONE = (title, text, color) -> { };

    void post(String title, String text, int color);
}
