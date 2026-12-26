package pl.lokos.core.border;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.manager.BossBarHub;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorldAtlasNavigationTest {
    @Test void targetChosenAtSpawnGuidesInSurvivalThenDisappearsOnArrivalAndCompletesAfterThirtyPercent(){
        UUID playerId=UUID.randomUUID(),worldId=UUID.randomUUID(),spawnId=UUID.randomUUID();
        var plugin=mock(JavaPlugin.class);when(plugin.isEnabled()).thenReturn(true);
        var scheduler=mock(BukkitScheduler.class);var timer=new AtomicReference<Runnable>();
        when(scheduler.runTaskTimer(eq(plugin),any(Runnable.class),anyLong(),anyLong())).thenAnswer(call->{timer.set(call.getArgument(1));return mock(org.bukkit.scheduler.BukkitTask.class);});
        var survival=mock(World.class);when(survival.getUID()).thenReturn(worldId);when(survival.getPlayers()).thenReturn(List.of());
        var spawn=mock(World.class);when(spawn.getUID()).thenReturn(spawnId);
        var bounds=mock(WorldBorder.class);when(bounds.getSize()).thenReturn(30_000d);when(bounds.getCenter()).thenReturn(new Location(survival,0,64,0));
        when(survival.getWorldBorder()).thenReturn(bounds);
        var border=mock(BorderManager.class);when(border.ready()).thenReturn(true);
        when(border.state()).thenReturn(new BorderState().started(worldId,0,0,30_000,1));
        var database=mock(DatabaseExecutor.class);when(database.background(anyString(),any())).thenReturn(new CompletableFuture<>());
        var player=mock(Player.class);when(player.getUniqueId()).thenReturn(playerId);when(player.isOnline()).thenReturn(true);
        var currentWorld=new AtomicReference<World>(spawn);when(player.getWorld()).thenAnswer(ignored->currentWorld.get());
        var position=new AtomicReference<double[]>(new double[]{0,0});
        when(player.getLocation()).thenAnswer(ignored->new Location(currentWorld.get(),position.get()[0],64,position.get()[1]));
        when(player.getX()).thenAnswer(ignored->position.get()[0]);when(player.getZ()).thenAnswer(ignored->position.get()[1]);
        when(player.getEyeLocation()).thenAnswer(ignored->new Location(currentWorld.get(),position.get()[0],65.6,position.get()[1]));
        var hub=mock(BossBarHub.class);
        try(var bukkit=mockStatic(Bukkit.class)){
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bukkit.when(()->Bukkit.getWorld(worldId)).thenReturn(survival);
            bukkit.when(()->Bukkit.getPlayer(playerId)).thenReturn(player);
            try(var atlas=new WorldAtlasService(plugin,border,exploration(),database,id->true)){
                atlas.setBossBars(hub);atlas.setDestination(player,4,0);
                assertEquals(new WorldAtlasService.Target(worldId,4,0),atlas.target(player));
                var bars=ArgumentCaptor.forClass(BossBar.class);verify(hub).waypoint(eq(playerId),bars.capture());
                BossBar bar=bars.getValue();assertTrue(plain(bar).contains("/rtp"));assertTrue(plain(bar).contains(WorldMapBounds.label(4,0)));
                currentWorld.set(survival);atlas.changedWorld(new PlayerChangedWorldEvent(player,spawn));
                assertEquals(new WorldAtlasService.Target(worldId,4,0),atlas.target(player));
                timer.get().run();assertTrue(plain(bar).contains("/rtp"));
                var currentBars=ArgumentCaptor.forClass(BossBar.class);verify(hub,atLeast(2)).waypoint(eq(playerId),currentBars.capture());
                BossBar running=currentBars.getAllValues().stream().filter(Objects::nonNull).reduce((a,b)->b).orElseThrow();
                assertTrue(plain(running).contains("bloków"));assertTrue(plain(running).contains(WorldMapBounds.label(4,0)));assertFalse(plain(running).contains("/rtp"));
                assertNull(atlas.exploreHud(player),"No exploration row while still travelling");
                // Entering the sector removes all guidance at once and starts the 30% exploration.
                position.set(new double[]{4*Sectors.SIZE+5,64});timer.get().run();
                assertNull(atlas.target(player),"The reached target is no longer shown as a destination");
                verify(hub,atLeastOnce()).waypoint(playerId,null);
                String hud=atlas.exploreHud(player);assertNotNull(hud);assertTrue(hud.contains("30%"));assertTrue(hud.contains(WorldMapBounds.label(4,0)));
                verify(player,atLeastOnce()).showTitle(any(net.kyori.adventure.title.Title.class));
                // Walking out does not bring the waypoint back; only the actionbar asks to return.
                clearInvocations(hub);position.set(new double[]{4*Sectors.SIZE-20,64});timer.get().run();
                verify(hub,never()).waypoint(eq(playerId),notNull());assertTrue(atlas.exploreHud(player).contains("Wróć"));
                // The sector reached 30% and was saved: completion, nothing more is shown and nothing restarts.
                position.set(new double[]{4*Sectors.SIZE+5,64});atlas.remembered(playerId,new ExplorationService.Sector(worldId,4,0));
                assertNull(atlas.exploreHud(player));timer.get().run();assertNull(atlas.target(player));
                verify(hub,never()).waypoint(eq(playerId),notNull());
                atlas.setDestination(player,5,0);assertNotNull(atlas.target(player));
                atlas.clearDestination(player);assertNull(atlas.target(player));verify(hub,atLeast(1)).waypoint(playerId,null);
            }
        }
    }
    private static String plain(BossBar bar){return PlainTextComponentSerializer.plainText().serialize(bar.name());}
    /** A mock answers 0 for the share of a sector that has to be seen; the real service starts at 30. */
    private static ExplorationService exploration(){
        var service=mock(ExplorationService.class);when(service.targetPercent(any())).thenReturn(30);return service;
    }
}
