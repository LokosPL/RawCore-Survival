package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketBoatFlyCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean water,
                                               boolean ice,boolean supported,long grace){
        var motion=new PacketPlayerData.MotionFrame(.1,.6,1,false,false,
                false,false,false,.6,false,false,false,
                true,water,ice,supported);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,motion);
    }
    @Test void boatHoverInAirAccumulatesVl(){
        var c=new PacketBoatFlyCheck();var cfg=PacketAcSettings.motionDefaults("BOATFLY");
        boolean mitigated=false;
        for(int t=1;t<=35;t++)
            mitigated|=(c.move(frame(t,50,false,false,false,0),cfg,0,100,0,true)
                    &PacketBoatFlyCheck.MITIGATE)!=0;
        assertTrue(c.vl()>=25);assertTrue(mitigated);
    }
    @Test void legitimateBoatOnWaterWith200msPingIsNotFlagged(){
        var c=new PacketBoatFlyCheck();var cfg=PacketAcSettings.motionDefaults("BOATFLY");
        for(int t=1;t<=100;t++)
            assertEquals(0,c.move(frame(t,200,true,false,false,0),cfg,t*.25,64,0,true));
        assertEquals(0,c.vl());
    }
    @Test void iceBoatAndGraceAfterLagDoNotFlag(){
        var c=new PacketBoatFlyCheck();var cfg=PacketAcSettings.motionDefaults("BOATFLY");
        for(int t=1;t<=30;t++)
            assertEquals(0,c.move(frame(t,200,false,true,true,0),cfg,t*3,64,0,true));
        for(int t=31;t<=70;t++)
            assertEquals(0,c.move(frame(t,500,false,false,false,71),cfg,0,90,0,true));
        assertEquals(0,c.vl());
    }
}
