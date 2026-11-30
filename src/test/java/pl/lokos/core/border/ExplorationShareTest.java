package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** A sector counts as discovered after 30% of its chunks inside the border were visited. */
class ExplorationShareTest {
    @Test void fullSectorNeedsSeventySevenOfTwoHundredFiftySixChunks(){
        var bounds=WorldMapBounds.sector(3,-2,0,0,30_000);
        assertEquals(256,ExplorationService.chunksInside(bounds,3,-2));
        assertEquals(77,ExplorationService.required(256));
    }
    @Test void sectorCutByTheBorderCountsOnlyItsPlayableChunks(){
        // Border 1000 x 1000 around 0,0: x from -500; sector -2 spans -512..-257, every chunk column touches the border.
        var bounds=WorldMapBounds.sector(-2,0,0,0,1000);
        assertEquals(256,ExplorationService.chunksInside(bounds,-2,0));
        // Sector -3 (-768..-513) lies fully outside.
        assertEquals(0,ExplorationService.chunksInside(WorldMapBounds.sector(-3,0,0,0,1000),-3,0));
        assertEquals(0,ExplorationService.required(0));
        // Border 900: x from -450; sector -2 keeps chunks from -464 (column 3) to -257 -> 13 columns x 16 rows.
        assertEquals(208,ExplorationService.chunksInside(WorldMapBounds.sector(-2,0,0,0,900),-2,0));
        assertEquals(63,ExplorationService.required(208));
    }
    @Test void chunksFillTheFourCellsOfTheirSector(){
        assertEquals(0,ExplorationService.cellSlot(0,0));assertEquals(1,ExplorationService.cellSlot(8,0));
        assertEquals(2,ExplorationService.cellSlot(0,8));assertEquals(3,ExplorationService.cellSlot(15,15));
        assertEquals(3,ExplorationService.cellSlot(-1,-1));assertEquals(2,ExplorationService.cellSlot(-9,-1));
        assertEquals(1L,ExplorationService.cellBit(0,0));assertEquals(1L<<63,ExplorationService.cellBit(7,7));
        assertEquals(1L<<63,ExplorationService.cellBit(-1,-1));
    }
    @Test void progressReportsPercentAgainstTheThirtyPercentGoal(){
        var progress=new ExplorationService.Progress(10,20,64,false);
        assertEquals(15,progress.percent());assertEquals(30,progress.requiredPercent());assertEquals(.5,progress.share(),1e-9);
    }
}
