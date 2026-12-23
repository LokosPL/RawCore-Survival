package pl.lokos.core.anticheat.packet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PacketJesusCheckTest {
    private PacketPlayerData.WorldFrame frame(long tick,int ping,boolean liquid,
                                               boolean floatExempt,long grace){
        var m=new PacketPlayerData.MotionFrame(.1,.6,1,false,true,
                liquid,floatExempt,true,.6);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,
                false,false,0,false,false,0,64,0,true,false,m);
    }
    @Test void sustainedSurfaceMotionAccumulatesVl(){
        var check=new PacketJesusCheck();
        var cfg=PacketAcSettings.motionDefaults("JESUS");
        boolean alert=false;
        for(int tick=1;tick<=30;tick++)
            alert|=(check.tick(frame(tick,50,true,false,0),cfg,0,true,true)
                    &PacketJesusCheck.ALERT)!=0;
        assertTrue(check.vl()>=20);
        assertTrue(alert);
    }
    @Test void repeatedDurationOnTheSurfaceCanMitigate(){
        var check=new PacketJesusCheck();
        var cfg=PacketAcSettings.motionDefaults("JESUS");
        int mitigations=0;
        for(int tick=1;tick<=30;tick++){
            int flags=check.tick(frame(tick,70,true,false,0),cfg,0,true,true);
            if((flags&PacketJesusCheck.MITIGATE)!=0)mitigations++;
        }
        assertTrue(check.vl()>=10);
        assertTrue(mitigations>=1);
    }
    @Test void enteringFluidOrMissingPositionUpdatesCannotAccumulate(){
        var check=new PacketJesusCheck();
        var cfg=PacketAcSettings.motionDefaults("JESUS");
        for(int tick=1;tick<=100;tick++){
            assertEquals(0,check.tick(frame(tick*3,50,true,false,0),cfg,0,false,true));
            assertEquals(0,check.tick(frame(tick*3+1,50,true,false,0),cfg,-.20,true,true));
            assertEquals(0,check.tick(frame(tick*3+2,50,true,true,0),cfg,0,true,true));
        }
        assertEquals(0,check.vl());
    }
    @Test void clientPacketBurstsCannotAdvanceSurfaceDuration(){
        var check=new PacketJesusCheck();
        var cfg=PacketAcSettings.motionDefaults("JESUS");
        for(int tick=1;tick<=7;tick++)
            for(int packet=0;packet<20;packet++)
                assertEquals(0,check.tick(frame(tick,50,true,false,0),cfg,0,true,true));
        assertEquals(0,check.vl());
    }
    @Test void legalLilyOrSolidSupportAnd200msPingNeverFlag(){
        var check=new PacketJesusCheck();
        var cfg=PacketAcSettings.motionDefaults("JESUS");
        for(int tick=1;tick<=100;tick++){
            assertEquals(0,check.tick(frame(tick,200,true,true,0),cfg,0,true,true));
            assertEquals(0,check.tick(frame(tick+100,200,false,false,0),cfg,0,true,true));
        }
        assertEquals(0,check.vl());
    }
    @Test void lagAndTeleportGraceDoNotGenerateEvidence(){
        var check=new PacketJesusCheck();var cfg=PacketAcSettings.motionDefaults("JESUS");
        for(int tick=1;tick<=40;tick++)
            assertEquals(0,check.tick(frame(tick,500,true,false,41),cfg,0,true,true));
        assertEquals(0,check.tick(frame(110,200,true,false,200),cfg,0,true,false));
        assertEquals(0,check.vl());
    }
}
