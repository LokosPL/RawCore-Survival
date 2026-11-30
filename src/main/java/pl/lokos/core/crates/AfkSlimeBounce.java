package pl.lokos.core.crates;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.function.Predicate;

/**
 * One lightweight check per tick, on the Paper primary thread.
 * Only a real slime block beneath the feet inside the registered "afk"
 * region has the soft bounce. No custom movement in the rest of the world.
 */
public final class AfkSlimeBounce implements Listener, Runnable {
    private static final long CHECK_EVERY_TICKS=1L;
    private final JavaPlugin plugin;
    private final CrateManager crates;
    private final Predicate<UUID> authenticated;
    private final Map<UUID,Long> lastBounce=new HashMap<>();
    private long ticks;
    public AfkSlimeBounce(JavaPlugin plugin,CrateManager crates,Predicate<UUID> authenticated){
        this.plugin=Objects.requireNonNull(plugin);
        this.crates=Objects.requireNonNull(crates);
        this.authenticated=Objects.requireNonNull(authenticated);
    }
    public void start(){
        Bukkit.getScheduler().runTaskTimer(plugin,this,CHECK_EVERY_TICKS,CHECK_EVERY_TICKS);
    }
    @Override public void run(){
        ticks+=CHECK_EVERY_TICKS;
        for(Player player:Bukkit.getOnlinePlayers()){
            UUID id=player.getUniqueId();
            if(!player.isOnline()||!authenticated.test(id)||player.isDead()
                    ||player.isInsideVehicle()||player.isFlying()||player.isGliding()
                    ||player.isSwimming()||player.isSleeping()
                    ||player.getGameMode()==GameMode.SPECTATOR){
                lastBounce.remove(id);
                continue;
            }
            Location feet=player.getLocation();
            // Check region before reading the world block to avoid chunk loads outside AFK.
            if(!crates.inAfkRegion(feet)){
                lastBounce.remove(id);
                continue;
            }
            // Player.isOnGround is a client flag and can be stale at a slime landing.
            // Test the actual collision surface under the player's footprint instead.
            boolean slime=AfkSlimeSurface.supports(feet,player.getBoundingBox());
            var velocity=player.getVelocity();
            long previous=lastBounce.getOrDefault(id,-AfkSlimeBouncePolicy.COOLDOWN_TICKS);
            if(!AfkSlimeBouncePolicy.shouldBounce(true,slime,slime,
                    true,player.isSneaking(),velocity.getY(),ticks,previous))continue;
            lastBounce.put(id,ticks);
            // Preserve horizontal steering. Do not touch position or award logic.
            velocity.setY(AfkSlimeBouncePolicy.UPWARD_VELOCITY);
            player.setVelocity(velocity);
        }
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        lastBounce.remove(event.getPlayer().getUniqueId());
    }
}
