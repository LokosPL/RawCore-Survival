package pl.lokos.core.border;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import org.junit.jupiter.api.*;
import io.netty.buffer.Unpooled;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NpcMapPacketSceneTest {
    private static PacketEventsAPI<?> previousApi;
    private static final int[] ENTITIES={100,101,102,103,104,105,106,107,108};
    private static final int[] MAPS={200,201,202,203,204,205,206,207,208};
    private static final List<ClientVersion> CLIENTS=List.of(ClientVersion.V_1_21_6,ClientVersion.V_1_21_7,
            ClientVersion.V_1_21_9,ClientVersion.V_1_21_11,ClientVersion.V_26_1,ClientVersion.V_26_2,ClientVersion.V_26_3,ClientVersion.V_26_4);
    @BeforeAll static void api(){
        previousApi=PacketEvents.getAPI();
        var api=mock(PacketEventsAPI.class);var server=mock(ServerManager.class);
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());PacketEvents.setAPI(api);
    }
    @AfterAll static void restore(){PacketEvents.setAPI(previousApi);}
    private static NpcMapPacketScene scene(List<PacketWrapper<?>> out,ClientVersion version,NpcMapProjection.Facing face){
        return new NpcMapPacketScene(out::add,ENTITIES,MAPS,version,.5,70.5,.5,face);
    }

    @Test void sendsNineInvisibleVanillaFramesWithCorrectMapComponentsForSupportedEndpoints(){
        assertEquals(List.of(771,772,773,774,775,776,777,778),CLIENTS.stream().map(ClientVersion::getProtocolVersion).toList());
        for(var version:CLIENTS){
            List<PacketWrapper<?>> out=new ArrayList<>();var scene=scene(out,version,new NpcMapProjection.Facing(0,1));
            scene.pixels(null,(byte)23);assertEquals(27,out.size());
            for(int i=0;i<9;i++){
                var spawn=assertInstanceOf(WrapperPlayServerSpawnEntity.class,out.get(i*2));
                assertEquals(ENTITIES[i],spawn.getEntityId());assertEquals(EntityTypes.GLOW_ITEM_FRAME,spawn.getEntityType());
                assertEquals(3,spawn.getData());assertEquals(.5+i%3-1,spawn.getPosition().getX());
                assertEquals(71.5-i/3,spawn.getPosition().getY());
                var metadata=assertInstanceOf(WrapperPlayServerEntityMetadata.class,out.get(i*2+1));
                assertEquals((byte)0x20,metadata.getEntityMetadata().get(0).getValue());
                assertEquals(4,metadata.getEntityMetadata().size());
                var facing=metadata.getEntityMetadata().stream().filter(e->e.getIndex()==8).findFirst().orElseThrow();
                assertEquals(EntityDataTypes.BLOCK_FACE,facing.getType());assertEquals(BlockFace.SOUTH,facing.getValue());
                var content=metadata.getEntityMetadata().stream().filter(e->e.getIndex()==9).findFirst().orElseThrow();
                assertEquals(EntityDataTypes.ITEMSTACK,content.getType());
                var rotation=metadata.getEntityMetadata().stream().filter(e->e.getIndex()==10).findFirst().orElseThrow();
                assertEquals(EntityDataTypes.INT,rotation.getType());assertEquals(0,rotation.getValue());
                var item=assertInstanceOf(ItemStack.class,content.getValue());
                assertEquals(ItemTypes.FILLED_MAP,item.getType());assertEquals(MAPS[i],item.getComponent(ComponentTypes.MAP_ID).orElseThrow());
                var map=assertInstanceOf(WrapperPlayServerMapData.class,out.get(18+i));
                assertEquals(MAPS[i],map.getMapId());assertTrue(map.isLocked());assertFalse(map.isTrackingPosition());
                assertTrue(map.getDecorations().isEmpty());assertEquals(128,map.getColumns());assertEquals(128,map.getRows());
                assertEquals(16384,map.getData().length);for(byte b:map.getData())assertEquals(23,b);
            }
        }
    }
    @Test void cardinalFramesPreserveLeftToRightOrderAndClientDirection(){
        for(var face:List.of(new NpcMapProjection.Facing(0,1),new NpcMapProjection.Facing(0,-1),
                new NpcMapProjection.Facing(1,0),new NpcMapProjection.Facing(-1,0))){
            List<PacketWrapper<?>> out=new ArrayList<>();scene(out,ClientVersion.V_26_3,face);
            for(int i=0;i<9;i++){
                var spawn=(WrapperPlayServerSpawnEntity)out.get(i*2);
                assertEquals(face.protocolDirection(),spawn.getData());
                assertEquals(.5+face.z()*(i%3-1),spawn.getPosition().getX());
                assertEquals(.5-face.x()*(i%3-1),spawn.getPosition().getZ());
                var metadata=(WrapperPlayServerEntityMetadata)out.get(i*2+1);
                assertEquals(BlockFace.getBlockFaceByValue(face.protocolDirection()),metadata.getEntityMetadata()
                        .stream().filter(e->e.getIndex()==8).findFirst().orElseThrow().getValue());
            }
            assertEquals(face,NpcMapProjection.Facing.towards(face.x()*10,face.z()*10));
        }
    }
    @Test void onlyTheCurrentScenesEntityIdsCanReceiveClicks(){
        List<PacketWrapper<?>> out=new ArrayList<>();var scene=scene(out,ClientVersion.V_26_3,new NpcMapProjection.Facing(0,1));
        assertEquals(9,scene.entityIds().size());
        for(int id:ENTITIES)assertTrue(scene.ownsEntity(id));
        assertFalse(scene.ownsEntity(999));scene.close();
        assertTrue(scene.entityIds().isEmpty());for(int id:ENTITIES)assertFalse(scene.ownsEntity(id));
    }
    @Test void atlasSeamsAndOnePixelUpdatesUseTheCorrectTileAndRectangle(){
        List<PacketWrapper<?>> out=new ArrayList<>();var scene=scene(out,ClientVersion.V_26_3,new NpcMapProjection.Facing(0,1));
        byte[] atlas=new byte[384*384];
        for(int y=0;y<384;y++)for(int x=0;x<384;x++)atlas[y*384+x]=(byte)(y/128*3+x/128+10);
        scene.pixels(atlas,(byte)0);
        for(int tile=0;tile<9;tile++)for(byte b:((WrapperPlayServerMapData)out.get(18+tile)).getData())assertEquals(tile+10,b);
        out.clear();scene.pixels(atlas,(byte)0);assertTrue(out.isEmpty());
        atlas[256*384+128]=99;scene.pixels(atlas,(byte)0);assertEquals(1,out.size());
        var delta=(WrapperPlayServerMapData)out.getFirst();assertEquals(MAPS[7],delta.getMapId());
        assertEquals(0,delta.getX());assertEquals(0,delta.getZ());assertEquals(1,delta.getRows());assertEquals(1,delta.getColumns());
        assertArrayEquals(new byte[]{99},delta.getData());
    }
    @Test void recipientsHaveIndependentMasksAndClosingCannotSendMorePixels(){
        List<PacketWrapper<?>> a=new ArrayList<>(),b=new ArrayList<>();
        var first=scene(a,ClientVersion.V_26_3,new NpcMapProjection.Facing(0,1));
        var second=scene(b,ClientVersion.V_26_3,new NpcMapProjection.Facing(0,1));
        byte[] known=new byte[384*384];Arrays.fill(known,(byte)90);
        first.pixels(known,(byte)23);second.pixels(null,(byte)23);
        assertEquals(90,((WrapperPlayServerMapData)a.get(18)).getData()[0]);
        assertEquals(23,((WrapperPlayServerMapData)b.get(18)).getData()[0]);
        a.clear();first.close();first.close();first.pixels(known,(byte)23);
        assertEquals(1,a.size());assertArrayEquals(ENTITIES,((WrapperPlayServerDestroyEntities)a.getFirst()).getEntityIds());
        b.clear();second.pixels(null,(byte)23);assertTrue(b.isEmpty());
    }
    @Test void packetsActuallyEncodeAndDecodeMapItemsAndPixelsAcrossClientProtocols(){
        for(var version:CLIENTS){
            List<PacketWrapper<?>> out=new ArrayList<>();var scene=scene(out,version,new NpcMapProjection.Facing(0,1));
            scene.pixels(null,(byte)23);
            for(int tile=0;tile<9;tile++){
                var spawn=(WrapperPlayServerSpawnEntity)out.get(tile*2);
                var buffer=Unpooled.buffer();
                try{
                    spawn.setServerVersion(version.toServerVersion());spawn.setClientVersion(version);spawn.setBuffer(buffer);spawn.write();
                    var decoded=new WrapperPlayServerSpawnEntity(0,Optional.of(UUID.randomUUID()),EntityTypes.ITEM_FRAME,
                            new com.github.retrooper.packetevents.util.Vector3d(0,0,0),0,0,0,0,Optional.empty());
                    decoded.setServerVersion(version.toServerVersion());decoded.setClientVersion(version);decoded.setBuffer(buffer);decoded.read();
                    assertEquals(ENTITIES[tile],decoded.getEntityId());assertEquals(EntityTypes.GLOW_ITEM_FRAME,decoded.getEntityType());
                    assertEquals(3,decoded.getData());assertEquals(spawn.getPosition(),decoded.getPosition());assertFalse(buffer.isReadable());
                }finally{buffer.release();}
                var metadata=(WrapperPlayServerEntityMetadata)out.get(tile*2+1);
                buffer=Unpooled.buffer();
                try{
                    metadata.setServerVersion(version.toServerVersion());metadata.setClientVersion(version);metadata.setBuffer(buffer);metadata.write();
                    var decoded=new WrapperPlayServerEntityMetadata(0,List.of());
                    decoded.setServerVersion(version.toServerVersion());decoded.setClientVersion(version);decoded.setBuffer(buffer);decoded.read();
                    assertEquals(ENTITIES[tile],decoded.getEntityId());
                    assertEquals(BlockFace.SOUTH,decoded.getEntityMetadata().stream().filter(e->e.getIndex()==8).findFirst().orElseThrow().getValue());
                    var item=(ItemStack)decoded.getEntityMetadata().stream().filter(e->e.getIndex()==9).findFirst().orElseThrow().getValue();
                    assertEquals(MAPS[tile],item.getComponent(ComponentTypes.MAP_ID).orElseThrow());assertFalse(buffer.isReadable());
                }finally{buffer.release();}
                var map=(WrapperPlayServerMapData)out.get(18+tile);buffer=Unpooled.buffer();
                try{
                    map.setServerVersion(version.toServerVersion());map.setClientVersion(version);map.setBuffer(buffer);map.write();
                    var decoded=new WrapperPlayServerMapData(0,(byte)0,List.of());
                    decoded.setServerVersion(version.toServerVersion());decoded.setClientVersion(version);decoded.setBuffer(buffer);decoded.read();
                    assertEquals(MAPS[tile],decoded.getMapId());assertTrue(decoded.getDecorations().isEmpty());
                    assertArrayEquals(map.getData(),decoded.getData());assertFalse(buffer.isReadable());
                }finally{buffer.release();}
            }
        }
    }
}
