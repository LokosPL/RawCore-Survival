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
    private PacketNoFallLandingCheck.Result fall(PacketNoFallLandingCheck verifier,long start,double blocks,int ping,
                                                 long event,PacketNoFallLandingCheck.Fall rules){
        var cfg=PacketAcSettings.motionDefaults("NOFALL");
        long tick=start;
        verifier.sample(ground(tick++,true,ping),cfg,100,event,rules);
        for(double left=blocks;left>0;left-=1)verifier.sample(ground(tick++,false,ping),cfg,100-(blocks-Math.max(0,left-1)),event,rules);
        PacketNoFallLandingCheck.Result worst=new PacketNoFallLandingCheck.Result(0,0,0);
        for(int wait=0;wait<=PacketNoFallLandingCheck.patience(ping)+1;wait++){
            var result=verifier.sample(ground(tick++,true,ping),cfg,100-blocks,event,rules);
            if(result.flags()!=0||result.damage()>0)worst=result;
        }
        return worst;
    }
    @Test void onlyARepeatedLandingWithoutDamageIsPunished(){
        var verifier=new PacketNoFallLandingCheck();
        var first=fall(verifier,1,9,80,-1,PacketNoFallLandingCheck.Fall.VANILLA);
        assertEquals(0,first.damage());assertEquals(0,first.flags()&PacketFlyCheck.MITIGATE);
        var second=fall(verifier,200,9,80,-1,PacketNoFallLandingCheck.Fall.VANILLA);
        assertTrue((second.flags()&PacketFlyCheck.MITIGATE)!=0);
        assertEquals(5,second.damage()); // the first tick in the air is not counted, always in favour of the player
    }
    @Test void legalFallsWithoutDamageAreNeverPunished(){
        for(var rules:java.util.List.of(new PacketNoFallLandingCheck.Fall(3,.2,false),   // hay
                new PacketNoFallLandingCheck.Fall(8,1,false),                             // jump boost
                new PacketNoFallLandingCheck.Fall(3,1,true))){                            // wind charge, protection
            var verifier=new PacketNoFallLandingCheck();
            for(int round=0;round<5;round++)assertEquals(0,fall(verifier,1+round*200L,7,80,-1,rules).flags());
            assertEquals(0,verifier.vl());
        }
        var small=new PacketNoFallLandingCheck();
        for(int round=0;round<5;round++)assertEquals(0,fall(small,1+round*200L,3.9,80,-1,PacketNoFallLandingCheck.Fall.VANILLA).flags());
    }
    @Test void aLateDamageEventFromALaggyPlayerIsNotDoubled(){
        var verifier=new PacketNoFallLandingCheck();var cfg=PacketAcSettings.motionDefaults("NOFALL");
        for(int round=0;round<3;round++){
            long t=1+round*200L;
            verifier.sample(ground(t,true,300),cfg,100,-1);
            for(int i=1;i<=9;i++)verifier.sample(ground(t+i,false,300),cfg,100-i,-1);
            for(int i=10;i<=14;i++)assertEquals(0,verifier.sample(ground(t+i,true,300),cfg,91,-1).damage());
            for(int i=15;i<=40;i++)assertEquals(0,verifier.sample(ground(t+i,true,300),cfg,91,t+15).damage());
        }
        assertEquals(0,verifier.vl());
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
