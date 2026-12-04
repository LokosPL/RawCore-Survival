package pl.lokos.core.border;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import pl.lokos.core.npc.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Exercises the production board timer and registered click listener, not just projection helpers. */
class NpcMapBoardFlowTest {
    @Test void waitsForClientChunksThenShowsNineMapsInFrontOfTheCliffAndAcceptsAirClicks(){
        try(var f=new Fixture()){
            f.tick();assertTrue(f.packets.isEmpty(),"Server-loaded chunks alone must not trigger entity spawn");
            f.chunksSent.set(true);f.tick();
            var frames=f.packets.stream().filter(WrapperPlayServerSpawnEntity.class::isInstance)
                    .map(WrapperPlayServerSpawnEntity.class::cast).toList();
            assertEquals(9,frames.size());
            for(var frame:frames)assertEquals(4.5,frame.getPosition().getZ(),"The 3x3 board must clear the rock wall");
            assertEquals(9,f.packets.stream().filter(WrapperPlayServerMapData.class::isInstance).count());
            for(int i=0;i<9;i++){
                assertEquals(i%3-.5,frames.get(i).getPosition().getX());
                assertEquals(70.5-i/3,frames.get(i).getPosition().getY());
            }
            f.aimAtBoard();
            var air=new PlayerInteractEvent(f.player,Action.LEFT_CLICK_AIR,null,null,null,EquipmentSlot.HAND);
            air.setCancelled(true); // Bukkit marks vanilla no-op air clicks cancelled.
            f.board.click(air);assertTrue(air.isCancelled());
            // A click only opens /mapa on the pointed sector; nothing is pinned from the board itself.
            assertEquals(List.of("192,192"),f.picks);verify(f.atlas,never()).select(any(),anyInt(),anyInt());
            verify(f.atlas,never()).setDestination(any(),anyInt(),anyInt());
            f.board.click(new PlayerInteractEvent(f.player,Action.RIGHT_CLICK_AIR,null,null,null,EquipmentSlot.HAND));
            assertEquals(1,f.picks.size(),"A double event from one physical click must open the picker once");
            var block=new PlayerInteractEvent(f.player,Action.LEFT_CLICK_BLOCK,null,mock(Block.class),org.bukkit.block.BlockFace.UP,EquipmentSlot.HAND);
            f.board.click(block);assertFalse(block.isCancelled(),"Mining near the NPC never opens the picker");
        }
    }

