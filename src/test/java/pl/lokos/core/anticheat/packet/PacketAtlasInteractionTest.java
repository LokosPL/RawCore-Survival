package pl.lokos.core.anticheat.packet;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import pl.lokos.core.anticheat.AntiCheatManager;
import pl.lokos.core.database.DatabaseExecutor;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PacketAtlasInteractionTest {
    @Test void privateMapClicksNeverBecomeKillAuraEvidenceWhileOtherTargetsKeepCombatChecks()throws Exception{
        try(var bukkit=mockStatic(Bukkit.class)){
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            // Before 26.1 attacks use INTERACT_ENTITY; 26.1+ has a separate ATTACK packet.
            for(var type:List.of(PacketType.Play.Client.INTERACT_ENTITY,PacketType.Play.Client.ATTACK)){
                var engine=new PacketFlyEngine(mock(JavaPlugin.class));
                set(engine,"settings",new PacketAcSettings(mock(DatabaseExecutor.class)));
                set(engine,"moderation",mock(AntiCheatManager.class));
                UUID viewer=UUID.randomUUID(),otherViewer=UUID.randomUUID();
                var own=ready();var other=ready();
                @SuppressWarnings("unchecked") var sessions=(Map<UUID,PacketPlayerData>)get(engine,"data");
                sessions.put(viewer,own);sessions.put(otherViewer,other);
                engine.setPrivateUiEntity((player,entity)->viewer.equals(player)&&(entity==100||entity==101));
                var user=mock(User.class);when(user.getUUID()).thenReturn(viewer);
                var event=mock(PacketReceiveEvent.class);when(event.getUser()).thenReturn(user);when(event.getPacketType()).thenReturn(type);
                var entity=new AtomicInteger(100);
                try(var attacks=mockConstruction(WrapperPlayClientAttack.class,(packet,context)->when(packet.getEntityId()).thenAnswer(c->entity.get()));
                    var interactions=mockConstruction(WrapperPlayClientInteractEntity.class,(packet,context)->{
                        when(packet.getEntityId()).thenAnswer(c->entity.get());
                        when(packet.getAction()).thenReturn(WrapperPlayClientInteractEntity.InteractAction.ATTACK);
                    })){
                    engine.onPacketReceive(event);entity.set(101);engine.onPacketReceive(event);
                    assertFalse(own.killAura.duplicateAttack());assertEquals(0,own.killAura.vl());
                    entity.set(300);engine.onPacketReceive(event);
                    assertFalse(own.killAura.duplicateAttack(),"Private UI clicks must not establish the first combat target");
                    entity.set(301);engine.onPacketReceive(event);
                    assertTrue(own.killAura.duplicateAttack());assertEquals(2,own.killAura.vl());
                    when(user.getUUID()).thenReturn(otherViewer);
                    entity.set(100);engine.onPacketReceive(event);entity.set(101);engine.onPacketReceive(event);
                    assertTrue(other.killAura.duplicateAttack(),"Someone else's frame IDs do not grant an anticheat exemption");
                }
            }
        }
    }
    private static PacketPlayerData ready(){
        var state=new PacketPlayerData();
        var combat=new PacketPlayerData.CombatFrame(true,0,65,0,3,false,false,false,List.of());
        state.world=new PacketPlayerData.WorldFrame(50,0,40,20,false,false,false,false,0,false,false,
                0,64,0,true,true,PacketPlayerData.MotionFrame.UNREADY,combat);
        state.pendingPing=1;state.acknowledge(1);return state;
    }
    private static Object get(Object target,String name)throws Exception{
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(target);
    }
    private static void set(Object target,String name,Object value)throws Exception{
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);
    }
}
