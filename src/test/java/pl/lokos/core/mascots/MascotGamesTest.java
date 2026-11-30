package pl.lokos.core.mascots;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.mascots.MascotRules.*;
class MascotGamesTest {
    @Test void roundsVaryAndFinalSprintIsMoreValuableWithoutIncreasingTokenBudget(){
        assertEquals(54,MascotGames.budget(EventKind.TAG));assertEquals(90,MascotGames.budget(EventKind.PARTY));
        assertEquals(3,new HashSet<>(List.of(MascotGames.task(0),MascotGames.task(1),MascotGames.task(2))).size());
        assertEquals(1,MascotGames.points(EventKind.TAG,0,1));assertEquals(9,MascotGames.points(EventKind.TAG,2,3));
        assertEquals(18,MascotGames.points(EventKind.TAG,38,3));assertEquals(6,MascotGames.points(EventKind.PARTY,0,99));
    }
    @Test void targetsResumeAtTheSamePhaseAndNeverDependOnGlobalTicks(){
        var p=MascotGames.tagPoint(4,4200);assertEquals(p,MascotGames.tagPoint(4,4200));
        assertNotEquals(p,MascotGames.tagPoint(4,4400));
        for(int i=0;i<54;i++)for(int t=0;t<12000;t+=1000){
            var at=MascotGames.tagPoint(i,t);assertTrue(Math.hypot(at.x(),at.z())<6);assertTrue(at.y()>.5&&at.y()<1.2);
        }
    }
    @Test void holdingSneakStandingStillTeleportingAndStaleSamplesDoNotEarnPartyPoints(){
        var m=new MascotGames.Movement();var p=new MascotGames.Point(0,65,0);
        assertFalse(m.sample(MascotGames.PartyTask.DANCE,p,true,100,true));
        assertFalse(m.sample(MascotGames.PartyTask.DANCE,p,true,200,true));
        assertFalse(m.sample(MascotGames.PartyTask.RUN,p,true,300,true));
        assertFalse(m.sample(MascotGames.PartyTask.JUMP,new MascotGames.Point(0,80,0),false,400,true));
        assertFalse(m.sample(MascotGames.PartyTask.JUMP,new MascotGames.Point(0,80.4,0),false,1400,true));
    }
    @Test void jumpAndSneakRequireTheBeatAndRunRequiresRealMotion(){
        var m=new MascotGames.Movement();var p=new MascotGames.Point(0,65,0);m.sample(MascotGames.PartyTask.DANCE,p,false,100,false);
        assertTrue(m.sample(MascotGames.PartyTask.DANCE,p,true,200,true));
        assertFalse(m.sample(MascotGames.PartyTask.JUMP,new MascotGames.Point(0,65.4,0),false,300,false));
        assertTrue(m.sample(MascotGames.PartyTask.JUMP,new MascotGames.Point(0,65.7,0),false,400,true));
        assertTrue(m.sample(MascotGames.PartyTask.RUN,new MascotGames.Point(.2,65.7,0),false,500,false));
        assertTrue(MascotGames.beatWindow(250));assertTrue(MascotGames.beatWindow(3050));assertFalse(MascotGames.beatWindow(1900));
    }
    @Test void ambientCallsAreSparseAndBothActorsShareAListenerLimiter(){
        var sounds=new MascotSoundscape();var actor=UUID.randomUUID();var listener=UUID.randomUUID();var random=new Random(1);
        assertFalse(sounds.ambientDue(actor,0,random));for(long t=1;t<12000;t+=100)assertFalse(sounds.ambientDue(actor,t,random));
        assertTrue(sounds.ambientDue(actor,28001,random));assertFalse(sounds.ambientDue(actor,28002,random));
        assertTrue(sounds.listener(listener,1000,true));assertFalse(sounds.listener(listener,1200,true));assertTrue(sounds.listener(listener,1650,false));
        assertNotEquals(MascotSoundscape.ambient(true,0).sound(),MascotSoundscape.ambient(false,0).sound());
    }
}
