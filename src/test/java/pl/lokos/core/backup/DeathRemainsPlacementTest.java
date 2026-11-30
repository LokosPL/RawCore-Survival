package pl.lokos.core.backup;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DeathRemainsPlacementTest {
    private final Set<String> solid=new HashSet<>();
    private final Set<String> danger=new HashSet<>();
    private String key(int x,int y,int z){return x+":"+y+":"+z;}
    private DeathRemainsPlacement.Probe probe(){
        return (x,y,z)->danger.contains(key(x,y,z))
                ?DeathRemainsPlacement.Cell.DANGER
                :solid.contains(key(x,y,z))?DeathRemainsPlacement.Cell.SOLID
                :DeathRemainsPlacement.Cell.AIR;
    }
    @Test void validPointRemainsExactlyUnchangedInOneBlockHighTunnel(){
        solid.add(key(2,63,4));solid.add(key(2,65,4));
        assertEquals(new DeathRemainsPlacement.Point(2.12,64,4.87),
                DeathRemainsPlacement.find(2.12,64,4.87,2,-64,320,probe()).orElseThrow());
    }
    @Test void airbornePointFallsOntoFirstSupportedFloor(){
        solid.add(key(2,58,4));solid.add(key(2,53,4));
        assertEquals(59,DeathRemainsPlacement.find(2.12,65,4.87,2,-64,320,probe()).orElseThrow().y());
    }
    @Test void stoneAtDeathMovesToNearbySupportedCell(){
        solid.add(key(2,64,4));solid.add(key(3,63,4));
        var point=DeathRemainsPlacement.find(2.5,64,4.5,2,-64,320,probe()).orElseThrow();
        assertEquals(3.5,point.x());
        assertEquals(64,point.y());
    }
    @Test void nearbyHorizontalCellBeatsADeepFloorInTheSameColumn(){
        solid.add(key(2,70,4));
        solid.add(key(2,64,4));
        solid.add(key(3,69,4));
        // Same X/Z would allow Y65, but X+1 allows Y70 (closer in 3D).
        var selected=DeathRemainsPlacement.find(2.5,70,4.5,2,-64,320,probe()).orElseThrow();
        assertEquals(3.5,selected.x());
        assertEquals(70,selected.y());
    }
    @Test void avoidsDangerousLiquidsAndUnknownChunks(){
        danger.add(key(0,65,0));danger.add(key(0,64,0));solid.add(key(1,64,0));
        assertEquals(1.5,DeathRemainsPlacement.find(.5,65,.5,1,-64,320,probe()).orElseThrow().x());
        assertTrue(DeathRemainsPlacement.find(.5,65,.5,0,-64,320,probe()).isEmpty());
    }
    @Test void noGroundAndBelowMinHeightHaveNoPlacement(){
        assertTrue(DeathRemainsPlacement.find(.5,-64,.5,16,-64,320,probe()).isEmpty());
        assertTrue(DeathRemainsPlacement.find(.5,50,.5,0,-64,320,probe()).isEmpty());
    }
    @Test void neverLoadsUnknownCells(){
        DeathRemainsPlacement.Probe unloaded=(x,y,z)->DeathRemainsPlacement.Cell.UNLOADED;
        assertTrue(DeathRemainsPlacement.find(1,70,1,16,-64,320,unloaded).isEmpty());
    }
    @Test void blockedColumnNeverProbesThroughBedrockIntoHiddenCave(){
        solid.add(key(2,70,4));solid.add(key(2,65,4));
        solid.add(key(3,69,4));
        var spot=DeathRemainsPlacement.find(2.5,70,4.5,1,-64,320,probe()).orElseThrow();
        assertEquals(3.5,spot.x());
        assertEquals(70,spot.y());
    }
    @Test void solidRoofWithoutAdjacentSupportReturnsEmptyInsteadOfBuriedHead(){
        solid.add(key(2,70,4));
        solid.add(key(2,50,4));
        assertTrue(DeathRemainsPlacement.find(2.5,70,4.5,0,-64,320,probe()).isEmpty());
    }

}
