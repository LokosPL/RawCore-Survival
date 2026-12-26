package pl.lokos.core.border;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.manager.BossBarHub;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The real GUI click handler and atlas state machine; Bukkit/world I/O remains mocked. */
class BorderMapNavigationFlowTest {
    @Test void cancelledLeftAndRightGuiClicksWithHeldItemPinAtSpawnThenGuideApproachAndArriveInSurvival(){
        // Real flow: GUI click -> pin -> waiting bar at spawn -> guidance in Survival -> approach -> arrival title.
        for(ClickType click:List.of(ClickType.LEFT,ClickType.RIGHT))for(boolean heldItem:new boolean[]{false,true}){
            UUID playerId=UUID.randomUUID(),worldId=UUID.randomUUID();
            JavaPlugin plugin=mock(JavaPlugin.class);when(plugin.isEnabled()).thenReturn(true);
            BukkitScheduler scheduler=mock(BukkitScheduler.class);
            List<Runnable> timers=new ArrayList<>();ArrayDeque<Runnable> queued=new ArrayDeque<>();
            when(scheduler.runTaskTimer(eq(plugin),any(Runnable.class),anyLong(),anyLong()))
                    .thenAnswer(call->{timers.add(call.getArgument(1));return mock(BukkitTask.class);});
            when(scheduler.runTask(eq(plugin),any(Runnable.class)))
                    .thenAnswer(call->{queued.add(call.getArgument(1));return mock(BukkitTask.class);});
            World survival=mock(World.class),spawn=mock(World.class);
            when(survival.getUID()).thenReturn(worldId);when(survival.getPlayers()).thenReturn(List.of());
            when(spawn.getUID()).thenReturn(UUID.randomUUID());
            WorldBorder bounds=mock(WorldBorder.class);when(bounds.getSize()).thenReturn(30_000d);
            when(bounds.getCenter()).thenReturn(new Location(survival,0,64,0));when(survival.getWorldBorder()).thenReturn(bounds);
            BorderManager border=mock(BorderManager.class);when(border.ready()).thenReturn(true);
            when(border.config()).thenReturn(new BorderManager.Settings());
            when(border.state()).thenReturn(new BorderState().started(worldId,0,0,30_000,1));
            DatabaseExecutor database=mock(DatabaseExecutor.class);
            when(database.background(anyString(),any())).thenReturn(new CompletableFuture<>());
            Player player=mock(Player.class);when(player.getUniqueId()).thenReturn(playerId);when(player.isOnline()).thenReturn(true);
            // Stand at block centres: guide() targets the nearest centre inside the sector, then rounds up.
            AtomicReference<World> currentWorld=new AtomicReference<>(spawn);double[] x={.5};
            when(player.getWorld()).thenAnswer(call->currentWorld.get());when(player.getX()).thenAnswer(call->x[0]);
            when(player.getY()).thenReturn(64d);when(player.getZ()).thenReturn(.5d);
            when(player.getLocation()).thenAnswer(call->new Location(currentWorld.get(),x[0],64,.5));
            when(player.getEyeLocation()).thenAnswer(call->new Location(currentWorld.get(),x[0],65.6,.5));
            Inventory inventory=mock(Inventory.class),viewWrapper=mock(Inventory.class);
            AtomicReference<InventoryHolder> holder=new AtomicReference<>();
            when(inventory.getHolder()).thenAnswer(call->holder.get());when(viewWrapper.getHolder()).thenAnswer(call->holder.get());
            InventoryView view=mock(InventoryView.class);when(view.getTopInventory()).thenReturn(heldItem?viewWrapper:inventory);
            ItemStack held=mock(ItemStack.class);when(held.getType()).thenReturn(heldItem?Material.STONE:Material.AIR);
            when(view.getPlayer()).thenReturn(player);when(view.getCursor()).thenReturn(held);
            when(player.getOpenInventory()).thenReturn(view);
            BossBarHub hub=mock(BossBarHub.class);
            ItemStack icon=mock(ItemStack.class);when(icon.getItemMeta()).thenReturn(mock(ItemMeta.class));
            try(var bukkit=mockStatic(Bukkit.class);var theme=mockStatic(GuiTheme.class);var style=mockStatic(ProfileGuiStyle.class)){
                bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
                bukkit.when(()->Bukkit.getWorld(worldId)).thenReturn(survival);
                bukkit.when(()->Bukkit.getPlayer(playerId)).thenReturn(player);
                bukkit.when(()->Bukkit.getOnlinePlayers()).thenReturn(List.of(player));
                bukkit.when(()->Bukkit.createInventory(any(InventoryHolder.class),eq(54),any(Component.class)))
                        .thenAnswer(call->{holder.set(call.getArgument(0));return inventory;});
                theme.when(()->GuiTheme.title(anyString())).thenAnswer(call->call.getArgument(0));
                theme.when(()->GuiTheme.border(any(Material.class))).thenReturn(icon);
                theme.when(()->GuiTheme.button(any(Material.class),anyString(),any(String[].class))).thenReturn(icon);
                theme.when(()->GuiTheme.action(any(Material.class),anyString(),any(String[].class))).thenReturn(icon);
                try(WorldAtlasService atlas=new WorldAtlasService(plugin,border,exploration(),database,id->true)){
                    atlas.setBossBars(hub);BorderMapMenu menu=new BorderMapMenu(plugin,border);menu.setAtlas(atlas);menu.open(player);
                    // The event sees a separate Inventory wrapper with the same holder, like a server view may provide.
                    InventoryClickEvent event=new InventoryClickEvent(view,InventoryType.SlotType.CONTAINER,33,click,InventoryAction.NOTHING);
                    event.setCancelled(true);menu.click(event);assertTrue(event.isCancelled());assertNull(atlas.target(player));
                    queued.removeFirst().run();
                    assertEquals(new WorldAtlasService.Target(worldId,2,0),atlas.target(player));verify(player).closeInventory();
                    BossBar waiting=lastBar(hub,playerId);assertTrue(plain(waiting).contains("/rtp"));
                    currentWorld.set(survival);atlas.changedWorld(new PlayerChangedWorldEvent(player,spawn));
                    BossBar running=lastBar(hub,playerId);assertTrue(plain(running).contains("512 bloków"));
                    assertTrue(plain(running).contains(WorldMapBounds.label(2,0)));assertFalse(plain(running).contains("/rtp"));
                    x[0]=340.5;timers.getFirst().run();timers.getFirst().run();
                    assertTrue(plain(running).contains("172 bloków"));
                    x[0]=520.5;timers.getFirst().run();timers.getFirst().run();
                    ArgumentCaptor<Title> titles=ArgumentCaptor.forClass(Title.class);verify(player,times(2)).showTitle(titles.capture());
                    assertEquals(List.of("Cel jest blisko","Gratulacje!"),titles.getAllValues().stream()
                            .map(t->PlainTextComponentSerializer.plainText().serialize(t.title())).toList());
                    assertTrue(PlainTextComponentSerializer.plainText().serialize(titles.getValue().subtitle()).contains("Odnalazłeś sektor X 640, Z 128"));
                    // Arrival ends the guidance for good: no target, no bossbar, the 30% row takes over.
                    assertNull(atlas.target(player));verify(hub,atLeastOnce()).waypoint(playerId,null);
                    assertTrue(atlas.exploreHud(player).contains("30%"));
                }
            }
        }
    }

