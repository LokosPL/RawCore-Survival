package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import pl.lokos.core.border.BorderMapMenu;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;

import java.util.*;
import java.util.function.Function;

/** Public sector map and world-border progress. */
public final class MapCommand implements BasicCommand {
    private static final long SHARE_COOLDOWN=30_000L;
    private final BorderMapMenu menu;
    private final pl.lokos.core.border.WorldAtlasService atlas;
    /** Owner and members of the player's plot (may include the player); null when plots are unavailable. */
    private final Function<Player,Set<UUID>> crew;
    private final Map<UUID,Long> lastShare=new HashMap<>();
    public MapCommand(BorderMapMenu menu){this(menu,null,null);}
    public MapCommand(BorderMapMenu menu,pl.lokos.core.border.WorldAtlasService atlas){this(menu,atlas,null);}
    public MapCommand(BorderMapMenu menu,pl.lokos.core.border.WorldAtlasService atlas,Function<Player,Set<UUID>> crew){
        this.menu=Objects.requireNonNull(menu);this.atlas=atlas;this.crew=crew;
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),"Użycie: /mapa w grze.");return;
        }
        if(args.length==1&&args[0].equalsIgnoreCase("stop")&&atlas!=null){atlas.clearDestination(player);return;}
        // Sectors belong to the Survival overworld: no map in the Nether, the End or the Abyss.
        if(player.getWorld().getEnvironment()!=org.bukkit.World.Environment.NORMAL){
            Messages.warning(player,"Mapa sektorów działa tylko w Survivalu i na spawnie. W Netherze, Endzie i Otchłani jest niedostępna.");return;
        }
        if(args.length==1&&(args[0].equalsIgnoreCase("udostepnij")||args[0].equalsIgnoreCase("udostępnij"))&&atlas!=null){share(player);return;}
        if(args.length==3&&args[0].equalsIgnoreCase("cel")&&atlas!=null){
            try{atlas.setDestination(player,Integer.parseInt(args[1]),Integer.parseInt(args[2]));}
            catch(NumberFormatException invalid){Messages.info(player,"Podaj całkowite numery sektorów, np. /mapa cel 4 -2.");}
            return;
        }
        if(args.length!=0){Messages.info(player,"Użycie: /mapa • /mapa cel <sektor X> <sektor Z> • /mapa udostepnij • /mapa stop");return;}
        menu.open(player);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length<=1){
            String prefix=args.length==0?"":args[0].toLowerCase(Locale.ROOT);
            return List.of("cel","udostepnij","stop").stream().filter(v->v.startsWith(prefix)).toList();
        }
        return List.of();
    }
    /**
     * Sends the current target to online plot mates as a clickable invitation. Nothing is set for them until they
     * click it, which runs the ordinary {@code /mapa cel X Z} with all its checks.
     */
    private void share(Player player){
        var target=atlas.target(player);
        if(target==null){Messages.info(player,"Najpierw wybierz cel w /mapa, potem go udostępnij.");return;}
        if(crew==null){Messages.info(player,"Udostępnianie celu działa dla członków działki.");return;}
        Set<UUID> mates=new HashSet<>(crew.apply(player));mates.remove(player.getUniqueId());
        if(mates.isEmpty()){Messages.info(player,"Nie masz działki z innymi członkami. Udostępnianie celu działa w obrębie działki.");return;}
        long now=System.currentTimeMillis();
        long since=now-lastShare.getOrDefault(player.getUniqueId(),0L);
        if(since<SHARE_COOLDOWN){Messages.info(player,"Cel udostępnisz ponownie za "+((SHARE_COOLDOWN-since+999)/1000)+" s.");return;}
        String command="/mapa cel "+target.x()+" "+target.z();
        Component invite=Colors.color("&#FFE47A"+player.getName()+" &#BBC8D7udostępnia cel wyprawy: &#89E5B0sektor "+pl.lokos.core.border.WorldMapBounds.label(target.x(),target.z())+" ")
                .append(Colors.color("&#FFE47A&l[PRZYJMIJ CEL]")
                        .clickEvent(ClickEvent.runCommand(command))
                        .hoverEvent(HoverEvent.showText(Colors.color("&#BBC8D7Kliknij, aby ustawić ten sam cel.\n&#687A8CNiczego nie ustawiamy bez kliknięcia."))));
        int sent=0;
        for(UUID id:mates){
            Player mate=Bukkit.getPlayer(id);
            if(mate==null||!mate.isOnline()||!atlas.allowed(mate))continue;
            mate.sendMessage(invite);mate.playSound(mate.getLocation(),Sound.BLOCK_NOTE_BLOCK_CHIME,0.5f,1.4f);sent++;
        }
        if(sent==0){Messages.info(player,"Żaden członek działki nie jest teraz online.");return;}
        lastShare.put(player.getUniqueId(),now);
        if(lastShare.size()>512)lastShare.values().removeIf(at->now-at>SHARE_COOLDOWN);
        Messages.success(player,"Udostępniono cel "+target.x()+", "+target.z()+" członkom działki online: "+sent+".");
    }
}
