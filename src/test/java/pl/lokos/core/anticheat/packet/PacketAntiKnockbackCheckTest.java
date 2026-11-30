package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketAntiKnockbackCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean wall,long grace){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,wall,0,false,false,0,64,0,true,false);
    }
    private int hit(PacketAntiKnockbackCheck c,int base,double applied,int ping){
        var cfg=PacketAcSettings.motionDefaults("ANTIKB");
        var limits=PacketAcSettings.knockbackDefaults();
        c.impulse(base,.4,0,0);
        int flags=0;
        for(int t=1;t<=3;t++)
            flags|=c.tick(frame(base+t,ping,false,0),cfg,limits,
                    t==1?applied:0,0,0,true,true,base+1,true);
        return flags;
    }
    @Test void fiveInTenMissingHitsRaiseVlAndAllowServerVelocityRetry(){
        var c=new PacketAntiKnockbackCheck();int flags=0;
        for(int h=1;h<=20;h++)flags|=hit(c,h*5,0,50);
        assertEquals(10,c.hitCount());
        assertTrue(c.failureCount()>=5);
        assertTrue(c.vl()>=5);
        assertTrue((flags&PacketAntiKnockbackCheck.MITIGATE)!=0);
    }
    @Test void realKnockbackAt200msPingDoesNotFalseFlag(){
        var c=new PacketAntiKnockbackCheck();
        for(int h=1;h<=20;h++)
            assertEquals(0,hit(c,h*5,.4*.95,200));
        assertEquals(0,c.vl());
    }
    @Test void wallOrUnconfirmedPongAfterLagDoesNotCount(){
        var c=new PacketAntiKnockbackCheck();
        var cfg=PacketAcSettings.motionDefaults("ANTIKB");
        var lim=PacketAcSettings.knockbackDefaults();
        for(int h=1;h<=15;h++){
            c.impulse(h*5,.4,0,0);
            for(int t=1;t<=3;t++)
                assertEquals(0,c.tick(frame(h*5+t,500,true,0),cfg,lim,
                        0,0,0,true,true,h*5+1,true));
        }
        assertEquals(0,c.hitCount());
        c.impulse(100,.4,0,0);
        for(int t=1;t<=3;t++)
            assertEquals(0,c.tick(frame(100+t,200,false,0),cfg,lim,
                    0,0,0,true,true,0,true));
        assertEquals(0,c.vl());
    }
}
