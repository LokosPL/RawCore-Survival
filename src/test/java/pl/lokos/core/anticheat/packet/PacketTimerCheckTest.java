package pl.lokos.core.anticheat.packet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PacketTimerCheckTest {
    private final PacketAcSettings.Timer cfg=PacketAcSettings.timerDefaults();
    private PacketPlayerData.WorldFrame frame(long tick,int ping,double tps,boolean logOnly){
        return new PacketPlayerData.WorldFrame(tick,0,ping,tps,false,false,
                false,false,0,false,false,0,64,0,true,logOnly);
    }

    @Test void legitimateClientWith200msPingAndServerLagDoesNotFlag(){
        var check=new PacketTimerCheck();
        for(long server=1;server<=200;server++){
            var world=frame(server,200,20,false);
            assertEquals(0,check.tick(world,cfg,true));
        }
        // Late packet burst after 30 server ticks: at most 1 second catch-up.
        assertEquals(0,check.tick(frame(230,200,17,false),cfg,true));
        for(int i=0;i<17;i++)
            assertEquals(0,check.tick(frame(230,200,17,false),cfg,true));
        assertEquals(0,check.vl());
    }

    @Test void maliciousClientSpeedupRaisesVlAndCancelsExtraMovement(){
        var check=new PacketTimerCheck();
        boolean flag=false,mitigate=false;
        for(long server=1;server<=50;server++){
            var world=frame(server,50,20,false);
            for(int sub=0;sub<3;sub++){
                int result=check.tick(world,cfg,true);
                flag|=(result&PacketTimerCheck.VIOLATION)!=0;
                mitigate|=(result&PacketTimerCheck.MITIGATE)!=0;
            }
            if(check.vl()>=cfg.mitigateVl()){
                assertFalse(check.dropPositionPacket(world,cfg));
                assertTrue(check.dropPositionPacket(world,cfg));
            }
        }
        assertTrue(flag);
        assertTrue(mitigate);
        assertTrue(check.balanceMs()>150);
        assertTrue(check.vl()>=5);
    }

    @Test void violationRequiresTwoWindowsForAutomaticCandidate(){
        var check=new PacketTimerCheck();boolean candidate=false;
        for(long server=1;server<=650;server++){
            var world=frame(server,200,20,false);
            for(int sub=0;sub<3;sub++){
                int flags=check.tick(world,cfg,true);
                if((flags&PacketTimerCheck.BAN_CANDIDATE)!=0){
                    assertTrue(server>=600);
                    candidate=true;
                }
            }
        }
        assertTrue(candidate);
    }

    @Test void lowTpsMultipliesToleranceAndAlertOnlyDisablesEnforcement(){
        var check=new PacketTimerCheck();
        var slow=frame(1,200,17,true);
        check.tick(slow,cfg,true);
        for(int i=0;i<4;i++)check.tick(slow,cfg,true);
        assertTrue(check.balanceMs()>150);
        assertTrue(check.balanceMs()<=225); // no violation before 225 ms
        assertEquals(0,check.vl());
        for(long tick=2;tick<20;tick++){
            var f=frame(tick,200,17,true);
            for(int j=0;j<5;j++){
                int flags=check.tick(f,cfg,true);
                assertEquals(0,flags&(PacketTimerCheck.MITIGATE|PacketTimerCheck.BAN_CANDIDATE));
            }
        }
        assertTrue(check.vl()>0);
    }
}
