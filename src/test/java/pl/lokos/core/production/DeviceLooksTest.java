package pl.lokos.core.production;

import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DeviceLooksTest {
    private static BlockFace front(BlockFace own,Map<BlockFace,Integer> room,BlockFace... neighbours){
        return DeviceModels.front(own,face->room.getOrDefault(face,0),Set.of(neighbours)::contains);
    }
    @Test void aMachineLooksWhereItWasTurnedOrIntoTheRoom(){
        assertEquals(BlockFace.WEST,front(BlockFace.WEST,Map.of(BlockFace.WEST,1,BlockFace.SOUTH,2)));
        assertEquals(BlockFace.NORTH,front(BlockFace.WEST,Map.of(BlockFace.NORTH,2)),"The chosen side is walled in");
        assertEquals(BlockFace.EAST,front(BlockFace.UP,Map.of(BlockFace.EAST,2,BlockFace.SOUTH,1)));
        assertEquals(BlockFace.SOUTH,front(BlockFace.UP,Map.of()),"Nothing is free, so nobody sees it anyway");
    }
    @Test void machinesInARowLookAcrossItAlsoAtItsEnds(){
        // A row along north-south, free on the east side; the last machine also has free space behind the end of the row.
        assertEquals(BlockFace.EAST,front(BlockFace.UP,Map.of(BlockFace.EAST,2),BlockFace.NORTH,BlockFace.SOUTH));
        assertEquals(BlockFace.EAST,front(BlockFace.UP,Map.of(BlockFace.EAST,2,BlockFace.SOUTH,2),BlockFace.NORTH));
    }
    @Test void labelsNeverCoverEachOtherAndTheOneInTheCrosshairWins(){
        var views=new ArrayList<DeviceHolograms.View>();
        for(int i=0;i<10;i++)views.add(DeviceHolograms.view(i-4.2,-1,3,0f,0f,1.1,.25,false)); // a row of generators, one block apart
        var shown=DeviceHolograms.apart(views);
        assertTrue(shown.contains(4),"The label straight ahead: "+shown);
        assertTrue(shown.size()>=3&&shown.size()<10,shown.toString());
        for(int a:shown)for(int b:shown)if(a!=b)assertFalse(views.get(a).covers(views.get(b)));
        assertEquals(Set.of(),DeviceHolograms.apart(List.of()));
    }
    @Test void aShownLabelDoesNotFlicker(){
        var left=DeviceHolograms.view(-.31,-1,3,0f,0f,1.1,.25,true);var right=DeviceHolograms.view(.29,-1,3,0f,0f,1.1,.25,false);
        assertEquals(Set.of(0),DeviceHolograms.apart(List.of(left,right)));
        // Turning clearly towards the other device changes them. Yaw grows to the right (west) when looking south.
        left=DeviceHolograms.view(-.31,-1,3,-20f,0f,1.1,.25,true);right=DeviceHolograms.view(.29,-1,3,-20f,0f,1.1,.25,false);
        assertEquals(Set.of(1),DeviceHolograms.apart(List.of(left,right)));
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
