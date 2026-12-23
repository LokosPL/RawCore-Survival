package pl.lokos.core.border;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class Threshold2212Test {
    @Test void cartography(){
        assertEquals(26,ExplorationService.needed(256,10));
        assertEquals(77,ExplorationService.needed(256,30));
        for(int i=0;i<=256;i++)assertEquals(ExplorationService.required(i),ExplorationService.needed(i,30));
    }
}
