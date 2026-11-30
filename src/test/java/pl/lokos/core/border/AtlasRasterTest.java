package pl.lokos.core.border;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Discovery is per 256-block sector, terrain colours per 128-block cell (8 × 8 chunk samples). */
class AtlasRasterTest {
    // Map palette: colour = base * 4 + shade. FOG and its centre dot share a base; terrain uses other bases.
    private static final byte FOG=40,MISSING=80;
    private static byte[] filled(int color){byte[] tile=new byte[64];Arrays.fill(tile,(byte)color);return tile;}
    private static int base(byte color){return Byte.toUnsignedInt(color)/4;}
    private static BitSet discovered(int... sectors){
        BitSet mask=new BitSet(AtlasProjection.SIDE*AtlasProjection.SIDE);
        for(int i=0;i<sectors.length;i+=2)mask.set(AtlasProjection.index(sectors[i],sectors[i+1]));
        return mask;
    }

    @Test void sharedTerrainNeverRevealsSectorsOutsideTheSpecificPlayersMask(){
        var projection=AtlasProjection.of(0,0,1024);
        Map<Long,byte[]> shared=new HashMap<>();
        for(int x=-4;x<=3;x++)for(int z=-4;z<=3;z++)shared.put(TerrainAtlasRepository.key(x,z),filled(60));
        byte[] alice=AtlasRaster.draw(projection,discovered(0,0),shared,FOG,MISSING);
        byte[] bob=AtlasRaster.draw(projection,discovered(-1,-1),shared,FOG,MISSING);
        assertEquals(384*384,alice.length);
        for(int y=0;y<384;y++)for(int x=0;x<384;x++){
            int sx=projection.sectorX(x),sz=projection.sectorZ(y),offset=y*384+x;
            assertEquals(sx==0&&sz==0?15:base(FOG),base(alice[offset]),"alice "+x+","+y);
            assertEquals(sx==-1&&sz==-1?15:base(FOG),base(bob[offset]),"bob "+x+","+y);
        }
        shared.put(TerrainAtlasRepository.key(-1,-1),filled(100));
        assertArrayEquals(alice,AtlasRaster.draw(projection,discovered(0,0),shared,FOG,MISSING),
                "Changing another player's terrain cannot change hidden pixels");
    }

    @Test void aDiscoveredSectorShowsTheTerrainOfAllFourOfItsCells(){
        var projection=AtlasProjection.of(128,128,256);
        Map<Long,byte[]> cells=Map.of(TerrainAtlasRepository.key(0,0),filled(60),TerrainAtlasRepository.key(1,0),filled(64),
                TerrainAtlasRepository.key(0,1),filled(68),TerrainAtlasRepository.key(1,1),filled(72));
        byte[] image=AtlasRaster.draw(projection,discovered(0,0),cells,FOG,MISSING);
        // 256 blocks on 384 px: 1.5 px per block; pixel 96 = block 64 (cell 0), pixel 288 = block 192 (cell 1).
        assertEquals(60,image[96*384+96]);assertEquals(64,image[96*384+288]);
        assertEquals(68,image[288*384+96]);assertEquals(72,image[288*384+288]);
    }

    @Test void unknownSurfaceSamplesStayNeutral(){
        var projection=AtlasProjection.of(128,128,256);
        byte[] empty=AtlasRaster.draw(projection,discovered(0,0),Map.of(),FOG,MISSING);
        for(byte pixel:empty)assertEquals(base(MISSING),base(pixel));
        byte[] partial=new byte[64];partial[0]=28;
        byte[] painted=AtlasRaster.draw(projection,discovered(0,0),Map.of(TerrainAtlasRepository.key(0,0),partial),FOG,MISSING);
        assertEquals(28,painted[5*384+5]);assertEquals(MISSING,painted[50*384+50]);
    }

    @Test void sectorLinesAppearOnlyWhenSectorsAreWideEnoughToRead(){
        // 3 072 blocks (the private map window): 8 blocks per pixel, sector lines every 32 px.
        var near=AtlasProjection.of(0,0,3072);
        byte[] fog=AtlasRaster.draw(near,new BitSet(),Map.of(),FOG,MISSING);
        int x=(int)Math.round(near.pixelX(0)),y=100;
        assertEquals(43,Byte.toUnsignedInt(fog[y*384+x]),"line on the sector border at X 0");
        assertEquals(FOG,fog[y*384+x+5]);
        // Whole 30 000-block world: sectors are ~3 px, no lines.
        var far=AtlasProjection.of(0,0,30000);
        byte[] whole=AtlasRaster.draw(far,new BitSet(),Map.of(),FOG,MISSING);
        for(byte pixel:whole)assertNotEquals(43,Byte.toUnsignedInt(pixel));
    }

    @Test void fogHasOneQuietDotPerSector(){
        var far=AtlasProjection.of(0,0,30000);
        byte[] whole=AtlasRaster.draw(far,new BitSet(),Map.of(),FOG,MISSING);
        long dots=0;for(byte pixel:whole)if(pixel!=FOG){assertEquals(base(FOG),base(pixel));dots++;}
        assertEquals(far.sectors(),dots);
    }

    @Test void renderingDoesNotMutateDiscoveryMasksOrTheSharedSurfaceCache(){
        var projection=AtlasProjection.of(0,0,30000);
        var mask=discovered(-59,-59,58,58);var before=(BitSet)mask.clone();
        byte[] south=filled(36),north=filled(76);
        Map<Long,byte[]> shared=Map.of(TerrainAtlasRepository.key(-117,-117),north,TerrainAtlasRepository.key(116,116),south);
        var image=AtlasRaster.draw(projection,mask,shared,FOG,MISSING);
        assertEquals(76,image[0]);assertEquals(36,image[image.length-1]);
        assertEquals(before,mask);assertArrayEquals(filled(76),north);assertArrayEquals(filled(36),south);
    }
}
