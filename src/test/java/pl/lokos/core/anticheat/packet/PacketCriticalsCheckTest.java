package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class PacketCriticalsCheckTest {
    private PacketPlayerData.WorldFrame f(long t,int ping,long grace,boolean allowed){
        var c=new PacketPlayerData.CombatFrame(true,0,65,0,3,false,false,false,
                List.of(),0,allowed);
        return new PacketPlayerData.WorldFrame(t,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,c);
    }
    @Test void repeatedFakeMicroCritsRaiseVl(){
        var c=new PacketCriticalsCheck();var cfg=PacketAcSettings.motionDefaults("CRITICALS");
        for(int t=1;t<=20;t++)c.attack(f(t,50,0,false),cfg,.0625,false,true,true);
        assertTrue(c.vl()>=10);
    }
    @Test void legalServerCritical200msIsClean(){
        var c=new PacketCriticalsCheck();var cfg=PacketAcSettings.motionDefaults("CRITICALS");
        for(int t=1;t<=30;t++)assertEquals(0,c.attack(f(t,200,0,true),cfg,.0625,false,true,true));
    }
    @Test void lagGraceNoViolation(){
        var c=new PacketCriticalsCheck();var cfg=PacketAcSettings.motionDefaults("CRITICALS");
        for(int t=1;t<=40;t++)assertEquals(0,c.attack(f(t,500,41,false),cfg,.0125,false,true,true));
    }
}
