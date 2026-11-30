package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketFastBreakCheckTest {
    private PacketPlayerData.WorldFrame f(long t,int ping,double speed,long grace){
        var m=new PacketPlayerData.MiningFrame(true,10,64,10,speed,false,true,4.5);
        return new PacketPlayerData.WorldFrame(t,grace,ping,20,false,false,false,false,
                0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,PacketPlayerData.CombatFrame.UNREADY,m);
    }
    @Test void fastCompletionRaisesVl(){
        var c=new PacketFastBreakCheck();var cfg=PacketAcSettings.motionDefaults("FASTBREAK");
        for(int i=1;i<=20;i++){
            long at=i*5L;
            c.dig(f(at,40,.05,0),cfg,0,10,64,10,true);
            c.dig(f(at+1,40,.05,0),cfg,1,10,64,10,true);
        }
        assertTrue(c.vl()>=5);
    }
    @Test void firstImpossibleDigIsRejectedBeforeVlFive(){
        var c=new PacketFastBreakCheck();
        var cfg=PacketAcSettings.motionDefaults("FASTBREAK");
        c.dig(f(1,50,.05,0),cfg,0,10,64,10,true);
        int result=c.dig(f(2,50,.05,0),cfg,1,10,64,10,true);
        assertEquals(0,result&PacketFlyCheck.MITIGATE);
        assertTrue(c.shouldCancelLatest(10,64,10));
        assertTrue(c.denied(10,64,10));
        assertFalse(c.shouldCancelLatest(10,64,10));
    }
    @Test void sameTickFinishWithMissingSnapshotRequiresServerConfirmation(){
        var c=new PacketFastBreakCheck();
        var cfg=PacketAcSettings.motionDefaults("FASTBREAK");
        var missing=new PacketPlayerData.WorldFrame(11,0,65,20,
                false,false,false,false,0,false,false,0,64,0,true,false);
        c.dig(missing,cfg,0,10,64,10,true);
        c.dig(missing,cfg,1,10,64,10,true);
        assertTrue(c.consumeQuickFinish(10,64,10));
        var verifier=new PacketFastBreakCheck.ServerVerifier();
        assertEquals(0,verifier.confirm(missing,cfg,missing.mining(),true));
        var real=f(12,65,.05,0);
        int flags=verifier.confirm(real,cfg,real.mining(),true);
        assertTrue((flags&PacketFlyCheck.VIOLATION)!=0);
    }
    @Test void vanillaTimeAt200msDoesNotFlag(){
        var c=new PacketFastBreakCheck();var cfg=PacketAcSettings.motionDefaults("FASTBREAK");
        for(int i=1;i<=10;i++){
            long at=i*30L;
            c.dig(f(at,200,.05,0),cfg,0,10,64,10,true);
            assertEquals(0,c.dig(f(at+20,200,.05,0),cfg,1,10,64,10,true));
        }
        assertEquals(0,c.vl());
    }
    @Test void lagGraceSkipsBreaks(){
        var c=new PacketFastBreakCheck();var cfg=PacketAcSettings.motionDefaults("FASTBREAK");
        c.dig(f(1,500,.05,41),cfg,0,10,64,10,true);
        assertEquals(0,c.dig(f(2,500,.05,41),cfg,1,10,64,10,true));
    }
}
