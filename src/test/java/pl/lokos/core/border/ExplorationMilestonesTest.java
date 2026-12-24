package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ExplorationMilestonesTest {
    @Test void everyReachedUnclaimedMilestoneIsDueOnceAndInOrder(){
        assertTrue(ExplorationMilestones.due(9,Set.of()).isEmpty());
        assertEquals(1,ExplorationMilestones.due(10,Set.of()).size());
        // A veteran with 60 sectors gets 10, 25 and 50 with the next discovery.
        assertEquals(java.util.List.of(10,25,50),ExplorationMilestones.due(60,Set.of()).stream().map(ExplorationMilestones.Milestone::sectors).toList());
        assertEquals(java.util.List.of(50),ExplorationMilestones.due(60,Set.of(10,25)).stream().map(ExplorationMilestones.Milestone::sectors).toList());
        assertTrue(ExplorationMilestones.due(349,Set.of(10,25,50,100,200)).isEmpty());
        assertEquals(java.util.List.of(350,500),ExplorationMilestones.due(500,Set.of(10,25,50,100,200)).stream().map(ExplorationMilestones.Milestone::sectors).toList());
    }
    @Test void nextMilestone(){
        assertEquals(10,ExplorationMilestones.next(0).sectors());
        assertEquals(100,ExplorationMilestones.next(50).sectors());
        assertEquals(350,ExplorationMilestones.next(200).sectors());
        assertNull(ExplorationMilestones.next(2000));
    }
    @Test void rankingScoreUsesPolishPlural(){
        assertEquals("1 sektor",pl.lokos.core.gui.top.TopRankingsMenu.score("odkrywcy",1));
        assertEquals("3 sektory",pl.lokos.core.gui.top.TopRankingsMenu.score("odkrywcy",3));
        assertEquals("12 sektorów",pl.lokos.core.gui.top.TopRankingsMenu.score("odkrywcy",12));
        assertEquals("22 sektory",pl.lokos.core.gui.top.TopRankingsMenu.score("odkrywcy",22));
        assertEquals("25 sektorów",pl.lokos.core.gui.top.TopRankingsMenu.score("odkrywcy",25));
    }
}
