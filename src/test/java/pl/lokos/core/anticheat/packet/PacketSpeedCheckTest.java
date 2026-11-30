package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketSpeedCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,double tps,boolean ground){
        var motion=new PacketPlayerData.MotionFrame(.1,.6,1,true,true);
        return new PacketPlayerData.WorldFrame(tick,0,ping,tps,false,false,
                ground,false,0,false,false,0,64,0,true,false,motion);
    }
    @Test void legalSprintAtPing200DoesNotFlag(){
        var check=new PacketSpeedCheck();
        for(int tick=1;tick<=120;tick++){
            var result=check.tick(frame(tick,200,20,true),
                    PacketAcSettings.motionDefaults("SPEED"),
                    PacketAcSettings.motionDefaults("BHOP"),.24,0,true,true,false,true);
            assertEquals(0,result.speedFlags());assertEquals(0,result.bhopFlags());
        }
    }
    @Test void cheatSpeedRaisesVlAndMitigates(){
        var check=new PacketSpeedCheck();boolean alert=false,mitigate=false;
        for(int tick=1;tick<=45;tick++){
            var result=check.tick(frame(tick,50,20,true),
                    PacketAcSettings.motionDefaults("SPEED"),
                    PacketAcSettings.motionDefaults("BHOP"),.9,0,true,true,false,true);
            alert|=(result.speedFlags()&PacketFlyCheck.ALERT)!=0;
            mitigate|=(result.speedFlags()&PacketFlyCheck.MITIGATE)!=0;
        }
        assertTrue(check.speedVl()>25);assertTrue(alert);assertTrue(mitigate);
    }
    @Test void highPingAndLowTpsWidenButDoNotDisableCheck(){
        var check=new PacketSpeedCheck();
        for(int tick=1;tick<=12;tick++)
            check.tick(frame(tick,500,17,true),PacketAcSettings.motionDefaults("SPEED"),
                    PacketAcSettings.motionDefaults("BHOP"),.21,0,true,true,false,true);
        assertEquals(0,check.speedVl());
        for(int tick=13;tick<=30;tick++)
            check.tick(frame(tick,500,17,true),PacketAcSettings.motionDefaults("SPEED"),
                    PacketAcSettings.motionDefaults("BHOP"),1.3,0,true,true,false,true);
        assertTrue(check.speedVl()>0);
    }
}
