package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class MapWaypointProjectionTest {
    @Test void remoteDestinationUsesTwentyFourLoadedRangeCoordinatesWithReadableScale(){
        var marker=MapWaypointProjection.marker(100,70,100,15100,100,24);
        assertEquals(124,marker.x(),.0001);assertEquals(72.75,marker.y(),.0001);assertEquals(100,marker.z(),.0001);
        assertEquals(24,marker.horizontalRange(),.0001);assertEquals(2,marker.scale(),.0001);
        assertTrue(marker.x()<200,"The world marker must not be spawned 15 km away");
        var shortRange=MapWaypointProjection.marker(100,70,100,15100,100,6);
        assertEquals(106,shortRange.x(),.0001);assertEquals(.65,shortRange.scale(),.0001);
    }
    @Test void headingArrowGuidesWhenTheDestinationIsOutsideTheCameraView(){
        assertEquals("↑",MapWaypointProjection.bearing(0,1000,0).arrow());
        assertEquals("↓",MapWaypointProjection.bearing(0,-1000,0).arrow());
        assertEquals("N",MapWaypointProjection.bearing(0,-1000,0).cardinal());
        assertEquals("←",MapWaypointProjection.bearing(1000,0,0).arrow());
        assertEquals("E",MapWaypointProjection.bearing(1000,0,0).cardinal());
        assertEquals("↑",MapWaypointProjection.bearing(1000,0,-90).arrow());
        assertEquals("↑",MapWaypointProjection.bearing(1000,0,270).arrow());
        assertEquals("↗",MapWaypointProjection.bearing(-1000,1000,0).arrow());
    }
    @Test void crossWorldAndAuthenticationCannotProduceAFalsePath(){
        UUID survival=UUID.randomUUID(),nether=UUID.randomUUID();
        assertTrue(MapWaypointProjection.visibleWorld(survival,survival,true));
        assertFalse(MapWaypointProjection.visibleWorld(nether,survival,true));
        assertFalse(MapWaypointProjection.visibleWorld(survival,survival,false));
        assertFalse(MapWaypointProjection.visibleWorld(null,null,true));
    }
    @Test void progressCannotOverflowOrBecomeNegativeWhenPlayerWalksAway(){
        assertEquals(.03,MapWaypointProjection.progress(1000,1000),.0001);
        assertEquals(.5,MapWaypointProjection.progress(1000,500),.0001);
        assertEquals(1,MapWaypointProjection.progress(1000,0),.0001);
        assertEquals(.03,MapWaypointProjection.progress(1000,Long.MAX_VALUE),.0001);
    }
    @Test void invalidCoordinatesAndRangesCannotReachEntitySpawn(){
        assertThrows(IllegalArgumentException.class,()->MapWaypointProjection.marker(0,70,0,0,0,24));
        assertThrows(IllegalArgumentException.class,()->MapWaypointProjection.marker(Double.NaN,70,0,100,100,24));
        assertThrows(IllegalArgumentException.class,()->MapWaypointProjection.marker(0,70,0,100,100,30));
        assertThrows(IllegalArgumentException.class,()->MapWaypointProjection.bearing(0,0,0));
        assertThrows(IllegalArgumentException.class,()->MapWaypointProjection.bearing(100,0,Float.POSITIVE_INFINITY));
    }
}
