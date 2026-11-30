package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.entity.Player;
import pl.lokos.core.crates.AfkMenu;
import pl.lokos.core.helpers.Messages;
import java.util.Objects;

/** /afk opens the personal AFK progress and music preferences. */
public final class AfkCommand implements BasicCommand, org.bukkit.event.Listener {
    private final java.util.Set<java.util.UUID> inside=new java.util.HashSet<>();
    private final AfkMenu menu;
    public AfkCommand(AfkMenu menu){this.menu=Objects.requireNonNull(menu);}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.error(source.getSender(),"Panel AFK otworzysz tylko w grze.");return;
        }
        if(args.length!=0){Messages.usage(source.getSender(),"/afk");return;}
        if(!menu.allowedHere(player)){
            Messages.error(player,"Panel AFK jest dostępny tylko w strefie AFK.");
            return;
        }
        menu.open(player);
    }

    @org.bukkit.event.EventHandler(priority=org.bukkit.event.EventPriority.MONITOR,
            ignoreCancelled=true)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent event){
        org.bukkit.Location to=event.getTo();
        if(to==null)return;
        org.bukkit.Location from=event.getFrom();
        if(from.getWorld()==to.getWorld()
                &&from.getBlockX()==to.getBlockX()
                &&from.getBlockY()==to.getBlockY()
                &&from.getBlockZ()==to.getBlockZ())return;
        Player player=event.getPlayer();
        boolean active=menu.allowedAt(to);
        if(!active){inside.remove(player.getUniqueId());return;}
        if(inside.add(player.getUniqueId())){
            player.showTitle(net.kyori.adventure.title.Title.title(
                    pl.lokos.core.helpers.Colors.color("&#FFE47A&lSTREFA AFK"),
                    pl.lokos.core.helpers.Colors.color(
                            "&#BBC8D7Dostępna komenda &#FFE47A/afk"),
                    net.kyori.adventure.title.Title.Times.times(
                            java.time.Duration.ofMillis(300),
                            java.time.Duration.ofSeconds(3),
                            java.time.Duration.ofMillis(450))));
        }
    }
    @org.bukkit.event.EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event){
        inside.remove(event.getPlayer().getUniqueId());
    }
}
