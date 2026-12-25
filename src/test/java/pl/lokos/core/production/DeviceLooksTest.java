package pl.lokos.core.production;

import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DeviceLooksTest {
    private static BlockFace front(BlockFace own,Map<BlockFace,Integer> room){return DeviceModels.front(own,face->room.getOrDefault(face,0));}
    @Test void aMachineNeverTurnsByItself(){
        for(BlockFace own:List.of(BlockFace.NORTH,BlockFace.EAST,BlockFace.SOUTH,BlockFace.WEST)){
            assertEquals(own,front(own,Map.of()),"Walled in");
            assertEquals(own,front(own,Map.of(own.getOppositeFace(),2)),"Something was built in front of it");
        }
    }
    @Test void aMachinePlacedFromAboveGetsOneSideForGood(){
        assertEquals(BlockFace.EAST,front(BlockFace.UP,Map.of(BlockFace.EAST,2,BlockFace.SOUTH,1)));
        assertEquals(BlockFace.SOUTH,front(BlockFace.DOWN,Map.of()),"Nothing is free, so nobody sees it anyway");
    }
    @Test void aPlayerTurnsItThroughAllFourSides(){
        var seen=new LinkedHashSet<BlockFace>();BlockFace face=BlockFace.SOUTH;
        for(int i=0;i<4;i++){seen.add(face);face=DeviceModels.next(face);}
        assertEquals(4,seen.size());assertEquals(BlockFace.SOUTH,face);
        assertEquals(BlockFace.SOUTH,DeviceModels.next(BlockFace.UP));
    }
    @Test void aLabelStaysWhileItIsBeingRead(){
        var eye=new org.bukkit.util.Vector(0,1.62,0);var text=new org.bukkit.util.Vector(0,1.28,3);
        java.util.function.BiFunction<Double,Double,Boolean> reads=(right,up)->DeviceHolograms.reads(eye,new org.bukkit.util.Vector(right,1.43-1.62+up,3).normalize(),text);
        assertTrue(reads.apply(0d,0d));assertTrue(reads.apply(.45,.1));
        assertFalse(reads.apply(1d,0d),"The next device in the row");assertFalse(reads.apply(0d,1d),"The wall behind it");
        assertFalse(DeviceHolograms.reads(eye,new org.bukkit.util.Vector(0,0,-1),text),"Behind the back");
    }
    @Test void everyLookAndPartIsInTheResourcePack(){
        Path pack=Path.of("../RawCore-Network/resourcepack/source/assets/core");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(pack),"Paczka leży w sąsiednim repozytorium");
        var models=new ArrayList<>(List.of("core:block_generator_drill","core:block_core_crystal","core:bank_sejf","core:bank_sejf_wheel","core:bank_in","core:bank_out","core:bank_top"));
        for(var look:DeviceModels.Look.values()){models.add(look.works);models.add(look.stands);}
        for(String model:models){
            String id=model.substring(5);
            assertTrue(Files.isRegularFile(pack.resolve("items/"+id+".json"))&&Files.isRegularFile(pack.resolve("models/item/"+id+".json")),id);
        }
    }
}
