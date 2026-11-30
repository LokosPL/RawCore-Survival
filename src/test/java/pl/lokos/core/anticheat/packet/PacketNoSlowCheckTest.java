package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketNoSlowCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean sprint,long grace){
        var motion=new PacketPlayerData.MotionFrame(.1,.6,1,sprint,true,
                false,false,true,.6,true);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                true,false,0,false,false,0,64,0,true,false,motion);
    }
    @Test void noSlowWithConsumableOrBowRaisesVlAfterFiveTicks(){
        var c=new PacketNoSlowCheck();var cfg=PacketAcSettings.motionDefaults("NOSLOW");
        c.startUse(1);
        boolean alert=false;
        for(int t=1;t<=40;t++)
            alert|=(c.tick(frame(t,50,true,0),cfg,.3,0,true,true)
                    &PacketNoSlowCheck.ALERT)!=0;
        assertTrue(c.vl()>20);assertTrue(alert);
    }
    @Test void legalSlowUseWithPing200DoesNotFlag(){
        var c=new PacketNoSlowCheck();var cfg=PacketAcSettings.motionDefaults("NOSLOW");
        c.startUse(1);
        for(int t=1;t<=30;t++)
            assertEquals(0,c.tick(frame(t,200,false,0),cfg,.03,0,true,true));
        c.release();
        for(int t=31;t<=80;t++)
            assertEquals(0,c.tick(frame(t,200,true,0),cfg,.3,0,true,true));
        assertEquals(0,c.vl());
    }
    @Test void slotChangeAndLagGraceResetUseState(){
        var c=new PacketNoSlowCheck();var cfg=PacketAcSettings.motionDefaults("NOSLOW");
        c.startUse(1);c.release();
        assertEquals(0,c.tick(frame(2,200,true,0),cfg,.8,0,true,true));
        c.startUse(3);
        assertEquals(0,c.tick(frame(3,500,true,41),cfg,1,0,true,true));
        assertFalse(c.active());
        assertEquals(0,c.vl());
    }
}