    @Test void packetClicksArePrivateAndDeferredToTheMainThreadAndClientReloadRecreatesTheBoard(){
        try(var f=new Fixture()){
            f.chunksSent.set(true);f.tick();f.aimAtBoard();
            int entity=f.packets.stream().filter(WrapperPlayServerSpawnEntity.class::isInstance)
                    .map(WrapperPlayServerSpawnEntity.class::cast).findFirst().orElseThrow().getEntityId();
            assertTrue(f.board.ownsPacketEntity(f.player.getUniqueId(),entity));
            assertFalse(f.board.ownsPacketEntity(UUID.randomUUID(),entity));
            var event=mock(PacketReceiveEvent.class);when(event.getUser()).thenReturn(f.user);
            when(event.getPacketType()).thenReturn(PacketType.Play.Client.INTERACT_ENTITY);
            try(var wrappers=mockConstruction(WrapperPlayClientInteractEntity.class,(packet,context)->{
                when(packet.getEntityId()).thenReturn(entity);when(packet.getHand()).thenReturn(InteractionHand.MAIN_HAND);
            })){
                f.listener.get().onPacketReceive(event);verify(event).setCancelled(true);
                assertTrue(f.picks.isEmpty());
                assertEquals(1,f.mainTasks.size());f.mainTasks.removeFirst().run();
                assertEquals(List.of("192,192"),f.picks);
            }
            var foreign=mock(PacketReceiveEvent.class);when(foreign.getUser()).thenReturn(f.user);
            when(foreign.getPacketType()).thenReturn(PacketType.Play.Client.INTERACT_ENTITY);
            try(var wrappers=mockConstruction(WrapperPlayClientInteractEntity.class,(packet,context)->{
                when(packet.getEntityId()).thenReturn(987654321);when(packet.getHand()).thenReturn(InteractionHand.MAIN_HAND);
            })){
                f.listener.get().onPacketReceive(foreign);verify(foreign,never()).setCancelled(anyBoolean());assertTrue(f.mainTasks.isEmpty());
            }
            f.packets.clear();f.board.clientLoaded(new PlayerClientLoadedWorldEvent(f.player,false));f.tick();
            assertEquals(1,f.packets.stream().filter(WrapperPlayServerDestroyEntities.class::isInstance).count());
            assertEquals(9,f.packets.stream().filter(WrapperPlayServerSpawnEntity.class::isInstance).count());
            f.packets.clear();var chunk=mock(Chunk.class);when(chunk.getX()).thenReturn(0);when(chunk.getZ()).thenReturn(0);
            f.board.clientChunkUnloaded(new PlayerChunkUnloadEvent(chunk,f.player));f.chunksSent.set(false);f.tick();
            assertFalse(f.board.ownsPacketEntity(f.player.getUniqueId(),entity));
            assertEquals(1,f.packets.stream().filter(WrapperPlayServerDestroyEntities.class::isInstance).count());
            assertEquals(0,f.packets.stream().filter(WrapperPlayServerSpawnEntity.class::isInstance).count());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final PacketEventsAPI<?> previous=PacketEvents.getAPI();
        final MockedStatic<Bukkit> bukkit=mockStatic(Bukkit.class);
        final MockedStatic<SpigotReflectionUtil> ids;
        final JavaPlugin plugin=mock(JavaPlugin.class);
        final WorldAtlasService atlas=mock(WorldAtlasService.class);
        final NpcService npcs=mock(NpcService.class);
        final World spawn=mock(World.class),survival=mock(World.class);
        final Player player=mock(Player.class);final User user=mock(User.class);
        final AtomicBoolean chunksSent=new AtomicBoolean();
        final AtomicReference<Runnable> timer=new AtomicReference<>();
        final AtomicReference<PacketListenerAbstract> listener=new AtomicReference<>();
        final ArrayDeque<Runnable> mainTasks=new ArrayDeque<>();
        final List<PacketWrapper<?>> packets=new ArrayList<>();
        final AtomicReference<Location> eye=new AtomicReference<>(new Location(spawn,.5,65.62,8.5));
        final NpcMapBoard board;
        final List<String> picks=new ArrayList<>();
        Fixture(){
            // PacketEvents determines its CraftBukkit package during class initialization.
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));ids=mockStatic(SpigotReflectionUtil.class);
            UUID playerId=UUID.randomUUID(),spawnId=UUID.randomUUID();
            var scheduler=mock(BukkitScheduler.class);bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            when(scheduler.runTaskTimer(eq(plugin),any(Runnable.class),anyLong(),anyLong())).thenAnswer(c->{timer.set(c.getArgument(1));return mock(BukkitTask.class);});
            when(scheduler.runTask(eq(plugin),any(Runnable.class))).thenAnswer(c->{mainTasks.add(c.getArgument(1));return mock(BukkitTask.class);});
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(spawn,survival));
            bukkit.when(()->Bukkit.getWorld(spawnId)).thenReturn(spawn);
            bukkit.when(()->Bukkit.getPlayer(playerId)).thenReturn(player);
            when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
            when(spawn.getUID()).thenReturn(spawnId);when(survival.getUID()).thenReturn(UUID.randomUUID());
            when(spawn.getEntities()).thenReturn(List.of());when(survival.getEntities()).thenReturn(List.of());
            when(spawn.getPlayers()).thenReturn(List.of(player));when(spawn.getMinHeight()).thenReturn(-64);when(spawn.getMaxHeight()).thenReturn(320);
            when(spawn.isChunkLoaded(anyInt(),anyInt())).thenReturn(true);
            var empty=mock(Block.class);when(empty.isPassable()).thenReturn(true);var rock=mock(Block.class);
            // A tall cliff/overhang occupies the original and first three candidate planes.
            when(spawn.getBlockAt(anyInt(),anyInt(),anyInt())).thenAnswer(c->(int)c.getArgument(2)<4?rock:empty);
            when(survival.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
            AtomicInteger mapId=new AtomicInteger(200);
            bukkit.when(()->Bukkit.createMap(survival)).thenAnswer(c->{var map=mock(MapView.class);when(map.getId()).thenReturn(mapId.getAndIncrement());when(map.getRenderers()).thenReturn(List.of());return map;});
            AtomicInteger entityId=new AtomicInteger(100);
            ids.when(()->SpigotReflectionUtil.generateEntityId(spawn)).thenAnswer(c->entityId.getAndIncrement());
            when(player.getUniqueId()).thenReturn(playerId);when(player.isOnline()).thenReturn(true);when(player.getWorld()).thenReturn(spawn);
            when(player.getLocation()).thenAnswer(c->new Location(spawn,.5,64,8.5));when(player.getEyeLocation()).thenAnswer(c->eye.get().clone());
            when(player.isChunkSent(anyLong())).thenAnswer(c->chunksSent.get());
            var caption=mock(TextDisplay.class);when(caption.isValid()).thenReturn(true);when(caption.text()).thenReturn(Component.empty());
            when(spawn.spawn(any(Location.class),eq(TextDisplay.class),any(Consumer.class))).thenReturn(caption);
            when(atlas.world()).thenReturn(survival);when(atlas.allowed(player)).thenReturn(true);when(atlas.subtitle(player)).thenReturn("Atlas");
            // The board waits (max. 3 s) for the painted atlas; here the private map is ready at once.
            when(atlas.pixels(player)).thenReturn(new byte[128*128*9]);
            var npc=new NpcDefinition(UUID.randomUUID(),NpcKind.MAPA,spawnId,.5,64,.5,0,0,"LokosPL");
            when(npcs.ready()).thenReturn(true);when(npcs.list()).thenReturn(List.of(npc));when(npcs.get(npc.id())).thenReturn(npc);when(npcs.isSpawned(npc.id())).thenReturn(true);
            var api=mock(PacketEventsAPI.class);var server=mock(ServerManager.class);when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
            when(api.getServerManager()).thenReturn(server);when(api.getSettings()).thenReturn(new PacketEventsSettings());when(api.getLogManager()).thenReturn(mock(LogManager.class));
            when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
            var manager=mock(PlayerManager.class);when(api.getPlayerManager()).thenReturn(manager);when(manager.getUser(player)).thenReturn(user);
            when(user.getUUID()).thenReturn(playerId);when(user.getClientVersion()).thenReturn(ClientVersion.V_26_3);
            doAnswer(c->{packets.add(c.getArgument(1));return null;}).when(manager).sendPacket(eq(player),any(PacketWrapper.class));
            var events=mock(EventManager.class);when(api.getEventManager()).thenReturn(events);
            when(events.registerListener(any(PacketListenerCommon.class))).thenAnswer(c->{listener.set((PacketListenerAbstract)c.getArgument(0));return c.getArgument(0);});
            PacketEvents.setAPI(api);board=new NpcMapBoard(plugin,npcs,atlas,p->{});
            board.setPicker((p,x,y)->picks.add(x+","+y));
        }
        void tick(){timer.get().run();}
        // Aim inside pixel 192,192, clear of a seam despite Location's float pitch/yaw rounding.
        void aimAtBoard(){var at=eye.get();at.setDirection(new org.bukkit.util.Vector(1d/256,69.5-1d/256-at.getY(),4.5-.46875-at.getZ()));}
        @Override public void close(){try{board.close();}finally{PacketEvents.setAPI(previous);ids.close();bukkit.close();}}
    }
}
