package pl.lokos.core.rtp;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.persistence.PersistentDataType;

/** Note blocks have no TileState. Store their signed proof at the exact position in chunk PDC. */
public final class RtpPadBlocks {
    private RtpPadBlocks(){}
    private static NamespacedKey position(Block block,NamespacedKey key){
        return new NamespacedKey(key.getNamespace(),key.getKey()+"_"+(block.getX()&15)+"_"+block.getY()+"_"+(block.getZ()&15));
    }
    public static String read(Block block,NamespacedKey key){
        if(!RtpPadMaterial.accepts(block.getType()))return null;
        if(block.getType()==Material.NOTE_BLOCK)
            return block.getChunk().getPersistentDataContainer().get(position(block,key),PersistentDataType.STRING);
        return block.getState() instanceof TileState tile
                ?tile.getPersistentDataContainer().get(key,PersistentDataType.STRING):null;
    }
    public static boolean write(Block block,NamespacedKey key,String proof){
        if(!RtpPadMaterial.accepts(block.getType())||proof==null)return false;
        if(block.getType()==Material.NOTE_BLOCK){
            block.getChunk().getPersistentDataContainer().set(position(block,key),PersistentDataType.STRING,proof);
            return proof.equals(read(block,key));
        }
        if(block.getState() instanceof TileState tile){
            tile.getPersistentDataContainer().set(key,PersistentDataType.STRING,proof);
            return tile.update(false,false);
        }
        return false;
    }
    public static void clear(Block block,NamespacedKey key){
        var chunk=block.getChunk().getPersistentDataContainer();
        if(chunk.has(position(block,key)))chunk.remove(position(block,key));
        if(block.getState() instanceof TileState tile&&tile.getPersistentDataContainer().has(key)){
            tile.getPersistentDataContainer().remove(key);tile.update(false,false);
        }
    }
}
