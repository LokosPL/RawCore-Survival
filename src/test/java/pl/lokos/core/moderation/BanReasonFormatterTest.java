package pl.lokos.core.moderation;

import org.junit.jupiter.api.Test;
import pl.lokos.core.anticheat.packet.PacketAcSettings;
import pl.lokos.core.security.PacketAbusePolicy;

import static org.junit.jupiter.api.Assertions.*;

class BanReasonFormatterTest {
    @Test void allConfiguredChecksHaveShortStablePublicNames(){
        for(String check:PacketAcSettings.SQL_CHECKS){
            if(check.equals("GLOBAL"))continue;
            String reason=BanReasonFormatter.forCheck(check);
            assertTrue(reason.startsWith("AntiCheat: wykryto "),check);
            assertFalse(reason.contains("Nieznana"),check);
            assertFalse(reason.contains("VL"),check);
            assertFalse(reason.contains("RTT"),check);
            assertFalse(reason.contains("TPS"),check);
            assertTrue(reason.length()<80,check);
            assertEquals(reason,BanReasonFormatter.forCheck(check+" / PacketPrediction"));
        }
        assertEquals("AntiCheat: wykryto Speed",BanReasonFormatter.forCheck("SPEED"));
        assertEquals("AntiCheat: wykryto KillAura",
                BanReasonFormatter.forCheck("KillAura / OffAxis"));
        assertEquals("AntiCheat: wykryto Reach",
                BanReasonFormatter.forCheck("Zasięg ataku"));
    }
    @Test void everySanctionablePacketVariantHasExactlyOneReason(){
        for(var evidence:PacketAbusePolicy.Evidence.values()){
            if(evidence==PacketAbusePolicy.Evidence.DECODE_ERROR){
                assertThrows(IllegalArgumentException.class,
                        ()->BanReasonFormatter.forPacket(evidence));
                continue;
            }
            assertEquals(BanReasonFormatter.PACKET_ABUSE,
                    BanReasonFormatter.forPacket(evidence),evidence.name());
        }
    }
    @Test void legacySqlReasonsNeverLeakTechnicalEvidenceInPublicViews(){
        assertEquals("Anticheat: wykryto Speed",BanReasonFormatter.visible(
                "AntiCheat: SPEED / PacketPrediction; VL 45; RTT=80 TPS=20",
                "ANTICHEAT"));
        assertEquals(BanReasonFormatter.PACKET_ABUSE.replace("AntiCheat","Anticheat"),
                BanReasonFormatter.visible("Core: przekroczenie pakietów","ANTICHEAT"));
        assertEquals("latanie (Fly)",BanReasonFormatter.publicReason("AntiCheat: FLY / x","ANTICHEAT"));
        assertEquals("Złamanie regulaminu",
                BanReasonFormatter.visible("Złamanie regulaminu","ADMIN"));
    }
    @Test void actorAndSourceAreStable(){
        assertEquals("AntiCheat",BanReasonFormatter.ACTOR);
        assertEquals("ANTICHEAT",BanReasonFormatter.SOURCE);
        assertEquals("Anticheat",BanReasonFormatter.visibleActor("Core-PacketGuard","ANTICHEAT"));
        assertEquals("Moderator",BanReasonFormatter.visibleActor("Moderator","ADMIN"));
    }
}
