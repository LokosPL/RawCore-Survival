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
    @Test void aBankOneBlockAboveTheWaterIsFound(){
        // A pond one block deep: water at the death, stone around it, air above.
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)
            (Math.abs(x)<=1&&Math.abs(z)<=1?danger:solid).add(key(x,63,z));
        var spot=DeathRemainsPlacement.find(.5,63.2,.5,5,-64,320,probe()).orElseThrow();
        assertEquals(64,spot.y());
        assertEquals(2,Math.max(Math.abs(Math.floor(spot.x())),Math.abs(Math.floor(spot.z()))));
    }
    @Test void theSearchNeverClimbsThroughACeilingOrTooHigh(){
        solid.add(key(0,64,0));danger.add(key(0,62,0));danger.add(key(0,63,0));solid.add(key(1,65,0));solid.add(key(1,62,0));
        assertTrue(DeathRemainsPlacement.find(.5,63,.5,0,-64,320,probe()).isEmpty());
        var lower=DeathRemainsPlacement.find(.5,63,.5,1,-64,320,probe()).orElseThrow();
        assertEquals(63,lower.y());
        solid.clear();danger.clear();danger.add(key(0,63,0));danger.add(key(0,62,0));solid.add(key(1,63+DeathRemainsPlacement.UP,0));
        assertTrue(DeathRemainsPlacement.find(.5,63,.5,1,-64,320,probe()).isEmpty());
        solid.add(key(-1,62+DeathRemainsPlacement.UP,0));
        assertEquals(63+DeathRemainsPlacement.UP,DeathRemainsPlacement.find(.5,63,.5,1,-64,320,probe()).orElseThrow().y());
    }
    private DeathRemainsPlacement.Probe tops(double top){
        var cells=probe();
        return new DeathRemainsPlacement.Probe(){
            @Override public DeathRemainsPlacement.Cell at(int x,int y,int z){return cells.at(x,y,z);}
            @Override public double top(int x,int y,int z,double px,double pz){return top;}
        };
    }
    @Test void slabsAndStairsCarryTheHeadAtTheirRealHeight(){
        solid.add(key(2,64,4));
        // Standing on the slab itself (feet at 64.5, inside the slab's cell).
        assertEquals(new DeathRemainsPlacement.Point(2.3,64.5,4.6),
                DeathRemainsPlacement.find(2.3,64.5,4.6,0,-64,320,tops(.5)).orElseThrow());
        // Killed in the air above it.
        assertEquals(64.5,DeathRemainsPlacement.find(2.3,65.8,4.6,0,-64,320,tops(.5)).orElseThrow().y());
        assertEquals(64.5,DeathRemainsPlacement.find(3.5,64,4.5,1,63,320,tops(.5)).orElseThrow().y());
    }
    @Test void aFenceIsNotAFloor(){
        solid.add(key(2,64,4));
        assertTrue(DeathRemainsPlacement.find(2.5,65.5,4.5,0,-64,320,tops(1.5)).isEmpty());
    }
    @Test void missingChunksAreReportedAsAReasonToTryAgain(){
        DeathRemainsPlacement.Probe unloaded=(x,y,z)->x==0&&z==0?DeathRemainsPlacement.Cell.DANGER:DeathRemainsPlacement.Cell.UNLOADED;
        assertTrue(DeathRemainsPlacement.search(.5,70,.5,1,-64,320,unloaded).unloaded());
        danger.add(key(0,70,0));
        assertFalse(DeathRemainsPlacement.search(.5,70,.5,0,-64,320,probe()).unloaded());
    }
}
