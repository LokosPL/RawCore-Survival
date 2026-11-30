package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class PacketHitboxCheckTest {
    private PacketPlayerData.WorldFrame f(int tick,int ping,long grace){
        var target=new PacketPlayerData.TargetBox(42,tick,-.3,64,2.7,.3,65.8,3.3);
        var frame=new PacketPlayerData.CombatFrame(true,0,65.62,0,3,false,false,false,List.of(target));
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,false,
                false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,frame);
    }
    @Test void repeatedOffAxisAttacksAccumulateVl(){
        var check=new PacketHitboxCheck();var cfg=PacketAcSettings.motionDefaults("HITBOX");
        for(int t=1;t<=18;t++)check.attack(f(t,50,0),cfg,42,90,0,true);
        assertTrue(check.vl()>=10);
    }
    @Test void legitAimAt200msNeverFlags(){
        var check=new PacketHitboxCheck();var cfg=PacketAcSettings.motionDefaults("HITBOX");
        for(int t=1;t<=30;t++)assertEquals(0,check.attack(f(t,200,0),cfg,42,0,0,true));
    }
    @Test void teleportGraceAfterLagSkipsAttacks(){
        var check=new PacketHitboxCheck();var cfg=PacketAcSettings.motionDefaults("HITBOX");
        for(int t=1;t<=40;t++)assertEquals(0,check.attack(f(t,500,41),cfg,42,90,0,true));
    }
}
