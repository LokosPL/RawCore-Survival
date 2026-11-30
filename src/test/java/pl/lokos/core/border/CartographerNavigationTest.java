package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CartographerNavigationTest {
    private final WorldMapBounds.Sector bounds=new WorldMapBounds.Sector(0,127,0,127);

    @Test void cardinalBearingsUseMinecraftAxes(){
        assertTrue(CartographerNavigation.guide(64,-100,bounds).direction().startsWith("S •"));
        assertTrue(CartographerNavigation.guide(64,200,bounds).direction().startsWith("N •"));
        assertTrue(CartographerNavigation.guide(-100,64,bounds).direction().startsWith("E •"));
        assertTrue(CartographerNavigation.guide(200,64,bounds).direction().startsWith("W •"));
    }
    @Test void diagonalBearingsAreNotReversed(){
        assertTrue(CartographerNavigation.guide(-100,-100,bounds).direction().startsWith("SE •"));
        assertTrue(CartographerNavigation.guide(200,-100,bounds).direction().startsWith("SW •"));
        assertTrue(CartographerNavigation.guide(-100,200,bounds).direction().startsWith("NE •"));
        assertTrue(CartographerNavigation.guide(200,200,bounds).direction().startsWith("NW •"));
    }
    @Test void distanceIsToSectorNotAnInventedRouteOrItsCenter(){
        var guide=CartographerNavigation.guide(-10,64,bounds);
        assertEquals(0.5,guide.x());assertEquals(64,guide.z());assertEquals(11,guide.distance());
        assertFalse(guide.inside());
    }
    @Test void everyPointInsideInclusiveBlockBoundsIsAlreadyInTheSector(){
        for(double x:new double[]{0,0.25,64,127.999}){
            var guide=CartographerNavigation.guide(x,0.25,bounds);
            assertTrue(guide.inside());assertEquals(0,guide.distance());
        }
        assertFalse(CartographerNavigation.guide(128,64,bounds).inside());
    }
    @Test void negativeSectorsUseActualFloorDividedBounds(){
        var negative=WorldMapBounds.sector(-1,-1,0,0,3000);
        assertEquals(-256,negative.minX());assertEquals(-1,negative.maxX());
        var guide=CartographerNavigation.guide(0.5,0.5,negative);
        assertEquals(-0.5,guide.x());assertEquals(-0.5,guide.z());assertEquals(2,guide.distance());
        assertTrue(guide.direction().startsWith("NW •"));
    }
    @Test void targetIsClippedToTheRealUnlockedBorder(){
        var clipped=WorldMapBounds.sector(5,0,0,0,3000);
        assertEquals(1499,clipped.maxX());
        var guide=CartographerNavigation.guide(1600,64,clipped);
        assertEquals(1499.5,guide.x());assertEquals(101,guide.distance());
    }
    @Test void hardWorldLimitAlsoClipsTheDestination(){
        var clipped=WorldMapBounds.sector(58,0,0,0,60000);
        assertEquals(14999,clipped.maxX());
        assertEquals(14999.5,CartographerNavigation.guide(16000,64,clipped).x());
    }
    @Test void invalidOrUnavailableTargetsFailClosed(){
        assertThrows(IllegalArgumentException.class,()->CartographerNavigation.guide(0,0,new WorldMapBounds.Sector(1,0,1,0)));
        assertThrows(IllegalArgumentException.class,()->CartographerNavigation.guide(Double.NaN,0,bounds));
        assertThrows(IllegalArgumentException.class,()->CartographerNavigation.guide(0,Double.POSITIVE_INFINITY,bounds));
        assertThrows(IllegalArgumentException.class,()->CartographerNavigation.guide(0,0,null));
    }
}
