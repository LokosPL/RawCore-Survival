package pl.lokos.core.backup;

import org.bukkit.inventory.ItemStack;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * Decoder for snapshots made by DeathCaptureListener (CSB1).
 * Call from the Bukkit main thread ONLY: ItemStack deserialization uses the
 * active server data-component registry and must not run on SQL workers.
 */
public final class DeathInventoryCodec {
    private static final int MAX_BYTES=16*1024*1024;
    private DeathInventoryCodec(){}
    public record View(int selectedHotbarSlot,List<List<ItemStack>> sections,Set<Integer> unreadableSlots,RuntimeException firstFailure){}
    /** Preview may isolate an unreadable item. This view MUST NEVER be used to restore inventory. */
    public static View preview(byte[] compressed)throws IOException{return decode(compressed,true);}
    public static View read(byte[] compressed)throws IOException{return decode(compressed,false);}
    private static View decode(byte[] compressed,boolean preview)throws IOException{return decode(compressed,preview,ItemStack::deserializeBytes);}
    static View decode(byte[] compressed,boolean preview,java.util.function.Function<byte[],ItemStack> decoder)throws IOException{
        if(compressed==null||compressed.length<8||compressed.length>MAX_BYTES)
            throw new IOException("Invalid inventory snapshot");
        try(DataInputStream in=new DataInputStream(new GZIPInputStream(
                new ByteArrayInputStream(compressed)))){
            if(in.readInt()!=0x43534231)throw new IOException("Unknown snapshot format");
            int held=in.readInt();
            if(held<0||held>8)throw new IOException("Invalid selected hotbar slot");
            int count=in.readInt();
            if(count!=3)throw new IOException("Invalid inventory sections");
            List<List<ItemStack>> all=new ArrayList<>();
            int total=0,bytes=0;Set<Integer> unreadable=new HashSet<>();RuntimeException firstFailure=null;
            for(int i=0;i<count;i++){
                int length=in.readInt();
                // Historical Paper snapshots may contain no separate offhand slot.
                // Keep strict bounds for storage and armor; an absent offhand means
                // an empty offhand, not a malformed or arbitrarily shifted inventory.
                if(length<0||length>54||total+length>54
                        ||i==0&&length!=36||i==1&&length!=4||i==2&&length>4)
                    throw new IOException("Invalid inventory section "+i+" length="+length);
                total+=length;
                List<ItemStack> items=new ArrayList<>(length);
                for(int j=0;j<length;j++){
                    int itemLength=in.readInt();
                    if(itemLength<0||itemLength>MAX_BYTES)
                        throw new IOException("Invalid item length");
                    bytes+=itemLength;
                    if(bytes>MAX_BYTES)throw new IOException("Snapshot expands too far");
                    if(itemLength==0){items.add(null);continue;}
                    byte[] data=new byte[itemLength];
                    in.readFully(data);
                    try {
                        ItemStack item=decoder.apply(data);
                        if(item==null||item.getType().isAir())throw new IllegalArgumentException("Serialized non-empty item decoded as empty");
                        items.add(item);
                    } catch(RuntimeException invalid){
                        if(!preview)throw new IOException("Unable to read serialized item in section "+i+" slot "+j,invalid);
                        if(firstFailure==null)firstFailure=invalid;
                        unreadable.add(total-length+j);items.add(null);
                    }
                }
                if(i==2&&items.isEmpty()){
                    // A legacy empty third section maps to an empty offhand.
                    items.add(null);
                }
                all.add(Collections.unmodifiableList(items));
            }
            if(in.read()!=-1)throw new IOException("Trailing inventory data");
            return new View(held,List.copyOf(all),Set.copyOf(unreadable),firstFailure);
        }
    }
}
