package pl.lokos.core.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Messages;

import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import java.util.regex.Pattern;

/** Szybka blokada przed rendererem rang; bez zapytań SQL lub plików w AsyncChatEvent. */
public final class ChatListener implements Listener {
    private final JavaPlugin plugin;
    private final ChatManager chats;
    private final Map<UUID,Long> lastWarn = new ConcurrentHashMap<>();
    private static final Pattern LINK=Pattern.compile(
            "(?i)(?:https?://|www\\.|(?:[a-z0-9-]+\\.)+(?:pl|com|net|gg|org|io|tv|dev|me|eu)(?:/|\\b))");
    public static boolean hasExternalLink(String text){
        return text!=null&&LINK.matcher(text).find();
    }
    public ChatListener(JavaPlugin plugin,ChatManager chats){this.plugin=plugin;this.chats=chats;}

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void chat(AsyncChatEvent event){
        UUID uuid=event.getPlayer().getUniqueId();
        var decision=chats.check(uuid,System.currentTimeMillis());
        String raw=PlainTextComponentSerializer.plainText().serialize(event.message());
        var detected=chats.contentViolation(raw);
        // Swearing is not muted: the words are shown as "c***" in the normal chat colour.
        if(detected==ChatContentFilter.Violation.PROFANITY){
            String censored=ChatContentFilter.censor(raw);
            if(!censored.equals(raw))event.message(net.kyori.adventure.text.Component.text(censored));
        }
        var violation=detected==ChatContentFilter.Violation.PROFANITY?ChatContentFilter.Violation.NONE:detected;
        if(decision!=ChatPolicy.Decision.MUTED&&violation!=ChatContentFilter.Violation.NONE){
            event.setCancelled(true);
            long mutedAt=System.currentTimeMillis();
            chats.automaticMute(uuid,event.getPlayer().getName(),violation,mutedAt);
            String name=event.getPlayer().getName();
            // Advertising: a public mute notice in the Anticheat style, the same for everyone.
            if(plugin.isEnabled())plugin.getServer().getScheduler().runTask(plugin,()->
                pl.lokos.core.moderation.ModerationNotice.broadcast(false,name,"Anticheat",
                        pl.lokos.core.moderation.ModerationNotice.length(30*60_000L),
                        java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.of("Europe/Warsaw"))
                                .format(java.time.Instant.ofEpochMilli(mutedAt+30*60_000L)),
                        "próbę reklamy innego serwera",1));return;
        }
        if(decision==ChatPolicy.Decision.ALLOW){
            // Spam/mute/slow checks have already run; creators cannot bypass them.
            if(!hasExternalLink(PlainTextComponentSerializer.plainText()
                    .serialize(event.message()))||chats.canPostLinks(uuid))return;
            event.setCancelled(true);
            if(plugin.isEnabled())plugin.getServer().getScheduler().runTask(plugin,()->{
                if(event.getPlayer().isOnline())
                    Messages.error(event.getPlayer(),
                            "Linki na czacie mogą wysyłać twórcy z rangą Media i upoważniona administracja.");
            });
            return;
        }
        event.setCancelled(true);
        String message=switch(decision){
            case MUTED -> {
                var mute=chats.mute(uuid);
                yield chats.config().mutedMessage().replace("{reason}",mute==null?"Wyciszenie":mute.reason().replace("&",""));
            }
            case NEW_PLAYER -> "Aby pisać na czacie, rozegraj "+ChatManager.MIN_CHAT_PLAYTIME_MINUTES+" minut na serwerze.";
            case CLOSED -> chats.config().chatDisabledMessage();
            case RANK -> chats.config().rankRestrictedMessage();
            case SLOW -> {
                long wait=chats.slowWait(uuid,System.currentTimeMillis());
                if(wait>0)pl.lokos.core.helpers.WaitTime.countdown(event.getPlayer(),System.currentTimeMillis()+wait,"Kolejna wiadomość za");
                yield wait>0?pl.lokos.core.helpers.WaitTime.message("wyślesz kolejną wiadomość",wait)
                        :chats.config().slowMessage()
                        .replace("{count}",Integer.toString(chats.config().slowMaxMessages()))
                        .replace("{seconds}",Integer.toString(chats.config().slowWindowSeconds()));
            }
            default -> "";
        };
        if(!plugin.isEnabled())return;
        long now=System.currentTimeMillis();
        Long previous=lastWarn.put(uuid,now);
        if(previous!=null && now-previous<1200L)return;
        plugin.getServer().getScheduler().runTask(plugin,()->{
            if(event.getPlayer().isOnline())Messages.error(event.getPlayer(),message);
        });
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        UUID id=event.getPlayer().getUniqueId();
        chats.leave(id);
        lastWarn.remove(id);
    }
}
