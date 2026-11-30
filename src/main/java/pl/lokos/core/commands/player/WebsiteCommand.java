package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.ServerStyle;

/**
 * The scoreboard sidebar cannot receive click events. /strona sends the
 * same branded address as a real, clickable Adventure chat component.
 * The HTTPS URL and server branding are sourced from Config.json. It is never assembled from an untrusted player name.
 */
public final class WebsiteCommand implements BasicCommand {
    private final org.bukkit.plugin.java.JavaPlugin plugin;
    public WebsiteCommand(){this(null);}
    public WebsiteCommand(org.bukkit.plugin.java.JavaPlugin plugin){this.plugin=plugin;}
    private static String url(){
        return pl.lokos.core.config.GeneralConfig.active().website();
    }
    private static String msg(String fallback){
        return fallback
                .replace("{command}","strona")
                .replace("{url}",url())
                .replace("{host}",pl.lokos.core.config.GeneralConfig.active().websiteHost())
                .replace("{server}",pl.lokos.core.config.GeneralConfig.active().serverName());
    }

    @Override
    public void execute(CommandSourceStack stack,String[] args) {
        if(args.length>0){
            Messages.usage(stack.getSender(),"/strona");
            return;
        }
        if(stack.getSender() instanceof org.bukkit.entity.Player player && plugin instanceof pl.lokos.core.basic.CorePlugin core){
            if(!core.sendNetworkWebsiteCode(player))Messages.error(player,"Integracja WWW jest niedostępna.");
            return;
        }
        Component website=Colors.color(msg(ServerStyle.WHITE+"🔎 "+ServerStyle.SOCIAL+"{host}"))
                .clickEvent(ClickEvent.openUrl(url()))
                .hoverEvent(HoverEvent.showText(
                        Colors.color(msg(ServerStyle.GREEN+"Kliknij, aby otworzyć "+ServerStyle.WHITE+"{url}"))));
        stack.getSender().sendMessage(Colors.color(ServerStyle.BRAND+" • "+ServerStyle.TEXT+
                        "Oficjalna strona "+ServerStyle.brand()+ServerStyle.DECOR+": ")
                .append(website));
    }
}
