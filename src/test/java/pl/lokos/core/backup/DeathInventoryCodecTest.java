package pl.lokos.core.backup;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.zip.GZIPOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class DeathInventoryCodecTest {
    private static byte[] snapshot(int storage,int armor,int offhand) throws IOException {
        var buffer=new ByteArrayOutputStream();
        try(var output=new DataOutputStream(new GZIPOutputStream(buffer))){
            output.writeInt(0x43534231);output.writeInt(0);output.writeInt(3);
            for(int count:new int[]{storage,armor,offhand}){
                output.writeInt(count);
                for(int i=0;i<count;i++)output.writeInt(0);
            }
        }
        return buffer.toByteArray();
    }
    @Test void acceptsCurrentDeathInventoryLayout()throws Exception{
        var state=DeathInventoryCodec.read(snapshot(36,4,1));
        assertEquals(3,state.sections().size());
        assertEquals(36,state.sections().get(0).size());
        assertEquals(4,state.sections().get(1).size());
        assertEquals(1,state.sections().get(2).size());
        assertNull(state.sections().get(2).getFirst());
    }
    @Test void acceptsLegacyAbsentOffhandAsEmptySlot()throws Exception{
        var state=DeathInventoryCodec.read(snapshot(36,4,0));
        assertEquals(1,state.sections().get(2).size());
        assertNull(state.sections().get(2).getFirst());
    }
    @Test void rejectsMisalignedOrTruncatedSnapshotsRatherThanGrantingPartialItems()throws Exception{
        assertThrows(IOException.class,()->DeathInventoryCodec.read(snapshot(35,4,1)));
        assertThrows(IOException.class,()->DeathInventoryCodec.read(snapshot(36,5,1)));
        assertThrows(IOException.class,()->DeathInventoryCodec.read(snapshot(36,4,5)));
        // Paper 26.3 extra contents may hold up to 4 slots (offhand first).
        assertEquals(3,DeathInventoryCodec.read(snapshot(36,4,3)).sections().get(2).size());
        var bytes=snapshot(36,4,1);
        assertThrows(IOException.class,()->DeathInventoryCodec.read(java.util.Arrays.copyOf(bytes,bytes.length-4)));
    }
    @Test void unreadableItemDoesNotHideOtherSlotsButStrictRestorationStillRejectsIt()throws Exception{
        var buffer=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(new GZIPOutputStream(buffer))){
            out.writeInt(0x43534231);out.writeInt(0);out.writeInt(3);
            for(int section=0;section<3;section++){
                int n=section==0?36:section==1?4:1;out.writeInt(n);
                for(int slot=0;slot<n;slot++){
                    if(section==0&&slot==7){out.writeInt(3);out.write(new byte[]{1,2,3});}
                    else out.writeInt(0);
                }
            }
        }
        var bytes=buffer.toByteArray();
        java.util.function.Function<byte[],org.bukkit.inventory.ItemStack> decoder=data->{throw new IllegalArgumentException("invalid serialized item fixture");};
        assertThrows(IOException.class,()->DeathInventoryCodec.decode(bytes,false,decoder));
        var view=DeathInventoryCodec.decode(bytes,true,decoder);
        assertEquals(java.util.Set.of(7),view.unreadableSlots());
        assertEquals(36,view.sections().getFirst().size());
        assertEquals(4,view.sections().get(1).size());
        assertThrows(IOException.class,()->DeathInventoryCodec.decode(java.util.Arrays.copyOf(bytes,bytes.length-4),true,decoder));
    }
}
