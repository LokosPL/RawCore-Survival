package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketStepCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,double step,long grace){
        var motion=new PacketPlayerData.MotionFrame(.1,.6,1,false,true,
                false,false,true,step);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                true,false,0,false,false,0,64,0,true,false,motion);
    }
    @Test void highStepWithoutJumpAddsThreeVl(){
        var check=new PacketStepCheck();var cfg=PacketAcSettings.motionDefaults("STEP");
        assertEquals(0,check.tick(frame(1,50,.6,0),cfg,0,false,true,true,true));
        int flags=check.tick(frame(2,50,.6,0),cfg,1.2,false,true,true,true);
        assertTrue((flags&PacketStepCheck.VIOLATION)!=0);
        assertEquals(3,check.vl());
        check.tick(frame(3,50,.6,0),cfg,0,false,true,true,true);
        check.tick(frame(4,50,.6,0),cfg,1.2,false,true,true,true);
        assertTrue(check.vl()>=5);
    }
    @Test void legalStepAndJumpPing200DoNotFlag(){
        var check=new PacketStepCheck();var cfg=PacketAcSettings.motionDefaults("STEP");
        for(int t=1;t<=40;t++){
            assertEquals(0,check.tick(frame(t,200,.6,0),cfg,.55,false,true,true,true));
            assertEquals(0,check.tick(frame(t+50,200,.6,0),cfg,1.1,true,true,true,true));
        }
        assertEquals(0,check.vl());
    }
    @Test void delayedPositionsAndTeleportGraceIgnored(){
        var check=new PacketStepCheck();var cfg=PacketAcSettings.motionDefaults("STEP");
        for(int t=1;t<=40;t++)
            assertEquals(0,check.tick(frame(t,200,.6,41),cfg,2,false,true,true,true));
        assertEquals(0,check.tick(frame(41,200,.6,41),cfg,2,false,true,false,true));
        assertEquals(0,check.vl());
    }
}