    @Test void guiDoesNotAdvertiseSpawnSectorsWhileSurvivalWorldIsUnavailable(){
        JavaPlugin plugin=mock(JavaPlugin.class);Player player=mock(Player.class);UUID id=UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);when(player.getLocation()).thenReturn(new Location(mock(World.class),10,64,10));
        WorldAtlasService atlas=mock(WorldAtlasService.class);when(atlas.allowed(player)).thenReturn(true);
        Inventory inventory=mock(Inventory.class);ItemStack icon=mock(ItemStack.class);
        try(var bukkit=mockStatic(Bukkit.class);var theme=mockStatic(GuiTheme.class);var style=mockStatic(ProfileGuiStyle.class)){
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            bukkit.when(()->Bukkit.getPlayer(id)).thenReturn(player);
            bukkit.when(()->Bukkit.createInventory(any(InventoryHolder.class),eq(54),any(Component.class))).thenReturn(inventory);
            theme.when(()->GuiTheme.title(anyString())).thenAnswer(call->call.getArgument(0));
            theme.when(()->GuiTheme.border(any(Material.class))).thenReturn(icon);
            theme.when(()->GuiTheme.button(any(Material.class),anyString(),any(String[].class))).thenReturn(icon);
            theme.when(()->GuiTheme.action(any(Material.class),anyString(),any(String[].class))).thenReturn(icon);
            BorderMapMenu menu=new BorderMapMenu(plugin,mock(BorderManager.class));menu.setAtlas(atlas);menu.open(player);
            theme.verify(()->GuiTheme.button(eq(Material.CLOCK),eq("Mapa Survivalu się wczytuje"),any(String[].class)));
            verify(atlas,never()).setDestination(any(),anyInt(),anyInt());
        }
    }

    private static BossBar lastBar(BossBarHub hub,UUID player){
        ArgumentCaptor<BossBar> bars=ArgumentCaptor.forClass(BossBar.class);verify(hub,atLeastOnce()).waypoint(eq(player),bars.capture());
        return bars.getAllValues().stream().filter(Objects::nonNull).reduce((a,b)->b).orElseThrow();
    }
    private static String plain(BossBar bar){return PlainTextComponentSerializer.plainText().serialize(bar.name());}
    /** A mock answers 0 for the share of a sector that has to be seen; the real service starts at 30. */
    private static ExplorationService exploration(){
        var service=mock(ExplorationService.class);when(service.targetPercent(any())).thenReturn(30);return service;
    }
}
