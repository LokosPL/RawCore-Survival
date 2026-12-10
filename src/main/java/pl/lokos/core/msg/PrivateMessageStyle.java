package pl.lokos.core.msg;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

/**
 * Look of a private message in chat, one line per viewer:
 * <pre>[bubble] Ty » Nick: message      (you wrote)
 * [bubble] Nick » Ty: message      (you received)</pre>
 * The bubble is a glyph of the {@code core:chat} font (gold with the tail on the right for sent messages, cyan with the
 * tail on the left for received ones; drawn by {@code tools/resourcepack/msg_icons.py}, characters checked by
 * {@code test_msg_icons.py}). Players without the pack see a plain envelope in the same colour. Clicking the bubble or the
 * other player's name suggests {@code /msg <nick> }. The text of the message is never interpreted.
 */
public final class PrivateMessageStyle {
    static final char SENT_ICON = (char) 0xEA10;
    static final char RECEIVED_ICON = (char) 0xEA11;
    static final Key FONT = Key.key("core", "chat");

    private static final TextColor SENT_TINT = TextColor.color(0xFFE47A);
    private static final TextColor RECEIVED_TINT = TextColor.color(0x70D6E8);
    private static final TextColor NAME = TextColor.color(0xFFE47A);
    private static final TextColor SELF = TextColor.color(0x8394A7);
    private static final TextColor SEPARATOR = TextColor.color(0x687A8C);
    private static final TextColor MESSAGE = TextColor.color(0xD6DEE7);

    private PrivateMessageStyle() { }

    /** What the sender sees: {@code Ty » target: message}. */
    public static Component sent(boolean pack, String target, String message) {
        return line(icon(pack, true), target, Component.text("Ty", SELF), name(target), message, true);
    }

    /** What the recipient sees: {@code sender » Ty: message}. */
    public static Component received(boolean pack, String sender, String message) {
        return line(icon(pack, false), sender, name(sender), Component.text("Ty", SELF), message, false);
    }

    /** Second line under the sent message when the recipient is offline: where it went and how full the box is. */
    public static Component offlineNote(String target, int count, int max) {
        TextColor counter = count >= max ? TextColor.color(0xFF727F) : TextColor.color(0x89E5B0);
        return Component.empty()
                .append(Component.text("   ↳ ", SEPARATOR))
                .append(name(target))
                .append(Component.text(" jest offline ", SELF))
                .append(Component.text("• ", SEPARATOR))
                .append(Component.text("wiadomość czeka w jego skrzynce ", SELF))
                .append(Component.text("(" + count + "/" + max + ")", counter))
                .hoverEvent(HoverEvent.showText(Component.text("Gracz zobaczy ją w /mailbox po wejściu na serwer.", NamedTextColor.GRAY)));
    }

    private static Component line(Component icon, String other, Component from, Component to, String message, boolean sent) {
        HoverEvent<Component> hover = HoverEvent.showText(Component.text("Kliknij, aby napisać do ", NamedTextColor.GRAY)
                .append(Component.text(other, NAME)));
        ClickEvent click = ClickEvent.suggestCommand("/msg " + other + " ");
        Component head = Component.empty()
                .append(icon.hoverEvent(hover).clickEvent(click))
                .append(Component.text(" "))
                .append(sent ? from : from.hoverEvent(hover).clickEvent(click))
                .append(Component.text(" » ", SEPARATOR))
                .append(sent ? to.hoverEvent(hover).clickEvent(click) : to)
                .append(Component.text(": ", SEPARATOR));
        return head.append(Component.text(message, MESSAGE));
    }

    private static Component name(String name) {
        return Component.text(name, NAME);
    }

    private static Component icon(boolean pack, boolean sent) {
        if (pack) return Component.text(String.valueOf(sent ? SENT_ICON : RECEIVED_ICON)).font(FONT).color(NamedTextColor.WHITE);
        return Component.text("✉", sent ? SENT_TINT : RECEIVED_TINT);
    }
}
