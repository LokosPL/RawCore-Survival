package pl.lokos.core.region;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SpawnTrailShowTest {
    @Test void automaticShowsStartWithoutAnyCommandAndReturnToWalking(){
        for(var kind:SpawnTrailRepository.Kind.values()){
            var show=new SpawnTrailShow(100);
            assertTrue(show.frame(kind,100).walking());
            assertEquals(SpawnTrailShow.Phase.CHARGE,show.frame(kind,340).phase());
            assertEquals(SpawnTrailShow.Phase.DANCE,show.frame(kind,380).phase());
            assertEquals(SpawnTrailShow.Phase.FINALE,show.frame(kind,540).phase());
            assertTrue(show.frame(kind,660).walking());
        }
    }
    @Test void bothKindsGetDistinctBoundedEffectsWithoutSpawningWorldEntities(){
        for(var kind:SpawnTrailRepository.Kind.values()){
            var show=new SpawnTrailShow(0);var phases=EnumSet.noneOf(SpawnTrailShow.Phase.class);
            for(int tick=0;tick<1120;tick+=2){
                var frame=show.frame(kind,tick);phases.add(frame.phase());
                assertTrue(frame.dots().size()<=SpawnTrailShow.MAX_DOTS);
                for(var dot:frame.dots()){
                    assertTrue(Double.isFinite(dot.x())&&Double.isFinite(dot.y())&&Double.isFinite(dot.z()));
                    assertTrue(Math.abs(dot.x())<=2.1&&Math.abs(dot.z())<=2.1&&dot.y()>=0&&dot.y()<3.3);
                }
            }
            assertEquals(5,phases.size());
            assertTrue(show.frame(kind,300).dots().stream().anyMatch(d->d.style()==(kind==SpawnTrailRepository.Kind.GOLEM?SpawnTrailShow.Style.COPPER:SpawnTrailShow.Style.JADE)));
        }
    }
    @Test void celebrationIsTemporaryAndDoesNotChangeRewardRules(){
        var show=new SpawnTrailShow(0);show.celebrate(25);
        assertEquals(SpawnTrailShow.Phase.CELEBRATE,show.frame(SpawnTrailRepository.Kind.GOLEM,25).phase());
        assertTrue(show.frame(SpawnTrailRepository.Kind.GOLEM,225).walking());
    }
    @Test void originalMelodyFitsNoteBlockPitchRangeAndContainsVariation(){
        Set<Integer> notes=new HashSet<>();
        for(int beat=0;beat<64;beat++){
            int note=SpawnTrailShow.note(beat);notes.add(note);
            assertEquals(note,SpawnTrailShow.note(beat+32));
            if(note>=0)assertTrue(SpawnTrailShow.pitch(note)>=.5&&SpawnTrailShow.pitch(note)<=2);
        }
        assertTrue(notes.size()>8);assertTrue(notes.contains(-1));
    }
    @Test void briefViewerAbsenceIsKeptAndChunkUnloadDoesNotForceLoad(){
        var presence=new SpawnTrailPresence(0);
        assertTrue(presence.retain(true,true,0));
        assertTrue(presence.retain(false,true,1000));
        assertTrue(presence.retain(true,true,1100));
        assertTrue(presence.retain(false,true,2299));
        assertFalse(presence.retain(false,true,2300));
        assertFalse(presence.retain(true,false,2400));
    }
    @Test void blockedRouteCanReverseAndLongRouteCanStartAtClosestSavedPoint(){
        var cursor=new SpawnTrailCursor();cursor.startAt(3,6);cursor.reverse(6);assertEquals(2,cursor.index());
        cursor.startAt(5,6);cursor.advance(6);assertEquals(4,cursor.index());
        cursor.startAt(0,6);cursor.reverse(6);assertEquals(1,cursor.index());
    }
}
