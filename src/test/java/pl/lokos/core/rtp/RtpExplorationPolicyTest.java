package pl.lokos.core.rtp;

import org.junit.jupiter.api.Test;
import pl.lokos.core.border.WorldMapBounds;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RtpExplorationPolicyTest {
    @Test void negativeCoordinatesAndExclusiveUpperEdgeMatchTheMap(){
        var bounds=RtpExplorationPolicy.bounds(0,0,256,0);
        assertEquals(new RtpExplorationPolicy.Bounds(-128,127,-128,127),bounds);
        assertEquals(4,bounds.sectors());
        assertEquals(-1,Math.floorDiv(-1,RtpExplorationPolicy.SECTOR));
        assertEquals(-1,RtpExplorationPolicy.sectorX(RtpExplorationPolicy.sectorKey(-1,-2)));
        assertEquals(-2,RtpExplorationPolicy.sectorZ(RtpExplorationPolicy.sectorKey(-1,-2)));
        assertFalse(bounds.contains(128,0));
    }

    @Test void maximumSizeIsBoundedAndMatchesWorldMapBoundsEvenForShiftedBorders(){
        for(double center:new double[]{0,0.25,1000,-1000}){
            var bounds=RtpExplorationPolicy.bounds(center,-center,60000,0);
            assertTrue(bounds.minX()>=-15000&&bounds.maxX()<15000);
            assertTrue(bounds.minZ()>=-15000&&bounds.maxZ()<15000);
            assertTrue(bounds.sectors()<=55_696);
            for(int x=bounds.minSectorX();x<=bounds.maxSectorX();x++)
                for(int z=bounds.minSectorZ();z<=bounds.maxSectorZ();z++){
                    var cell=WorldMapBounds.sector(x,z,center,-center,60000);
                    assertFalse(cell.empty());
                    assertTrue(cell.minX()>=bounds.minX()&&cell.maxX()<=bounds.maxX());
                    assertTrue(cell.minZ()>=bounds.minZ()&&cell.maxZ()<=bounds.maxZ());
                }
        }
    }

    @Test void invalidAndOutsideBordersFailWithoutAnySampling(){
        for(var bounds:new RtpExplorationPolicy.Bounds[]{
                RtpExplorationPolicy.bounds(Double.NaN,0,1000,24),
                RtpExplorationPolicy.bounds(0,0,Double.POSITIVE_INFINITY,24),
                RtpExplorationPolicy.bounds(0,0,48,24),
                RtpExplorationPolicy.bounds(1000000,1000000,30000,24)}){
            assertTrue(bounds.empty());
            assertNull(RtpExplorationPolicy.ordinary().choose(bounds,0,0,true,0,new Random(1)));
        }
    }

    @Test void ninetyPercentThresholdCountsOnlySectorsInsideTheCurrentMap(){
        var map=new RtpExplorationPolicy.Bounds(0,10*RtpExplorationPolicy.SECTOR-1,0,RtpExplorationPolicy.SECTOR-1); // Exactly ten sectors.
        Set<Long> history=new HashSet<>();
        for(int x=0;x<8;x++)history.add(RtpExplorationPolicy.sectorKey(x,0));
        for(int x=100;x<1000;x++)history.add(RtpExplorationPolicy.sectorKey(x,0));
        var before=RtpExplorationPolicy.prepare(map,map,history);
        assertEquals(8,before.known());assertEquals(10,before.total());assertTrue(before.restricted());
        history.add(RtpExplorationPolicy.sectorKey(8,0));
        var threshold=RtpExplorationPolicy.prepare(map,map,history);
        assertEquals(9,threshold.known());assertFalse(threshold.restricted());
        assertTrue(threshold.allows(0,0),"At 90% ordinary RTP may revisit a sector");
    }

    @Test void acceptedSoloDrawsRepeatNearNearWholeForEachPlayer(){
        int first=0,second=0;
        for(int attempt=1;attempt<=18;attempt++){
            first=RtpExplorationPolicy.nextDraw(first);
            assertEquals(attempt%3==0,RtpExplorationPolicy.wholeMapDraw(first));
            if(attempt%2==0){second=RtpExplorationPolicy.nextDraw(second);
                assertEquals((attempt/2)%3==0,RtpExplorationPolicy.wholeMapDraw(second));}
        }
    }

    @Test void wholeMapDrawsReachFarBeyondTheSpawnSamplingRing(){
        var safe=RtpExplorationPolicy.bounds(0,0,30000,24);
        var ordinary=RtpExplorationPolicy.ordinary();
        Random nearRandom=new Random(200),wideRandom=new Random(200);
        boolean reachedFar=false;
        for(int i=0;i<200;i++){
            var near=ordinary.choose(safe,0,0,false,0,nearRandom);
            assertTrue(Math.hypot(near.x(),near.z())<4202);
            var wide=ordinary.choose(safe,0,0,true,0,wideRandom);
            assertTrue(safe.contains(wide.x(),wide.z()));
            if(Math.abs(wide.x())>10000||Math.abs(wide.z())>10000)reachedFar=true;
        }
        assertTrue(reachedFar);
    }

    @Test void sixtyRejectedLocalSamplesFallBackToARealUnknownSector(){
        var map=new RtpExplorationPolicy.Bounds(0,10*RtpExplorationPolicy.SECTOR-1,0,10*RtpExplorationPolicy.SECTOR-1);
        Set<Long> visited=new HashSet<>();
        for(int x=0;x<9;x++)for(int z=0;z<9;z++)visited.add(RtpExplorationPolicy.sectorKey(x,z));
        var plan=RtpExplorationPolicy.prepare(map,map,visited);
        Random alwaysKnownNearSpawn=new Random(1){
            @Override public double nextDouble(){return 0;}
            @Override public int nextInt(int bound){return 0;}
            @Override public int nextInt(int origin,int bound){return origin;}
        };
        var point=plan.choose(map,0,0,false,0,alwaysKnownNearSpawn);
        assertNotNull(point);assertTrue(map.contains(point.x(),point.z()));
        assertTrue(plan.allows(point.x(),point.z()));
        assertEquals(9,Math.floorDiv(point.z(),RtpExplorationPolicy.SECTOR));
    }

    @Test void repeatedSamplesNeverReturnKnownSectorsIncludingNegativeCoordinates(){
        var map=RtpExplorationPolicy.bounds(0,0,6000,0);
        var safe=RtpExplorationPolicy.bounds(0,0,6000,24);
        Set<Long> history=new HashSet<>();
        for(int x=-10;x<=5;x++)for(int z=-10;z<=5;z++)history.add(RtpExplorationPolicy.sectorKey(x,z));
        var plan=RtpExplorationPolicy.prepare(map,safe,history);
        Random random=new Random(42);
        for(int i=0;i<2000;i++){
            var point=plan.choose(safe,0,0,i%3==2,i%160,random);
            assertNotNull(point);assertTrue(safe.contains(point.x(),point.z()));
            assertFalse(history.contains(RtpExplorationPolicy.sectorKey(Math.floorDiv(point.x(),RtpExplorationPolicy.SECTOR),Math.floorDiv(point.z(),RtpExplorationPolicy.SECTOR))));
        }
        assertFalse(plan.allows(-1,-1));assertTrue(plan.allows(6*RtpExplorationPolicy.SECTOR,6*RtpExplorationPolicy.SECTOR));
        assertFalse(plan.allows(5*RtpExplorationPolicy.SECTOR+RtpExplorationPolicy.SECTOR-1,5*RtpExplorationPolicy.SECTOR+RtpExplorationPolicy.SECTOR-1)); // Adjacent landing probes must retain this guard.
    }

    @Test void plansAreIsolatedBetweenConcurrentPlayersUsingTheSamePad(){
        var map=RtpExplorationPolicy.bounds(0,0,2048,0);
        var firstHistory=new HashSet<>(Set.of(RtpExplorationPolicy.sectorKey(0,0)));
        var first=RtpExplorationPolicy.prepare(map,map,firstHistory);
        var second=RtpExplorationPolicy.prepare(map,map,Set.of(RtpExplorationPolicy.sectorKey(1,1)));
        firstHistory.clear();
        assertFalse(first.allows(0,0));assertTrue(second.allows(0,0));
        assertTrue(first.allows(RtpExplorationPolicy.SECTOR,RtpExplorationPolicy.SECTOR));assertFalse(second.allows(RtpExplorationPolicy.SECTOR,RtpExplorationPolicy.SECTOR));
    }

    @Test void liveShrinkKeepsAllReturnedPointsInsideTheNewBorder(){
        var map=RtpExplorationPolicy.bounds(0,0,30000,0);
        var safe=RtpExplorationPolicy.bounds(0,0,30000,24);
        var plan=RtpExplorationPolicy.prepare(map,safe,Set.of(RtpExplorationPolicy.sectorKey(0,0)));
        var shrunk=RtpExplorationPolicy.bounds(500,-500,1000,24);
        Random random=new Random(21);
        for(int i=0;i<1000;i++){
            var point=plan.choose(shrunk,0,0,true,i,random);
            assertNotNull(point);assertTrue(shrunk.contains(point.x(),point.z()));
            assertTrue(plan.allows(point.x(),point.z()));
        }
    }
}
