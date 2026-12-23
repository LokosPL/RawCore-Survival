package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketNoFallCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean support,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                support,false,0,false,false,0,64,0,true,false);
    }
    @Test void fallSpoofFlagsAndRaisesVl(){
        var check=new PacketNoFallCheck();var cfg=PacketAcSettings.motionDefaults("NOFALL");
        boolean mitigated=false;
        for(int t=1;t<=45;t++){
            int flags=check.tick(frame(t,50,false,0),cfg,-.55,true,true,true,true);
            mitigated|=(flags&PacketNoFallCheck.MITIGATE)!=0;
        }
        assertTrue(check.vl()>25);assertTrue(mitigated);
        assertTrue(check.fallingDistance()>=3);
    }
    private PacketPlayerData.WorldFrame ground(long tick,boolean supported,int ping){
        return new PacketPlayerData.WorldFrame(tick,0,ping,20,false,false,
                supported,false,0,false,false,0,64,0,true,false);
    }
    @Test void serverLandingWithoutVanillaDamageIsMitigated(){
        var verifier=new PacketNoFallLandingCheck();
        var cfg=PacketAcSettings.motionDefaults("NOFALL");
        verifier.sample(ground(1,false,80),cfg,100,-1);
        verifier.sample(ground(2,false,80),cfg,97,-1);
        verifier.sample(ground(3,false,80),cfg,94,-1);
        verifier.sample(ground(4,true,80),cfg,94,-1);
        verifier.sample(ground(5,true,80),cfg,94,-1);
        var result=verifier.sample(ground(6,true,80),cfg,94,-1);
        assertTrue((result.flags()&PacketFlyCheck.MITIGATE)!=0);
        assertTrue(result.damage()>=2.5);
    }
    @Test void descendingStairsDoesNotAccumulateFallDamage(){
        var verifier=new PacketNoFallLandingCheck();
        var cfg=PacketAcSettings.motionDefaults("NOFALL");
        for(int tick=1;tick<=24;tick++){
            var result=verifier.sample(ground(tick,tick!=19,50),cfg,80-tick*.25,-1);
            assertEquals(0,result.flags());
            assertEquals(0,result.damage());
        }
    }

    @Test void realFallDamageAtPing200IsNeverAppliedAgain(){
        var verifier=new PacketNoFallLandingCheck();
        var cfg=PacketAcSettings.motionDefaults("NOFALL");
        verifier.sample(ground(1,false,200),cfg,100,-1);
        verifier.sample(ground(2,false,200),cfg,97,-1);
        verifier.sample(ground(3,false,200),cfg,94,-1);
        verifier.sample(ground(4,true,200),cfg,94,4);
        verifier.sample(ground(5,true,200),cfg,94,4);
        var result=verifier.sample(ground(6,true,200),cfg,94,4);
        assertEquals(0,result.damage());
        assertEquals(0,verifier.vl());
    }
    @Test void realFallAndLandingAtPing200HaveNoFalsePositives(){
        var check=new PacketNoFallCheck();var cfg=PacketAcSettings.motionDefaults("NOFALL");
        for(int t=1;t<=30;t++)
            assertEquals(0,check.tick(frame(t,200,false,0),cfg,-.5,false,true,true,true));
        assertEquals(0,check.tick(frame(31,200,true,0),cfg,0,true,true,true,true));
        assertEquals(0,check.vl());
    }
    @Test void lagAndTeleportGraceSuppressSpoof(){
        var check=new PacketNoFallCheck();var cfg=PacketAcSettings.motionDefaults("NOFALL");
        for(int t=1;t<=40;t++)
            assertEquals(0,check.tick(frame(t,500,false,41),cfg,-.9,true,true,true,true));
        assertEquals(0,check.tick(frame(80,500,false,100),cfg,-5,true,true,false,false));
        assertEquals(0,check.vl());
    }
}
