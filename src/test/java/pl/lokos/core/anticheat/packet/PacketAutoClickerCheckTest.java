package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketAutoClickerCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,false,
                false,0,false,false,0,64,0,true,false);
    }
    @Test void tooManyClicksGetBlockedAndRaiseVl(){
        var c=new PacketAutoClickerCheck();var cfg=PacketAcSettings.motionDefaults("AUTOCLICKER");
        boolean blocked=false;
        for(int i=0;i<160;i++){
            c.click(f(i/2+1,40,0),cfg,PacketAcSettings.autoClickDefaults(),i*40_000_000L,true);
            blocked|=c.blocked();
        }
        assertTrue(blocked);assertTrue(c.vl()>0);
    }
    @Test void legitTenCpsAt200msNotFlagged(){
        var c=new PacketAutoClickerCheck();var cfg=PacketAcSettings.motionDefaults("AUTOCLICKER");
        for(int i=0;i<100;i++){
            long time=i*100_000_000L+(i%7)*3_000_000L;
            assertEquals(0,c.click(f(i*2+1,200,0),cfg,
                    PacketAcSettings.autoClickDefaults(),time,true));
            assertFalse(c.blocked());
        }
    }
    @Test void teleportGraceAfterLagResets(){
        var c=new PacketAutoClickerCheck();var cfg=PacketAcSettings.motionDefaults("AUTOCLICKER");
        for(int i=0;i<100;i++)
            assertEquals(0,c.click(f(i+1,500,101),cfg,
                    PacketAcSettings.autoClickDefaults(),i*10_000_000L,true));
    }
}
