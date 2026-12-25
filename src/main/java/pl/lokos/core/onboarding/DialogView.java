package pl.lokos.core.onboarding;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the native (Paper Dialog API) window of one page: speaker name in the title, the NPC portrait from the
 * {@code core:dialog} font above the text when the resource pack is loaded, the page text and the navigation buttons.
 * Everything that touches the Dialog API lives here; the rest of the package is plain logic.
 */
public final class DialogView {
    static final Key FONT = Key.key("core", "dialog");
    /** Blank lines that the 40 px tall portrait glyph hangs over (a text line is 9 px). */
    static final int PORTRAIT_LINES = 4;
    static final int WIDTH = 330;
    static final int BUTTON_WIDTH = 108;

    private static final TextColor TEXT = TextColor.color(0xECE6D6);
    private static final TextColor EMPHASIS = TextColor.color(0xF2B134);
    private static final TextColor COMMAND = TextColor.color(0x89E5B0);
    private static final TextColor MUTED = TextColor.color(0x9AA3AE);

    /** A navigation button: its label and what it does on the main thread. */
    public record Button(String label, Runnable action) { }

    private DialogView() { }

    public static Dialog build(Plugin plugin, GuideScene scene, int page, String player, boolean portrait, List<Button> buttons) {
        GuideVoice voice = scene.voice();
        List<DialogBody> body = new ArrayList<>();
        if (portrait) body.add(DialogBody.plainMessage(portraitLine(voice), WIDTH));
        body.add(DialogBody.plainMessage(text(scene.text(page, player)), WIDTH));

        DialogBase base = DialogBase.builder(title(scene, page))
                .canCloseWithEscape(true)
                .body(body)
                .build();

        List<ActionButton> actions = new ArrayList<>();
        for (Button button : buttons) actions.add(action(plugin, button));
        int columns = Math.max(1, Math.min(actions.size(), 3));
        return Dialog.create(factory -> factory.empty().base(base).type(DialogType.multiAction(actions, null, columns)));
    }

    static ActionButton action(Plugin plugin, Button button) {
        Runnable run = button.action();
        DialogAction click = DialogAction.customClick(
                (view, audience) -> Bukkit.getScheduler().runTask(plugin, run),
                ClickCallback.Options.builder().build());
        return ActionButton.create(Component.text(button.label()), null, BUTTON_WIDTH, click);
    }

    static Component title(GuideScene scene, int page) {
        GuideVoice voice = scene.voice();
        Component title = Component.empty().append(
                Component.text(voice.speaker(), color(voice.color()), TextDecoration.BOLD));
        if (scene.size() > 1) {
            title = title.append(Component.text("   " + (page + 1) + "/" + scene.size(), MUTED));
        }
        return title;
    }

    /** The portrait glyph, the speaker's role next to it and the blank lines the glyph hangs over. */
    static Component portraitLine(GuideVoice voice) {
        Component line = Component.empty()
                .append(Component.text(voice.glyph()).font(FONT).color(NamedTextColor.WHITE))
                .append(Component.text("  " + voice.role(), MUTED));
        for (int i = 0; i < PORTRAIT_LINES; i++) line = line.append(Component.newline()).append(Component.text(" "));
        return line;
    }

    /** Paragraphs separated by a blank line, runs styled by {@link GuideMarkup}. */
    static Component text(String page) {
        Component out = Component.empty();
        String[] paragraphs = page.split("\n");
        for (int i = 0; i < paragraphs.length; i++) {
            if (i > 0) out = out.append(Component.newline()).append(Component.newline());
            for (GuideMarkup.Run run : GuideMarkup.parse(paragraphs[i])) {
                Component part = Component.text(run.text());
                part = switch (run.style()) {
                    case EMPHASIS -> part.color(EMPHASIS);
                    case COMMAND -> part.color(COMMAND);
                    case PLAIN -> part.color(TEXT);
                };
                out = out.append(part);
            }
        }
        return out;
    }

    private static TextColor color(String hex) {
        TextColor parsed = TextColor.fromHexString(hex);
        return parsed == null ? EMPHASIS : parsed;
    }
}
