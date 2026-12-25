package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketFastPlaceCheckTest {
    private PacketPlayerData.WorldFrame f(long tick,int ping,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false);
    }
    @Test void aQuickBuilderIsNotStoppedButAMachineIs(){
        var quick=new PacketFastPlaceCheck();var rules=PacketAcSettings.motionDefaults("FASTPLACE");
        for(int i=0;i<120;i++){quick.place(f(i*17/10+1,50,0),rules,PacketAcSettings.fastPlaceDefaults(),i*85_000_000L,true);assertFalse(quick.blocked());}
        assertEquals(0,quick.vl());
        var c=new PacketFastPlaceCheck();var cfg=PacketAcSettings.motionDefaults("FASTPLACE");
        boolean blocked=false;
        for(int i=0;i<140;i++){
            long now=i*50_000_000L;
            long tick=i+1;
            c.place(f(tick,50,0),cfg,PacketAcSettings.fastPlaceDefaults(),now,true);
            blocked|=c.blocked();
        }
        assertTrue(blocked);assertTrue(c.vl()>=10);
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
