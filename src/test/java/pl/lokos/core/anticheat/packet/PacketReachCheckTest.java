package pl.lokos.core.anticheat.packet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketReachCheckTest {
    private PacketPlayerData.WorldFrame f(int t,int ping,double dist,long grace){
        var box=new PacketPlayerData.TargetBox(42,t,-.3,64,dist-.3,.3,65.8,dist+.3);
        var combat=new PacketPlayerData.CombatFrame(true,0,65.62,0,3,false,false,
                false,List.of(box));
        return new PacketPlayerData.WorldFrame(t,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,combat);
    }
    @Test void reachCheatRaisesVl(){
        var c=new PacketReachCheck();var cfg=PacketAcSettings.motionDefaults("REACH");
        for(int t=1;t<=15;t++)c.attack(f(t,50,5.0,0),cfg,42,true);
        assertTrue(c.vl()>=10);
    }
    @Test void legitTwoHundredRttStaysClean(){
        var c=new PacketReachCheck();var cfg=PacketAcSettings.motionDefaults("REACH");
        for(int t=1;t<=40;t++)assertEquals(0,c.attack(f(t,200,3.0,0),cfg,42,true));
        assertEquals(0,c.vl());
    }
    @Test void lagGraceSuppressesViolation(){
        var c=new PacketReachCheck();var cfg=PacketAcSettings.motionDefaults("REACH");
        for(int t=1;t<=40;t++)assertEquals(0,c.attack(f(t,500,5,41),cfg,42,true));
    }
}
