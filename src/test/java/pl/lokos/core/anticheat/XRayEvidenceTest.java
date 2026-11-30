package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class XRayEvidenceTest {
    @Test void tunnellingStraightToHiddenDiamondsAlerts(){
        var x=new XRayEvidence();UUID p=UUID.randomUUID();long t=1_000_000;
        XRayEvidence.Hit hit=null;
        for(int i=0;i<10;i++){
            for(int s=0;s<10;s++)x.stone(p,t+=500);
            var h=x.rare(p,t+=500,true);
            if(h!=null)hit=h;
        }
        assertNotNull(hit);
        assertTrue(hit.ratio()>=XRayEvidence.MIN_RATIO);
        assertTrue(hit.hiddenRare()>=XRayEvidence.MIN_HIDDEN_RARE);
    }
    @Test void normalMiningNeverAlerts(){
        var x=new XRayEvidence();UUID p=UUID.randomUUID();long t=1_000_000;
        for(int i=0;i<400;i++){
            assertNull(x.stone(p,t+=500));
            if(i%100==0)assertNull(x.rare(p,t+=500,true)); // 1% hidden ore is normal
        }
    }
    @Test void exposedOreIsIgnoredEvenWhenFrequent(){
        var x=new XRayEvidence();UUID p=UUID.randomUUID();long t=1_000_000;
        for(int i=0;i<200;i++){
            x.stone(p,t+=500);
            assertNull(x.rare(p,t+=500,false));
        }
    }
    @Test void fewStoneBlocksDoNotAlertAndAlertHasCooldown(){
        var x=new XRayEvidence();UUID p=UUID.randomUUID();long t=1_000_000;
        for(int i=0;i<8;i++)assertNull(x.rare(p,t+=500,true)); // no stone baseline yet
        var y=new XRayEvidence();int alerts=0;
        for(int i=0;i<12;i++){
            for(int s=0;s<10;s++)y.stone(p,t+=500);
            if(y.rare(p,t+=500,true)!=null)alerts++;
        }
        assertEquals(1,alerts);
    }
    @Test void windowExpires(){
        var x=new XRayEvidence();UUID p=UUID.randomUUID();long t=1_000_000;
        for(int s=0;s<60;s++)x.stone(p,t+=500);
        for(int i=0;i<4;i++)assertNull(x.rare(p,t+=500,true));
        t+=XRayEvidence.WINDOW_MS+1;
        assertNull(x.rare(p,t,true));
    }
}
