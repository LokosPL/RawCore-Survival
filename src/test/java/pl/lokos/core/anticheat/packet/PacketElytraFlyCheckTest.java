package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketElytraFlyCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean gliding,
                                               boolean equipped,boolean velocity,long grace){
        var m=new PacketPlayerData.MotionFrame(.1,.6,1,true,false,
                false,false,false,.6,false,gliding,equipped);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,velocity,false,0,64,0,true,false,m);
    }
    @Test void glidingFlyCheatCreatesAlertsAndMitigation(){
        var c=new PacketElytraFlyCheck();var cfg=PacketAcSettings.motionDefaults("ELYTRAFLY");
        c.startFallFlying();boolean mitigate=false;
        for(int t=1;t<=40;t++)
            mitigate|=(c.tick(frame(t,50,true,true,false,0),cfg,t * 0.25,0,0,0,true,true,true)
                    &PacketElytraFlyCheck.MITIGATE)!=0;
        assertTrue(c.vl()>=25);assertTrue(mitigate);
    }
    @Test void legitimateGlideWithRtt200FollowsPrediction(){
        var c=new PacketElytraFlyCheck();var cfg=PacketAcSettings.motionDefaults("ELYTRAFLY");
        c.startFallFlying();double dy=-.05;
        for(int t=1;t<=90;t++){
            if(t>1){
                double f=.75;
                dy=(dy-.08+f*.06+(dy<0?-dy*.1*f:0))*.98;
            }
            assertEquals(0,c.tick(frame(t,200,true,true,false,0),
                    cfg,dy,.2,0,0,true,true,true));
        }
        assertEquals(0,c.vl());
    }
    @Test void rocketAndRiptideGraceSuppressPredictionAfterLag(){
        var c=new PacketElytraFlyCheck();var cfg=PacketAcSettings.motionDefaults("ELYTRAFLY");
        c.startFallFlying();
        for(int t=1;t<=40;t++)
            assertEquals(0,c.tick(frame(t,500,true,true,true,0),cfg,5,1,0,0,true,true,true));
        assertEquals(0,c.tick(frame(41,200,true,true,false,100),cfg,3,0,0,0,true,true,true));
        assertEquals(0,c.vl());
    }
}
