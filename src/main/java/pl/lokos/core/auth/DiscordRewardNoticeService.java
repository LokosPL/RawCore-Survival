package pl.lokos.core.auth;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.helpers.Colors;

import java.time.Duration;
import java.util.*;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Personal delivery after Discord SQL commit. Offline claims are queued until the
 * recipient finishes Discord authentication, never shown in the restricted lobby.
 * Only the notification is retried; the reward is never granted again.
 */
public final class DiscordRewardNoticeService {
    private final JavaPlugin plugin;
    private final DiscordRewardNoticeRepository repository;
    private final Predicate<UUID> authenticated;
    private final Set<UUID> active=new HashSet<>();

    public DiscordRewardNoticeService(JavaPlugin plugin,DatabaseExecutor db,
                                      Predicate<UUID> authenticated){
        this.plugin=Objects.requireNonNull(plugin);
        this.repository=new DiscordRewardNoticeRepository(db);
        this.authenticated=Objects.requireNonNull(authenticated);
    }
    public static String subtitle(DiscordStatusRewards.Choice choice){
        return switch(choice){
            case SPECIAL_KEY, PREMIUM_KEY -> "&#C8D5E8Odebrałeś nagrodę! &#FFE47ASprawdź /odbierz";
            case PREMIUM_3D -> "&#C8D5E8Premium na 3 dni aktywne! &#FFE47ASprawdź /premium";
            case CRATE_PREMIUM_3D -> "&#C8D5E8Voucher Premium na 3 dni! &#FFE47AOdbierz w /odbierz";
        };
    }
    public static String chat(DiscordStatusRewards.Choice choice){
        return switch(choice){
            case SPECIAL_KEY, PREMIUM_KEY -> "&#FFE47A&lNagroda Discord &r&#FFBB58» &#89E5B0Odebrałeś "+choice.title()+"! &#FFE47ASprawdź /odbierz.";
            case CRATE_PREMIUM_3D -> "&#FFE47A&lSkrzynia Lobby &r&#FFBB58» &#89E5B0Wypadł Ci voucher Premium na 3 dni! &#FFE47AOdbierz go w /odbierz.";
            case PREMIUM_3D -> "&#FFE47A&lNagroda Discord &r&#FFBB58» &#89E5B0Odebrałeś Premium na 3 dni! &#FFE47ASprawdź /premium.";
        };
    }

    /** Called after a valid network session is accepted. */
    public void afterAuthenticated(Player player){
        if(!plugin.isEnabled())return;
        Bukkit.getScheduler().runTaskLater(plugin,()->drain(player.getUniqueId()),50L);
    }
    /** Called from JDA callback after the accepted SQL transaction has committed. */
    public void afterClaim(UUID owner){
        if(!plugin.isEnabled())return;
        Bukkit.getScheduler().runTask(plugin,()->drain(owner));
    }
    private void drain(UUID owner){
        Player p=Bukkit.getPlayer(owner);
        if(!plugin.isEnabled()||p==null||!p.isOnline()||!authenticated.test(owner)
                ||!active.add(owner))return;
        repository.pending(owner).whenComplete((notices,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                Player player=Bukkit.getPlayer(owner);
                if(error!=null){
                    active.remove(owner);
                    plugin.getLogger().log(Level.WARNING,"Nie pobrano nagród Discord do powiadomienia dla "+owner,error);
                    return;
                }
                if(player==null||!player.isOnline()||!authenticated.test(owner)){
                    active.remove(owner);
                    return;
                }
                if(notices==null||notices.isEmpty()){active.remove(owner);return;}
                // Show one title (latest reward) and each personal chat receipt.
                for(var notice:notices)player.sendMessage(Colors.color(chat(notice.choice())));
                var latest=notices.getLast();
                player.showTitle(Title.title(Colors.color(pl.lokos.core.manager.TeleportTitles.heading(latest.choice()==DiscordStatusRewards.Choice.CRATE_PREMIUM_3D?"SKRZYNIA LOBBY":"NAGRODA DISCORD")),
                        Colors.color(subtitle(latest.choice())),
                        Title.Times.times(Duration.ofMillis(250),Duration.ofSeconds(3),Duration.ofMillis(500))));
                repository.acknowledge(owner,notices.stream().map(DiscordRewardNoticeRepository.Notice::id).toList())
                        .whenComplete((unused,ackError)->{
                            if(ackError!=null)
                                plugin.getLogger().log(Level.WARNING,
                                        "Nie potwierdzono wyświetlenia powiadomienia Discord dla "+owner,ackError);
                            if(!plugin.isEnabled())return;
                            Bukkit.getScheduler().runTask(plugin,()->{
                                active.remove(owner);
                                if(ackError==null&&notices.size()==10)
                                    Bukkit.getScheduler().runTaskLater(plugin,()->drain(owner),10L);
                            });
                        });
            });
        });
    }
}
