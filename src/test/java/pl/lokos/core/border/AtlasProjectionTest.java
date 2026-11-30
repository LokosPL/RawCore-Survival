package pl.lokos.core.border;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AtlasProjectionTest {
    @Test void thirtyThousandBlockWorldFitsOneContinuousNineMapProjection(){
        var projection=AtlasProjection.of(0,0,30000);
        assertEquals(-15000,projection.minX());assertEquals(15000,projection.maxX());
        assertEquals(-15000,projection.minZ());assertEquals(15000,projection.maxZ());
        assertEquals(13_924,projection.sectors());
        // 78.125 blocks per pixel; 256-block sectors -59…58 cover the whole hard cap.
        assertEquals(-59,projection.sectorX(0));assertEquals(58,projection.sectorX(383));
        assertTrue(projection.contains(-59,-59));assertTrue(projection.contains(58,58));
        double step=30000.0/384;
        for(int seam:new int[]{128,256}){
            assertEquals(step,projection.x(seam)-projection.x(seam-1),1e-9);
            assertEquals(step,projection.z(seam)-projection.z(seam-1),1e-9);
        }
        for(int pixel=0;pixel<384;pixel++){
            assertTrue(projection.x(pixel)>=-15000&&projection.x(pixel)<15000);
            assertTrue(projection.z(pixel)>=-15000&&projection.z(pixel)<15000);
        }
    }

    @Test void growingAndShiftedWorldsKeepTheHardCapAndCountOnlyActualBlockSectors(){
        for(double center:new double[]{0,0.5,-0.25,14999,-14999})
            for(int diameter:new int[]{256,3000,30000,60000}){
                var projection=AtlasProjection.of(center,-center,diameter);
                assertTrue(projection.minX()>=-15000&&projection.maxX()<=15000);
                assertTrue(projection.minZ()>=-15000&&projection.maxZ()<=15000);
                long count=0;
                for(int x=-59;x<=58;x++)for(int z=-59;z<=58;z++){
                    var bounds=WorldMapBounds.sector(x,z,center,-center,diameter);
                    assertEquals(!bounds.empty(),projection.contains(x,z),"World and atlas sector: "+x+", "+z+", center="+center+", size="+diameter);
                    if(!bounds.empty())count++;
                }
                assertEquals(count,projection.sectors());
            }
    }

    @Test void everyNegativeAndPositiveSectorHasAUniqueRoundTripIndex(){
        boolean[] used=new boolean[13_924];
        for(int x=-59;x<=58;x++)for(int z=-59;z<=58;z++){
            int index=AtlasProjection.index(x,z);
            assertTrue(index>=0&&index<used.length);assertFalse(used[index]);used[index]=true;
            assertEquals(x,AtlasProjection.sectorXFromIndex(index));assertEquals(z,AtlasProjection.sectorZFromIndex(index));
        }
        for(boolean seen:used)assertTrue(seen);
        assertEquals(-1,AtlasProjection.index(-60,0));assertEquals(-1,AtlasProjection.index(59,0));
        assertEquals(-1,AtlasProjection.index(0,-60));assertEquals(-1,AtlasProjection.index(0,59));
        assertEquals(-1,AtlasProjection.index(Integer.MIN_VALUE,Integer.MAX_VALUE));
    }

    @Test void impossibleGeometryAndPixelsAreRejected(){
        assertThrows(IllegalArgumentException.class,()->AtlasProjection.of(Double.NaN,0,3000));
        assertThrows(IllegalArgumentException.class,()->AtlasProjection.of(0,0,0));
        assertThrows(IllegalArgumentException.class,()->AtlasProjection.of(0,0,Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,()->AtlasProjection.of(1000000,1000000,3000));
        var projection=AtlasProjection.of(0,0,3000);
        for(int pixel:new int[]{-1,384,Integer.MIN_VALUE,Integer.MAX_VALUE}){
            assertThrows(IllegalArgumentException.class,()->projection.x(pixel));
            assertThrows(IllegalArgumentException.class,()->projection.z(pixel));
        }
    }
}
