package pl.lokos.core.border;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static pl.lokos.core.border.MapWaypointPolicy.Notice.*;

class MapWaypointPolicyTest {
    @Test void approachHappensOutsideTheSectorAtThePublishedDistanceBoundary(){
        assertEquals(NONE,MapWaypointPolicy.notice(193,false,false,false));
        assertEquals(APPROACH,MapWaypointPolicy.notice(192,false,false,false));
        assertEquals(APPROACH,MapWaypointPolicy.notice(1,false,false,false));
        assertEquals(NONE,MapWaypointPolicy.notice(0,false,false,false));
        assertEquals(NONE,MapWaypointPolicy.notice(-1,false,false,false));
        assertEquals(NONE,MapWaypointPolicy.notice(Long.MAX_VALUE,false,false,false));
    }

    @Test void oneJourneyAnnouncesApproachAndArrivalOnceEvenAfterLeavingAndReturning(){
        boolean approached=false,arrived=false;int nearMessages=0,arrivalMessages=0;
        long[] distances={800,192,191,30,1,0,0,60,0};
        boolean[] inside={false,false,false,false,false,true,true,false,true};
        for(int i=0;i<distances.length;i++){
            var notice=MapWaypointPolicy.notice(distances[i],inside[i],approached,arrived);
            if(notice==APPROACH){approached=true;nearMessages++;}
            if(notice==ARRIVAL){arrived=true;arrivalMessages++;}
        }
        assertEquals(1,nearMessages);assertEquals(1,arrivalMessages);
        assertEquals(NONE,MapWaypointPolicy.notice(40,false,true,true));
        assertEquals(NONE,MapWaypointPolicy.notice(0,true,true,true));
    }

    @Test void enteringTheSelectedSectorDirectlyAnnouncesArrivalWithoutAFakeApproach(){
        assertEquals(ARRIVAL,MapWaypointPolicy.notice(0,true,false,false));
        assertEquals(ARRIVAL,MapWaypointPolicy.notice(0,true,true,false));
        assertEquals(NONE,MapWaypointPolicy.notice(0,true,false,true));
    }

    @Test void waypointCoordinatesMustBeInsideBothTheUnlockedBorderAndTheThirtyThousandCap(){
        var small=AtlasProjection.of(0,0,3000);
        var full=AtlasProjection.of(0,0,30000);
        assertTrue(MapWaypointPolicy.validSector(-6,5,small));
        assertFalse(MapWaypointPolicy.validSector(-7,0,small));assertFalse(MapWaypointPolicy.validSector(6,0,small));
        assertTrue(MapWaypointPolicy.validSector(-59,58,full));
        for(int edge:new int[]{-60,59,Integer.MIN_VALUE,Integer.MAX_VALUE}){
            assertFalse(MapWaypointPolicy.validSector(edge,0,full));
            assertFalse(MapWaypointPolicy.validSector(0,edge,full));
        }
        var fractional=AtlasProjection.of(-0.25,-0.25,256);
        assertFalse(MapWaypointPolicy.validSector(-2,0,fractional),"A fractional border sliver contains no block in that sector");
    }
}
