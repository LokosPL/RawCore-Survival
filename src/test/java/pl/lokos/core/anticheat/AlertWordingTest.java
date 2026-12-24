package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AlertWordingTest {
    @Test void checkNamesAreTranslatedToPlainPolish(){
        assertEquals("szybszy bieg niż możliwy",AlertWording.plain("Speed / Sustained"));
        assertEquals("podejrzenie latania",AlertWording.plain("Fly / HoverEnforced"));
        assertEquals("bicie bez patrzenia na cel",AlertWording.plain("KillAura / wabik"));
        assertTrue(AlertWording.plain("XRay / HiddenOre").contains("X-ray"));
        assertEquals("coś nowego",AlertWording.plain("coś nowego"));
    }
    @Test void riskGrowsWithRepeatsAndReliability(){
        assertEquals(AlertWording.Risk.LOW,AlertWording.risk(1,.40,false,1));
        assertEquals(AlertWording.Risk.MEDIUM,AlertWording.risk(3,.40,false,2));
        assertEquals(AlertWording.Risk.MEDIUM,AlertWording.risk(4,.90,false,1));
        assertEquals(AlertWording.Risk.HIGH,AlertWording.risk(8,.90,false,2));
        assertEquals(AlertWording.Risk.CRITICAL,AlertWording.risk(30,.95,true,9));
    }
    @Test void lineContainsPlayerRiskAndNextStepWithoutJargon(){
        String line=String.join("\n",AlertWording.card("Jan","Speed / Sustained","ruch 0.9",3,AlertWording.Risk.HIGH));
        assertTrue(line.contains("Jan"));
        assertTrue(line.contains("3. raz"));
        assertTrue(line.contains("WYSOKIE"));
        assertTrue(line.contains("/ac sprawdz Jan"));
        assertFalse(line.toLowerCase().contains("vl"));
        assertTrue(AlertWording.card("Jan","Fly","",1,AlertWording.Risk.LOW).getFirst().contains("pierwszy raz"));
    }
}
