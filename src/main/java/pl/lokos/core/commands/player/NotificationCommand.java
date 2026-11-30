package pl.lokos.core.commands.player;

import pl.lokos.core.notifications.NotificationService;
import pl.lokos.core.notifications.NotificationPreferences;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Messages;

import java.util.*;

public final class NotificationCommand implements BasicCommand {
    private final JavaPlugin plugin;
    private final NotificationService notifications;
    public NotificationCommand(JavaPlugin plugin,NotificationService notifications){
        this.plugin=plugin;this.notifications=notifications;
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!(sender instanceof Player player)){
            Messages.error(sender, "Ta komenda wymaga konta gracza.");
            return;
        }
        if(args.length==0){notifications.open(player);return;}
        if(args.length!=2){
            Messages.usage(sender, "/powiadomienia <automatyczne|dropy|eventy|walki|battlepass|doladowania|zakupy|klucze|ghasty> <wlacz|wylacz>");
            return;
        }
        NotificationPreferences.Category category=NotificationPreferences.Category.parse(args[0]);
        Boolean value=switch(args[1].toLowerCase(Locale.ROOT)){
            case "wlacz","włącz","on","tak"->true;
            case "wylacz","wyłącz","off","nie"->false;
            default->null;
        };
        if(category==null||value==null){
            Messages.usage(sender, "/powiadomienia <automatyczne|dropy|eventy|walki|battlepass|doladowania|zakupy|klucze|ghasty> <wlacz|wylacz>");
            return;
        }
        if(!notifications.ready(player.getUniqueId())){
            Messages.error(sender, "Ustawienia jeszcze się wczytują. Spróbuj za chwilę.");
            return;
        }
        notifications.set(player.getUniqueId(),category,value).whenComplete((result,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(!player.isOnline())return;
                if(error!=null)Messages.error(player, "Nie udało się zapisać preferencji. Spróbuj ponownie.");
                else Messages.success(player, category.label() + ": " +
                        (result.enabled(category) ? "włączone" : "wyłączone"));
            });
        });
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player))return List.of();
        if(args.length==1)return starts(java.util.Arrays.stream(NotificationPreferences.Category.values()).filter(NotificationPreferences.Category::configurable).map(NotificationPreferences.Category::id).toList(),args[0]);
        if(args.length==2)return starts(List.of("wlacz","wylacz"),args[1]);
        return List.of();
    }
    private static List<String> starts(List<String> values,String prefix){
        String lower=prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(s->s.startsWith(lower)).toList();
    }
}
