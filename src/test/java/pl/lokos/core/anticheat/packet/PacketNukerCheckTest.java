package pl.lokos.core.anticheat.packet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketNukerCheckTest {
    private PacketPlayerData.WorldFrame f(long t,int ping,int x,long grace,boolean instant){
        var mining=new PacketPlayerData.MiningFrame(true,x,64,0,.05,instant,true,4.5);
        var combat=new PacketPlayerData.CombatFrame(true,0,65.62,0,3,false,false,false,List.of());
        return new PacketPlayerData.WorldFrame(t,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,combat,mining);
    }
    @Test void twoDifferentBlocksSameTickRaiseVl(){
        var c=new PacketNukerCheck();var cfg=PacketAcSettings.motionDefaults("NUKER");
        for(int t=1;t<=10;t++){
            c.attempt(f(t,50,1,0,false),cfg,1,64,0,true);
            c.attempt(f(t,50,2,0,false),cfg,2,64,0,true);
        }
        assertTrue(c.vl()>=5);
    }
    @Test void legitimateMiningPing200NoFlag(){
        var c=new PacketNukerCheck();var cfg=PacketAcSettings.motionDefaults("NUKER");
        for(int t=1;t<=30;t++)assertEquals(0,
                c.attempt(f(t,200,1,0,false),cfg,1,64,0,true));
    }
    @Test void lagGraceSuppresses(){
        var c=new PacketNukerCheck();var cfg=PacketAcSettings.motionDefaults("NUKER");
        for(int t=1;t<=40;t++)assertEquals(0,
                c.attempt(f(t,500,5,41,false),cfg,5,64,0,true));
    }
}
