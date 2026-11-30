package pl.lokos.core.border;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class NpcMapPlacementTest {
    private final NpcMapProjection.Facing south=new NpcMapProjection.Facing(0,1);
    @Test void findsSpaceInFrontOfACliffBeyondTheOldFourBlockSearch(){
        var found=NpcMapPlacement.find(.5,64,.5,.5,10.5,south,-64,320,a->a.z()>=5.5&&a.y()==70.5);
        assertNotNull(found);assertEquals(5.5,found.z());assertEquals(70.5,found.y());
    }
    @Test void canRaiseTheMapAboveAnOverhangWithoutClippingTheNpcLabel(){
        var found=NpcMapPlacement.find(.5,64,.5,.5,8.5,south,-64,320,a->a.y()>=82.5);
        assertNotNull(found);assertTrue(found.y()-1.5>=67.75);
    }
    @Test void neverPlacesTheVisiblePlaneBehindACloseViewer(){
        AtomicInteger checked=new AtomicInteger();
        var found=NpcMapPlacement.find(.5,64,.5,.5,2.1,south,-64,320,a->{
            checked.incrementAndGet();assertTrue(a.z()-.46875<2.1);return a.z()>4;
        });
        assertNull(found);assertTrue(checked.get()>0);assertTrue(checked.get()<=11*13*5);
    }
    @Test void scansOtherPositionsWhenTheFirstOneIsUnloadedOrOccluded(){
        var found=NpcMapPlacement.find(15.5,64,15.5,15.5,24.5,south,-64,320,a->a.x()<15&&a.y()<80);
        assertNotNull(found);assertEquals(14.5,found.x());
    }
}
