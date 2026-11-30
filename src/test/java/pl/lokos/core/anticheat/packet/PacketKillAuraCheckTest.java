package pl.lokos.core.anticheat.packet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketKillAuraCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,boolean using,long grace){
        var combat=new PacketPlayerData.CombatFrame(true,0,65,0,3,false,using,false,List.of());
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,combat);
    }
    @Test void secondDifferentTargetSameTickIsRejectedAndAddsTwoVl(){
        var c=new PacketKillAuraCheck();var cfg=PacketAcSettings.motionDefaults("KILLAURA");
        assertEquals(0,c.attack(f(50,40,false,0),cfg,100,true));
        int flags=c.attack(f(50,40,false,0),cfg,101,true);
        assertTrue(c.duplicateAttack());
        assertTrue((flags&PacketFlyCheck.VIOLATION)!=0);
        assertEquals(2,c.vl());
    }
    @Test void legitCombatWith200msPingDoesNotFlag(){
        var c=new PacketKillAuraCheck();var cfg=PacketAcSettings.motionDefaults("KILLAURA");
        for(int t=1;t<=50;t++){
            c.rotation(t,0);
            assertEquals(0,c.attack(f(t,200,false,0),cfg,100,true));
        }
        assertEquals(0,c.vl());
    }
    @Test void teleportGraceAfterLagSkipsCombat(){
        var c=new PacketKillAuraCheck();var cfg=PacketAcSettings.motionDefaults("KILLAURA");
        for(int t=1;t<=40;t++)assertEquals(0,c.attack(f(t,500,true,41),cfg,100,true));
    }
}
