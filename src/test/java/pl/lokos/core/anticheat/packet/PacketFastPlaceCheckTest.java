package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketFastPlaceCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false);
    }
    @Test void twelvePerSecondHitsHardCapAndVl(){
        var c=new PacketFastPlaceCheck();var cfg=PacketAcSettings.motionDefaults("FASTPLACE");
        boolean blocked=false;
        for(int i=0;i<72;i++){
            long now=i*85_000_000L;
            long tick=i*17/10+1;
            c.place(f(tick,50,0),cfg,PacketAcSettings.fastPlaceDefaults(),now,true);
            blocked|=c.blocked();
        }
        assertTrue(blocked);
    }
    @Test void normalSixPerSecondWithPing200NotFlagged(){
        var c=new PacketFastPlaceCheck();var cfg=PacketAcSettings.motionDefaults("FASTPLACE");
        for(int i=0;i<50;i++){
            assertEquals(0,c.place(f(i*3+1,200,0),cfg,
                    PacketAcSettings.fastPlaceDefaults(),i*170_000_000L,true));
            assertFalse(c.blocked());
        }
    }
    @Test void lagGraceDisablesPlaceCounter(){
        var c=new PacketFastPlaceCheck();var cfg=PacketAcSettings.motionDefaults("FASTPLACE");
        for(int i=0;i<40;i++)
            assertEquals(0,c.place(f(i+1,500,41),cfg,
                    PacketAcSettings.fastPlaceDefaults(),i*10_000_000L,true));
    }
}
