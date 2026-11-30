package pl.lokos.core.backup;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Main-thread seal: detect any change to items the player agreed to DELETE. */
public final class BackupInventorySeal {
    private static final int MAX_BYTES=16*1024*1024;
    private BackupInventorySeal(){}

    public static byte[] capture(Player target){
        PlayerInventory inv=target.getInventory();
        return fingerprint(new ItemStack[][]{
                inv.getStorageContents(),inv.getArmorContents(),inv.getExtraContents()
        },inv.getHeldItemSlot(),target.getItemOnCursor());
    }
    public static boolean matches(Player target,byte[] expected){
        return expected!=null&&MessageDigest.isEqual(expected,capture(target));
    }

    static byte[] fingerprint(ItemStack[][] groups,int held,ItemStack cursor){
        if(groups==null||groups.length!=3||held<0||held>8)
            throw new IllegalArgumentException("Invalid inventory");
        try{
            var buffer=new ByteArrayOutputStream();
            try(var out=new DataOutputStream(buffer)){
                out.writeInt(0x424B534C);
                out.writeInt(held);
                for(ItemStack[] section:groups){
                    if(section==null||section.length>54)
                        throw new IllegalArgumentException("Invalid section");
                    out.writeInt(section.length);
                    for(ItemStack item:section)write(out,item,buffer);
                }
                write(out,cursor,buffer);
            }
            return MessageDigest.getInstance("SHA-256").digest(buffer.toByteArray());
        }catch(IOException|NoSuchAlgorithmException e){
            throw new IllegalStateException("Could not seal inventory",e);
        }
    }
    private static void write(DataOutputStream out,ItemStack item,
                              ByteArrayOutputStream buffer)throws IOException {
        if(item==null||item.getType().isAir()){out.writeInt(0);return;}
        byte[] serialized=item.clone().serializeAsBytes();
        if(serialized.length==0||serialized.length>MAX_BYTES||
                serialized.length+buffer.size()>MAX_BYTES)
            throw new IllegalArgumentException("Inventory seal too large");
        out.writeInt(serialized.length);
        out.write(serialized);
    }
}
