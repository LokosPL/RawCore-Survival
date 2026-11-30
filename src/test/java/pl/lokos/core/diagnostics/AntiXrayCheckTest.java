package pl.lokos.core.diagnostics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AntiXrayCheckTest {
    @Test void readsPapersOwnSwitchAndMode(){
        var on=AntiXrayCheck.parse("anticheat:\n  anti-xray:\n    enabled: true\n    engine-mode: 2\n");
        assertTrue(on.enabled());assertEquals(2,on.engineMode());assertTrue(AntiXrayCheck.advice(on).contains("fałszywe rudy"));
        var off=AntiXrayCheck.parse("anticheat:\n  anti-xray:\n    enabled: false\n    engine-mode: 1\n");
        assertFalse(off.enabled());assertTrue(AntiXrayCheck.advice(off).contains("engine-mode: 2"));
        var mode1=AntiXrayCheck.parse("anticheat:\n  anti-xray:\n    enabled: true\n");
        assertEquals(1,mode1.engineMode());assertTrue(AntiXrayCheck.advice(mode1).contains("trybie 1"));
        assertFalse(AntiXrayCheck.parse("chunks: {}\n").enabled());
    }
    @Test void missingFileIsReportedNotThrown()throws Exception{
        var none=AntiXrayCheck.read(java.nio.file.Files.createTempDirectory("srv"));
        assertFalse(none.enabled());assertTrue(none.detail().contains("brak pliku"));
    }
}
