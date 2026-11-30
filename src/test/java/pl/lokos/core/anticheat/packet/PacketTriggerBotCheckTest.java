package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class PacketTriggerBotCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace){
        var target=new PacketPlayerData.TargetBox(42,tick,-.3,64,2.7,.3,65.8,3.3);
        var c=new PacketPlayerData.CombatFrame(true,0,65.62,0,3,false,false,false,List.of(target));
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,false,false,
                0,false,false,0,64,0,true,false,PacketPlayerData.MotionFrame.UNREADY,c);
    }
    @Test void repeatableTwentyMillisecondAttacksRaiseVl(){
        var c=new PacketTriggerBotCheck();var cfg=PacketAcSettings.motionDefaults("TRIGGERBOT");
        for(int t=1;t<=35;t++){
            long at=t*1_000_000_000L;
            c.aim(f(t,50,0),0,0,at,true);
            int flags=c.attack(f(t,50,0),cfg,PacketAcSettings.triggerDefaults(),
                    42,at+20_000_000L,true);
            c.aim(f(t,50,0),90,0,at+30_000_000L,true);
        }
        assertTrue(c.vl()>0);
    }
    @Test void legitimateTwoHundredMillisecondReactionIsClean(){
        var c=new PacketTriggerBotCheck();var cfg=PacketAcSettings.motionDefaults("TRIGGERBOT");
        for(int t=1;t<=25;t++){
            long at=t*1_000_000_000L;
            c.aim(f(t,200,0),0,0,at,true);
            c.attack(f(t,200,0),cfg,PacketAcSettings.triggerDefaults(),42,
                    at+180_000_000L,true);
            c.aim(f(t,200,0),90,0,at+200_000_000L,true);
        }
        assertEquals(0,c.vl());
    }
    @Test void graceAfterLagSuppresses(){
        var c=new PacketTriggerBotCheck();var cfg=PacketAcSettings.motionDefaults("TRIGGERBOT");
        for(int t=1;t<=40;t++){
            long at=t*1_000_000_000L;
            c.aim(f(t,500,41),0,0,at,true);
            assertEquals(0,c.attack(f(t,500,41),cfg,PacketAcSettings.triggerDefaults(),
                    42,at+15_000_000L,true));
        }
    }
}
