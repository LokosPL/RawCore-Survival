package pl.lokos.core.gui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuiOpeningWaveTest {
    @Test void waveStartsAtTheTopCentreAndReachesBothLowerCorners(){
        assertEquals(GuiOpeningWave.Phase.GOLD,GuiOpeningWave.phase(54,4,1));
        assertEquals(GuiOpeningWave.Phase.DIM,GuiOpeningWave.phase(54,45,1));
        assertEquals(GuiOpeningWave.phase(54,45,5),GuiOpeningWave.phase(54,53,5));
        assertEquals(GuiOpeningWave.Phase.GOLD,GuiOpeningWave.phase(54,45,5));
    }
    @Test void allChestSizesFinishInsideHalfASecondWithoutAColouredFrameLeftBehind(){
        for(int size=9;size<=54;size+=9)for(int slot=0;slot<size;slot++){
            assertEquals(GuiOpeningWave.Phase.ORIGINAL,GuiOpeningWave.phase(size,slot,GuiOpeningWave.TICKS-1));
            boolean gold=false,mint=false;
            for(int tick=0;tick<GuiOpeningWave.TICKS;tick++){
                gold|=GuiOpeningWave.phase(size,slot,tick)==GuiOpeningWave.Phase.GOLD;
                mint|=GuiOpeningWave.phase(size,slot,tick)==GuiOpeningWave.Phase.MINT;
            }
            assertTrue(gold);assertTrue(mint);
        }
    }
}
