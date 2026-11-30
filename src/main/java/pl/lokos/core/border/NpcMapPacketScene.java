package pl.lokos.core.border;

import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import java.util.*;
import java.util.function.Consumer;

/** One recipient's nine vanilla maps. No server entities, support blocks or shared pixel cache. */
final class NpcMapPacketScene implements AutoCloseable {
    private final Consumer<PacketWrapper<?>> send;
    private final int[] entities,maps;
    private final byte[][] previous=new byte[9][];
    private boolean closed;

    NpcMapPacketScene(Consumer<PacketWrapper<?>> send,int[] entities,int[] maps,
                      ClientVersion version,double x,double y,double z,NpcMapProjection.Facing face){
        if(entities.length!=9||maps.length!=9||Arrays.stream(entities).distinct().count()!=9
                ||Arrays.stream(maps).distinct().count()!=9)throw new IllegalArgumentException("Nine distinct map/entity IDs required");
        this.send=Objects.requireNonNull(send);this.entities=entities.clone();this.maps=maps.clone();
        try{
            for(int tile=0;tile<9;tile++){
                int right=tile%3-1,up=1-tile/3;
                var position=new Vector3d(x+face.z()*right,y+up,z-face.x()*right);
                send.accept(new WrapperPlayServerSpawnEntity(entities[tile],Optional.of(UUID.randomUUID()),
                        EntityTypes.GLOW_ITEM_FRAME,position,0,0,0,face.protocolDirection(),Optional.empty()));
                var item=ItemStack.builder().type(ItemTypes.FILLED_MAP).amount(1).version(version)
                        .component(ComponentTypes.MAP_ID,maps[tile]).build();
                send.accept(new WrapperPlayServerEntityMetadata(entities[tile],List.of(
                        new EntityData<>(0,EntityDataTypes.BYTE,(byte)0x20),
                        // Since 1.21.6 HangingEntity owns index 8 (direction).
                        // ItemFrame's item and rotation follow at 9 and 10. Writing the
                        // pre-1.21.6 layout silently leaves an invisible, empty frame.
                        new EntityData<>(8,EntityDataTypes.BLOCK_FACE,BlockFace.getBlockFaceByValue(face.protocolDirection())),
                        new EntityData<>(9,EntityDataTypes.ITEMSTACK,item),
                        new EntityData<>(10,EntityDataTypes.INT,0))));
            }
        }catch(RuntimeException error){close();throw error;}
    }

    boolean ownsEntity(int entity){
        if(closed)return false;
        for(int id:entities)if(id==entity)return true;
        return false;
    }

    Set<Integer> entityIds(){
        if(closed)return Set.of();
        Set<Integer> ids=new HashSet<>();for(int id:entities)ids.add(id);return Set.copyOf(ids);
    }

    /** Immutable atlas snapshot in, minimal per-tile rectangle out. Decorations are always empty. */
    void pixels(byte[] atlas,byte fog){
        if(closed)return;
        if(atlas!=null&&atlas.length!=384*384)throw new IllegalArgumentException("384 x 384 atlas required");
        for(int tile=0;tile<9;tile++){
            byte[] old=previous[tile],next=new byte[128*128];
            int minX=128,minY=128,maxX=-1,maxY=-1;
            for(int row=0;row<128;row++)for(int col=0;col<128;col++){
                byte color=atlas==null?fog:atlas[(tile/3*128+row)*384+tile%3*128+col];
                next[row*128+col]=color;
                if(old==null||old[row*128+col]!=color){
                    minX=Math.min(minX,col);minY=Math.min(minY,row);maxX=Math.max(maxX,col);maxY=Math.max(maxY,row);
                }
            }
            if(maxX<0)continue;
            int width=maxX-minX+1,height=maxY-minY+1;
            byte[] patch=new byte[width*height];
            for(int row=0;row<height;row++)System.arraycopy(next,(minY+row)*128+minX,patch,row*width,width);
            send.accept(new WrapperPlayServerMapData(maps[tile],(byte)4,false,true,List.of(),width,height,minX,minY,patch));
            previous[tile]=next;
        }
    }

    @Override public void close(){
        if(closed)return;closed=true;
        send.accept(new WrapperPlayServerDestroyEntities(entities));
        Arrays.fill(previous,null);
    }
}
