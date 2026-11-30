package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerrainSamplesTest {
    @Test void delayedDatabaseReadCannotOverwriteFreshlyCapturedTerrain(){
        byte[] database=new byte[64],live=new byte[64];
        database[0]=10;database[1]=20;live[0]=30;live[2]=40;
        byte[] combined=TerrainSamples.restore(database,live);
        assertEquals(30,combined[0]);assertEquals(20,combined[1]);assertEquals(40,combined[2]);
        assertEquals(10,database[0]);assertEquals(0,live[1]);
    }
}
