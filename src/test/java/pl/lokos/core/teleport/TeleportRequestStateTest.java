package pl.lokos.core.teleport;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.lokos.core.teleport.TeleportRequestState.Refusal;

/** /ac tpa stops players, never the team, and one player can be stopped without the others. */
class TeleportRequestStateTest {
    private final UUID ala=UUID.randomUUID(),ola=UUID.randomUUID();
    @Test void everybodyMaySendRequestsByDefault(){
        var state=new TeleportRequestState();assertFalse(state.closed());assertEquals(Refusal.NONE,state.refusal(ala,false));state.validate();
    }
    @Test void switchedOffForAllItStillWorksForTheTeam(){
        var closed=new TeleportRequestState().withClosed(true);
        assertEquals(Refusal.EVERYBODY,closed.refusal(ala,false));assertEquals(Refusal.NONE,closed.refusal(ala,true));
        assertEquals(Refusal.NONE,closed.withClosed(false).refusal(ala,false));
    }
    @Test void onePlayerCanBeStoppedAloneAndStaysStoppedAfterTheOthersGetItBack(){
        var one=new TeleportRequestState().withBlocked(ala,"Ala",true);
        assertEquals(Refusal.PLAYER,one.refusal(ala,false));assertEquals(Refusal.NONE,one.refusal(ola,false));
        var back=one.withClosed(true).withClosed(false);assertEquals(Refusal.PLAYER,back.refusal(ala,false));
        assertEquals(Refusal.NONE,back.withBlocked(ala,"Ala",false).refusal(ala,false));
    }
    @Test void theSettingSurvivesTheDatabaseAndBrokenDataDoesNotPass(){
        var gson=new com.google.gson.Gson();var saved=gson.fromJson(gson.toJson(new TeleportRequestState().withClosed(true).withBlocked(ala,"Ala",true)),TeleportRequestState.class);saved.validate();
        assertTrue(saved.closed());assertTrue(saved.blocked(ala));
        var empty=gson.fromJson("{}",TeleportRequestState.class);empty.validate();assertFalse(empty.closed());assertFalse(empty.blocked(ala));
        assertThrows(IllegalArgumentException.class,()->gson.fromJson("{\"blocked\":{\"nie-uuid\":\"Ala\"}}",TeleportRequestState.class).validate());
        assertThrows(IllegalArgumentException.class,()->new TeleportRequestState().withBlocked(ala,"zły nick",true));
    }
}
