package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketBotHoneypotCheckTest {
    private PacketPlayerData.WorldFrame f(long t,int ping,int bot,long grace){
        var combat=new PacketPlayerData.CombatFrame(true,0,65,0,3,false,false,false,
                java.util.List.of(),bot);
        return new PacketPlayerData.WorldFrame(t,grace,ping,20,false,false,false,false,
                0,false,false,0,64,0,true,false,PacketPlayerData.MotionFrame.UNREADY,combat);
    }
    @Test void threeIndependentHitsRaiseVlTo25(){
        var c=new PacketBotHoneypotCheck();var config=PacketAcSettings.motionDefaults("BOTHONEYPOT");
        for(int t=1;t<=3;t++)c.attack(f(t,50,1700000000,0),config,1700000000,true);
        assertTrue(c.vl()>=25);
    }
    @Test void normalTargetsAt200msAreNotDecoyHits(){
        var c=new PacketBotHoneypotCheck();var config=PacketAcSettings.motionDefaults("BOTHONEYPOT");
        for(int t=1;t<=40;t++)assertEquals(0,c.attack(f(t,200,1700000000,0),config,10,true));
        assertEquals(0,c.vl());
    }
    @Test void lagGraceCannotTriggerDecoyEvidence(){
        var c=new PacketBotHoneypotCheck();var config=PacketAcSettings.motionDefaults("BOTHONEYPOT");
        for(int t=1;t<=40;t++)assertEquals(0,c.attack(f(t,500,1700000000,41),config,1700000000,true));
    }
}
