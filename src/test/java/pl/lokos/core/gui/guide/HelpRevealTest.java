package pl.lokos.core.gui.guide;

import org.junit.jupiter.api.Test;
import java.util.HashSet;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class HelpRevealTest {
    @Test void everyCardAndNavigationSlotIsRevealedExactlyOnceBeforeClicksUnlock(){
        for(int size:List.of(9,27,54)){
            HelpReveal reveal=new HelpReveal(size);var seen=new HashSet<Integer>();
            for(int frame=0;frame<HelpReveal.FRAMES;frame++){
                assertFalse(reveal.complete());
                for(int slot:reveal.next(true)){
                    assertTrue(slot>=0&&slot<size);
                    assertTrue(seen.add(slot),"A card must not flash or be replaced twice");
                }
            }
            assertEquals(size,seen.size());assertTrue(reveal.complete());assertFalse(reveal.running());
            assertTrue(reveal.next(true).isEmpty());
        }
    }
    @Test void changingTheViewPermanentlyRetiresTheOldAnimation(){
        HelpReveal reveal=new HelpReveal(54);
        assertFalse(reveal.next(true).isEmpty());
        assertTrue(reveal.next(false).isEmpty());
        for(int frame=0;frame<10;frame++)assertTrue(reveal.next(true).isEmpty());
        assertFalse(reveal.running());assertFalse(reveal.complete());
    }
    @Test void aClosedOrDisconnectedViewNeverReceivesItsFirstFrame(){
        HelpReveal reveal=new HelpReveal(54);
        assertTrue(reveal.next(false).isEmpty());
        assertTrue(reveal.next(true).isEmpty());assertFalse(reveal.running());
    }
    @Test void explicitCancellationCannotBeRevivedByAnotherOpenOnTheSamePlayer(){
        HelpReveal old=new HelpReveal(54);old.next(true);old.stop();
        HelpReveal fresh=new HelpReveal(54);
        assertTrue(old.next(true).isEmpty());assertFalse(fresh.next(true).isEmpty());
    }
}
