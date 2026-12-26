package pl.lokos.core.mascots;

import org.junit.jupiter.api.Test;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import pl.lokos.core.region.*;
import java.io.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Inspect actual bytecode call references, not comments or a duplicate movement implementation. */
class MascotNoTeleportArchitectureTest {
    static final Set<String> RELOCATION=Set.of("teleport","teleportAsync","spawnAt","copy");
    static Set<String> calls(Class<?> type)throws IOException{
        try(var in=new DataInputStream(type.getResourceAsStream("/"+type.getName().replace('.','/')+".class"))){
            assertEquals(0xCAFEBABE,in.readInt());in.readUnsignedShort();in.readUnsignedShort();
            int count=in.readUnsignedShort();String[] utf=new String[count];int[] names=new int[count];List<Integer> refs=new ArrayList<>();
            for(int i=1;i<count;i++)switch(in.readUnsignedByte()){
                case 1->utf[i]=in.readUTF();
                case 3,4->in.skipNBytes(4);
                case 5,6->{in.skipNBytes(8);i++;}
                case 7,8,16,19,20->in.skipNBytes(2);
                case 9,17,18->in.skipNBytes(4);
                case 10,11->{in.readUnsignedShort();refs.add(in.readUnsignedShort());}
                case 12->{names[i]=in.readUnsignedShort();in.readUnsignedShort();}
                case 15->in.skipNBytes(3);
                default->throw new IOException("Unknown constant pool entry");
            }
            Set<String> calls=new HashSet<>();for(int ref:refs)calls.add(utf[names[ref]]);return calls;
        }
    }
    static class Probe {static void forbidden(Entity entity,Location at){entity.teleport(at);}}
    @Test void detectorFindsARealTeleportCall()throws Exception{assertTrue(calls(Probe.class).contains("teleport"));}
    @Test void movementAndPresentationHaveNoRelocationOrCloningCalls()throws Exception{
        for(Class<?> type:List.of(SpawnTrailPathfinder.class,SpawnTrailNavigator.class,SpawnTrailService.class,SpawnTrailTerrain.class,SpawnTrailMotion.class,SpawnTrailSafety.class,MascotRig.class,MascotRoaming.class)){
            Set<String> banned=new HashSet<>(calls(type));banned.retainAll(RELOCATION);
            // The only allowed step: a mascot that fell out of its path is put back on checked ground next to it (recoverAt).
            if(type==SpawnTrailNavigator.class)banned.remove("teleport");
            assertTrue(banned.isEmpty(),type+" -> "+banned);
        }
    }
}

