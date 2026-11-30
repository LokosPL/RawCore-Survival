package pl.lokos.core.quests;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.quests.QuestData.*;

class CartographerProgressTest {
    private final UUID player=UUID.randomUUID(), world=UUID.randomUUID();
    private final String jobId=UUID.randomUUID().toString();
    private final CartographerProgress.Sector sector=new CartographerProgress.Sector(world,-1,2);

    private Board board(){
        Account account=new Account();account.player=player.toString();account.active=jobId;account.patron="kartograf";
        Job job=new Job();job.id=jobId;job.patron="kartograf";job.revision=3;
        job.goals=List.of(new QuestCatalog.Goal("explore_any","Nowe sektory","MAP",3),
                new QuestCatalog.Goal("explore_forest","Sektory lasu","OAK_SAPLING",2));
        Member member=new Member();member.player=player.toString();member.progress.put("explore_any",1);member.progress.put("explore_forest",1);
        job.members.add(member);
        return new Board(account,job,Appearance.EMPTY);
    }
    private String event(String goal){return jobId+":"+player+":"+world+":-1:2:"+goal;}

    @Test void onlyJournalConfirmedSectorIsVisited(){
        var view=CartographerProgress.fromJournal(board(),player,List.of(event("explore_any")));
        assertTrue(view.visited(sector));
        assertFalse(view.visited(new CartographerProgress.Sector(world,0,2)));
        assertEquals(List.of("Nowe sektory"),view.labels(sector));
    }
    @Test void aggregateCounterAloneDoesNotTurnAnyTileGreen(){
        var view=CartographerProgress.fromJournal(board(),player,List.of());
        assertEquals(1,view.progress().get("explore_any"));
        assertFalse(view.visited(sector));assertTrue(view.credited().isEmpty());
    }
    @Test void partnerAndPreviousJobEventsAreNotMyCredits(){
        String partner=event("explore_any").replace(player.toString(),UUID.randomUUID().toString());
        String previous=event("explore_any").replace(jobId,UUID.randomUUID().toString());
        var view=CartographerProgress.fromJournal(board(),player,List.of(partner,previous));
        assertFalse(view.visited(sector));
    }
    @Test void identicalCoordinatesInAnotherWorldAreNotVisited(){
        var view=CartographerProgress.fromJournal(board(),player,List.of(event("explore_any")));
        assertFalse(view.visited(new CartographerProgress.Sector(UUID.randomUUID(),-1,2)));
    }
    @Test void malformedSourcesAndUnassignedGoalsAreIgnored(){
        var view=CartographerProgress.fromJournal(board(),player,Arrays.asList(null,"invalid",
                event("mine_STONE"),event("explore_any")+":extra",
                event("explore_any").replace(":-1:2:",":-01:2:"),
                event("explore_any").replace(world.toString(),"not-a-world"),
                event("explore_any").replace(":-1:2:",":2147483648:2:")));
        assertTrue(view.credited().isEmpty());
    }
    @Test void partialCreditDoesNotClaimTheOtherBiomeWasCompleted(){
        var view=CartographerProgress.fromJournal(board(),player,List.of(event("explore_any")));
        assertEquals(Set.of("explore_any"),view.credited().get(sector));
        assertFalse(view.labels(sector).contains("Sektory lasu"));
    }
    @Test void noOverlayWithoutAnActiveOwnedCartographerJob(){
        assertFalse(CartographerProgress.active(null,player));
        var b=board();b.job().patron="gornik";assertNull(CartographerProgress.fromJournal(b,player,List.of(event("explore_any"))));
        b=board();b.job().state="DONE";assertFalse(CartographerProgress.active(b,player));
        b=board();b.account().pending="operation";assertFalse(CartographerProgress.active(b,player));
        b=board();b.account().active="other";assertFalse(CartographerProgress.active(b,player));
        b=board();b.job().members.clear();assertFalse(CartographerProgress.active(b,player));
        assertFalse(CartographerProgress.active(board(),UUID.randomUUID()));
    }
    @Test void snapshotCannotMutateTheQuestOrItsCreditedSets(){
        var b=board();var view=CartographerProgress.fromJournal(b,player,List.of(event("explore_any")));
        b.job().member(player).progress.clear();
        assertEquals(1,view.progress().get("explore_any"));
        assertThrows(UnsupportedOperationException.class,()->view.progress().put("explore_any",99));
        assertThrows(UnsupportedOperationException.class,()->view.credited().clear());
        assertThrows(UnsupportedOperationException.class,()->view.credited().get(sector).clear());
        assertThrows(UnsupportedOperationException.class,()->view.goals().clear());
    }
    @Test void duplicateRowsDoNotInventExtraLocations(){
        var view=CartographerProgress.fromJournal(board(),player,List.of(event("explore_any"),event("explore_any"),event("explore_forest")));
        assertEquals(1,view.credited().size());assertEquals(2,view.labels(sector).size());
    }
    @Test void coopRequirementsAndZeroCountersAreRespected(){
        var b=board();var member=b.job().member(player);
        member.required=Map.of("explore_any",1,"explore_forest",1);member.progress.put("explore_forest",0);
        var view=CartographerProgress.fromJournal(b,player,List.of(event("explore_any"),event("explore_forest")));
        assertEquals(1,view.goals().getFirst().target());
        assertEquals(List.of("Nowe sektory"),view.labels(sector));
    }
}
