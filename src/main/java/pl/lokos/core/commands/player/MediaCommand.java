package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.media.MediaInfo;
import pl.lokos.core.media.MediaMenu;

import java.util.Objects;

/** /media: requirements and perks for everyone, the giveaway pack for the Media rank. */
public final class MediaCommand implements BasicCommand {
    private final MediaMenu menu;

    public MediaCommand(MediaMenu menu) { this.menu = Objects.requireNonNull(menu); }

    @Override public String permission() { return null; }
    @Override public boolean canUse(CommandSender sender) { return true; }

    @Override public void execute(CommandSourceStack source, String[] args) {
        if (source.getSender() instanceof Player player) { menu.open(player); return; }
        CommandSender to = source.getSender();
        Messages.title(to, "&#FF6EC7" + MediaInfo.TITLE);
        Messages.info(to, "TikTok: " + MediaInfo.plain(MediaInfo.TIKTOK));
        Messages.info(to, "YouTube: " + MediaInfo.plain(MediaInfo.YOUTUBE));
        for (String perk : MediaInfo.PERKS) Messages.info(to, MediaInfo.plain(perk));
    }
}
