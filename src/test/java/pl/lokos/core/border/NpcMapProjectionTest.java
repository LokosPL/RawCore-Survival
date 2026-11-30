package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NpcMapProjectionTest {
    @Test void allCardinalBoardsUseTheSameUnmirroredPixelCoordinates(){
        for(float yaw:new float[]{0,90,180,270,-90,450}){
            var face=NpcMapProjection.Facing.yaw(yaw);
            var middle=hit(face,0,0,4,20);
            assertNotNull(middle);assertEquals(192,middle.x());assertEquals(192,middle.y());
            assertEquals(4,middle.distance(),.00001);
            var northWest=hit(face,-1.499,1.499,4,20);
            assertNotNull(northWest);assertEquals(0,northWest.x());assertEquals(0,northWest.y());
            var southEast=hit(face,1.499,-1.499,4,20);
            assertNotNull(southEast);assertEquals(383,southEast.x());assertEquals(383,southEast.y());
        }
    }

    @Test void nineMapsMeetExactlyAtTheir128PixelSeams(){
        var face=NpcMapProjection.Facing.yaw(0);
        assertEquals(128,hit(face,-.5,0,4,20).x());
        assertEquals(256,hit(face,.5,0,4,20).x());
        assertEquals(128,hit(face,0,.5,4,20).y());
        assertEquals(256,hit(face,0,-.5,4,20).y());
    }

    @Test void backSideParallelRaysAndPixelsOutsideTheActualBoardAreRejected(){
        var face=NpcMapProjection.Facing.yaw(0);
        assertNull(NpcMapProjection.hit(0,0,0,face,0,0,-4,0,0,1,20));
        assertNull(NpcMapProjection.hit(0,0,0,face,0,0,4,1,0,0,20));
        assertNull(hit(face,1.5,0,4,20));assertNull(hit(face,0,-1.5,4,20));
        assertNull(hit(face,0,0,21,20));
        assertNull(NpcMapProjection.hit(0,0,0,face,Double.NaN,0,4,0,0,-1,20));
    }

    private static NpcMapProjection.Hit hit(NpcMapProjection.Facing face,double right,double up,double distance,double range){
        return NpcMapProjection.hit(0,0,0,face,face.x()*distance+face.z()*right,up,
                face.z()*distance-face.x()*right,-face.x(),0,-face.z(),range);
    }
}
