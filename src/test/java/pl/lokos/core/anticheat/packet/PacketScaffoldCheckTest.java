package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketScaffoldCheckTest {
    private PacketPlayerData.WorldFrame f(long t,int ping,long grace,boolean ray,double angle){
        var p=new PacketPlayerData.PlacementFrame(true,10,64,10,ray,ray,angle,true);
        return new PacketPlayerData.WorldFrame(t,grace,ping,20,false,false,false,false,
                0,false,false,0,64,0,true,false,PacketPlayerData.MotionFrame.UNREADY,
                PacketPlayerData.CombatFrame.UNREADY,PacketPlayerData.MiningFrame.UNREADY,p);
    }
    @Test void offAxisFakeFaceBuildRaisesVl(){
        var c=new PacketScaffoldCheck();var cfg=PacketAcSettings.motionDefaults("SCAFFOLD");
        for(int t=1;t<=30;t++)c.place(f(t,50,0,false,150),cfg,10,64,10,true);
        assertTrue(c.vl()>=10);
    }
    @Test void legitimatePlacementAt200msIsClean(){
        var c=new PacketScaffoldCheck();var cfg=PacketAcSettings.motionDefaults("SCAFFOLD");
        for(int t=1;t<=50;t++)assertEquals(0,c.place(f(t,200,0,true,20),cfg,10,64,10,true));
        assertEquals(0,c.vl());
    }
    @Test void lagGraceRejectsNoEvidence(){
        var c=new PacketScaffoldCheck();var cfg=PacketAcSettings.motionDefaults("SCAFFOLD");
        for(int t=1;t<=40;t++)assertEquals(0,c.place(f(t,500,41,false,160),cfg,10,64,10,true));
    }
}
