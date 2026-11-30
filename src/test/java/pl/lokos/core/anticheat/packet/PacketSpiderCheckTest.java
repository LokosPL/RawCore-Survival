package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketSpiderCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean wall,boolean exempt,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,exempt,
                false,wall,0,false,false,0,64,0,true,false);
    }
    @Test void wallClimbBeyondJumpHeightFlagsThreeTickSequence(){
        var check=new PacketSpiderCheck();var cfg=PacketAcSettings.motionDefaults("SPIDER");
        boolean mitigate=false;
        for(int tick=1;tick<=40;tick++)
            mitigate|=(check.tick(frame(tick,50,true,false,0),cfg,.8,true,true)
                    &PacketSpiderCheck.MITIGATE)!=0;
        assertTrue(check.vl()>25);assertTrue(mitigate);
    }
    @Test void legalJumpByWallAtPing200DoesNotFlag(){
        var check=new PacketSpiderCheck();var cfg=PacketAcSettings.motionDefaults("SPIDER");
        double[] legalDy={.42,.333,.248,.165,.083,0,-.08,-.16};
        for(int i=0;i<legalDy.length;i++)
            assertEquals(0,check.tick(frame(i+1,200,true,false,0),cfg,legalDy[i],true,true));
        assertEquals(0,check.vl());
    }
    @Test void climbingBlocksAndLagGraceAreExempt(){
        var check=new PacketSpiderCheck();var cfg=PacketAcSettings.motionDefaults("SPIDER");
        for(int t=1;t<=60;t++)
            assertEquals(0,check.tick(frame(t,500,true,true,0),cfg,1,true,true));
        for(int t=1;t<=40;t++)
            assertEquals(0,check.tick(frame(t,200,true,false,41),cfg,1,true,true));
        assertEquals(0,check.vl());
    }
}
