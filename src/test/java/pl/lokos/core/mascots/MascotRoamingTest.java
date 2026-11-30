package pl.lokos.core.mascots;

import org.junit.jupiter.api.Test;
import pl.lokos.core.region.SpawnTrailRepository.Point;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MascotRoamingTest {
    @Test void routeCorridorCoversSegmentsCornersAndRepeatedPoints(){
        var points=List.of(new Point(0,65,0),new Point(10,65,0),new Point(10,65,10));
        assertEquals(0,MascotRoaming.distanceToRoute(5.5,.5,points),.00001);
        assertEquals(2.5,MascotRoaming.distanceToRoute(5.5,3,points),.00001);
        assertEquals(4,MascotRoaming.distanceToRoute(5.5,-3.5,points),.00001);
        assertEquals(0,MascotRoaming.distanceToRoute(.5,.5,List.of(points.getFirst(),points.getFirst())),.00001);
    }
    @Test void twoStableMascotIdentitiesDoNotChangeAcrossRestart(){
        assertNotEquals(MascotRules.mascot("spawn",0),MascotRules.mascot("spawn",1));
        assertEquals(MascotRules.mascot("spawn",0),MascotRules.mascot("spawn",0));
        assertThrows(IllegalArgumentException.class,()->MascotRules.mascot("spawn",2));
    }
}
