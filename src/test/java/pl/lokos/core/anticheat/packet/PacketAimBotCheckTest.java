package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketAimBotCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,false,
                false,0,false,false,0,64,0,true,false);
    }
    @Test void repeatedSnapAtHitRaisesVl(){
        var c=new PacketAimBotCheck();var cfg=PacketAcSettings.motionDefaults("AIMBOT");
        c.rotation(f(1,50,0),cfg,1,0,0,true);
        for(int t=2;t<=40;t++){
            c.rotation(f(t,50,0),cfg,t,t%2==0?75:0,0,true);
            c.attack(f(t,50,0),cfg,true);
        }
        assertTrue(c.vl()>=5);
    }
    @Test void legitRotationAt200msNeverRaisesVl(){
        var c=new PacketAimBotCheck();var cfg=PacketAcSettings.motionDefaults("AIMBOT");
        for(int t=1;t<=130;t++){
            c.rotation(f(t,200,0),cfg,t,t%20,5+(t%7),true);
            c.attack(f(t,200,0),cfg,true);
        }
        assertEquals(0,c.vl());
    }
    @Test void lagGraceSkipsSamples(){
        var c=new PacketAimBotCheck();var cfg=PacketAcSettings.motionDefaults("AIMBOT");
        for(int t=1;t<=40;t++){
            c.rotation(f(t,500,41),cfg,t,100,0,true);
            assertEquals(0,c.attack(f(t,500,41),cfg,true));
        }
    }
}
