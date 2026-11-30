package pl.lokos.core.items;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.events.EventRelicPolicy;
import pl.lokos.core.events.EventType;
import pl.lokos.core.helpers.Messages;

import java.util.*;

/**
 * Signed event relics have small, time-limited, season-specific abilities.
 * They never generate currency, keys, drops, ranks or permanent buffs.
 * No PvP damage bonuses, teleport or inventory mutation.
 */
public final class EventRelicAbilities implements Listener {
    private final EventManager events;
    private final SpecialItemService items;
    private final Map<UUID, Map<String,Long>> nextUse=new HashMap<>();

    public EventRelicAbilities(EventManager events,SpecialItemService items){
        this.events=Objects.requireNonNull(events);
        this.items=Objects.requireNonNull(items);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void interact(PlayerInteractEvent event){
        if(event.getHand()!=EquipmentSlot.HAND ||
                (event.getAction()!=Action.RIGHT_CLICK_AIR &&
                        event.getAction()!=Action.RIGHT_CLICK_BLOCK))return;
        Player player=event.getPlayer();
        if(!pl.lokos.core.security.GameplayAccess.allModes(player)||!events.relicUseAllowed(player))return;
        EventType active=events.active();
        if(active==null&&(events.seasonEvents()==null||events.seasonEvents().active()==null))return;
        ItemStack held=event.getItem();
        if(held==null||!held.hasItemMeta())return;
        for(EventRelics.Relic relic:EventRelics.all()){
            if(events.owner(relic.event()).active()!=relic.event()||!items.isSpecial(held,relic.id()))continue;
            long now=System.currentTimeMillis();
            var byItem=nextUse.computeIfAbsent(player.getUniqueId(),k->new HashMap<>());
            long until=byItem.getOrDefault(relic.id(),0L);
            if(until>now){
                Messages.info(player,"Relikt odnawia się jeszcze "+((until-now+999)/1000)+" s.");
                return;
            }
            byItem.put(relic.id(),now+EventRelicPolicy.cooldownMillis(relic.id()));
            activate(player,relic.id(),events.owner(relic.event()));
            return;
        }
    }

    private void activate(Player player,String id,EventManager events){
        switch(id){
            case "medalion_wiosny" -> events.eggs().sendHints(player);
            case "tarcza_lodowego_krola" -> {
                player.removePotionEffect(PotionEffectType.SLOWNESS);
                player.setFreezeTicks(0);
                Messages.success(player,"Tarcza Lodowego Króla rozproszyła chłód.");
            }
            case "latarnia_zjaw" -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION,20*12,0,false,false,true));
                events.seasonal().sendHints(player);
            }
            case "szabla_kapitana" -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING,20*12,0,false,false,true));
                events.seasonal().sendHints(player);
            }
            case "medal_kontraktu" -> events.contracts().sendStatus(player);
            case "odlamek_komety" -> events.meteors().sendHints(player);
            case "motyka_zlotych_plonow" -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE,20*8,0,false,false,true));
                events.seasonal().sendHints(player);
            }
            case "harpun_glebin" -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.DOLPHINS_GRACE,20*8,0,false,false,true));
                events.fishingDepths().sendHints(player);
            }
            case "rdzen_tytana" -> events.elites().sendHints(player);
            default -> {return;}
        }
        player.getWorld().spawnParticle(Particle.HAPPY_VILLAGER,player.getLocation().add(0,1,0),
                14,0.4,0.5,0.4,0.04);
        player.playSound(player.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,0.45f,1.5f);
    }

    @EventHandler public void quit(PlayerQuitEvent event){
        nextUse.remove(event.getPlayer().getUniqueId());
    }
}
