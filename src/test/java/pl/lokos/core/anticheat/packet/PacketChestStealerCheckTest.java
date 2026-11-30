package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketChestStealerCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,long started,boolean open){
        return new PacketPlayerData.WorldFrame(tick,0,ping,20,false,false,
                true,false,0,false,false,0,64,0,true,false)
                .withInventory(new PacketPlayerData.InventoryFrame(open,started,true));
    }
    @Test void fastShiftAndShortIntervalsRaiseVl(){
        var c=new PacketChestStealerCheck();var cfg=PacketAcSettings.motionDefaults("CHESTSTEALER");
        var limits=PacketAcSettings.chestDefaults();long start=1_000_000_000L;
        for(int i=0;i<20;i++)
            c.click(frame(i+1,50,start,true),cfg,limits,start+i*20_000_000L,i,true,true);
        assertTrue(c.vl()>0);assertTrue(c.blocked());
    }
    @Test void legitimatePing200msWithOrdinaryClicksStaysClear(){
        var c=new PacketChestStealerCheck();var cfg=PacketAcSettings.motionDefaults("CHESTSTEALER");
        var limits=PacketAcSettings.chestDefaults();long start=1_000_000_000L;
        for(int i=0;i<7;i++)
            assertEquals(0,c.click(frame(i+1,200,start,true),cfg,limits,
                    start+300_000_000L+i*200_000_000L,i*2,false,true));
        assertEquals(0,c.vl());
    }
    @Test void closedWindowAndLagGraceNeverFlags(){
        var c=new PacketChestStealerCheck();var cfg=PacketAcSettings.motionDefaults("CHESTSTEALER");
        var lim=PacketAcSettings.chestDefaults();
        for(int i=0;i<10;i++)
            assertEquals(0,c.click(frame(i+1,500,1000,false),cfg,lim,
                    1000+i*10_000_000L,i,true,true));
        assertEquals(0,c.vl());
    }
}
