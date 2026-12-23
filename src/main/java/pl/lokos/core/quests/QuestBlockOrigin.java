package pl.lokos.core.quests;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataType;

/** Persistent tombstones, packed into 32 bytes per edited chunk layer; legacy keys stay readable. */
public final class QuestBlockOrigin {
    private static final int ROW_BYTES=32;
    private QuestBlockOrigin(){}
    public static boolean tracked(Material type){
        return type.name().endsWith("_ORE")||type==Material.STONE||type==Material.DEEPSLATE;
    }
    static boolean replacesWithTrackedMaterial(Material before,Material after){
        return before!=after&&tracked(after);
    }
    static String miningKey(Material type){
        if(!tracked(type))return null;
        String material=type.name();
        if(material.startsWith("DEEPSLATE_")&&material.endsWith("_ORE"))
            material=material.substring("DEEPSLATE_".length());
        return "mine_"+material;
    }
    private static NamespacedKey rowKey(Block block){
        return new NamespacedKey("core","quest_artificial_row_"+block.getY());
    }
    private static NamespacedKey legacyKey(Block block){
        return new NamespacedKey("core","quest_placed_"+(block.getX()&15)+"_"+block.getY()+"_"+(block.getZ()&15));
    }
    private static int index(Block block){return ((block.getZ()&15)<<4)|(block.getX()&15);}
    public static void mark(Block block){
        var pdc=block.getChunk().getPersistentDataContainer();var key=rowKey(block);
        byte[] previous=pdc.get(key,PersistentDataType.BYTE_ARRAY);
        byte[] row=previous!=null&&previous.length==ROW_BYTES?previous.clone():new byte[ROW_BYTES];
        if(previous!=null&&previous.length!=ROW_BYTES)java.util.Arrays.fill(row,(byte)0xFF);
        int bit=index(block);row[bit>>>3]|=(byte)(1<<(bit&7));pdc.set(key,PersistentDataType.BYTE_ARRAY,row);
    }
    public static boolean artificial(Block block){
        var pdc=block.getChunk().getPersistentDataContainer();
        if(pdc.has(legacyKey(block),PersistentDataType.BYTE))return true;
        byte[] row=pdc.get(rowKey(block),PersistentDataType.BYTE_ARRAY);
        int bit=index(block);
        return row!=null&&(row.length!=ROW_BYTES||(row[bit>>>3]&(1<<(bit&7)))!=0);
    }
}
