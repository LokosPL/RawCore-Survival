package pl.lokos.core.anticheat.packet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketForcefieldCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace){
        var boxes=List.of(
          new PacketPlayerData.TargetBox(1,tick,-.3,64,2.7,.3,66,3.3),
          new PacketPlayerData.TargetBox(2,tick,2.7,64,-.3,3.3,66,.3),
          new PacketPlayerData.TargetBox(3,tick,-3.3,64,-.3,-2.7,66,.3));
        var c=new PacketPlayerData.CombatFrame(true,0,65,0,3,false,false,false,boxes);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,c);
    }
    @Test void threeTargetsWideAnglesRaiseVl(){
        var check=new PacketForcefieldCheck();var cfg=PacketAcSettings.motionDefaults("FORCEFIELD");
        for(int t=1;t<=30;t++)check.attack(f(t,50,0),cfg,t%3+1,true);
        assertTrue(check.vl()>=5);
    }
    @Test void legitimateSingleTarget200msStaysClean(){
        var check=new PacketForcefieldCheck();var cfg=PacketAcSettings.motionDefaults("FORCEFIELD");
        for(int t=1;t<=50;t++)assertEquals(0,check.attack(f(t,200,0),cfg,1,true));
        assertEquals(0,check.vl());
    }
    @Test void lagGraceResetsWindow(){
        var check=new PacketForcefieldCheck();var cfg=PacketAcSettings.motionDefaults("FORCEFIELD");
        for(int t=1;t<=40;t++)assertEquals(0,check.attack(f(t,500,41),cfg,t%3+1,true));
    }
}
