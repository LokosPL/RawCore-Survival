package pl.lokos.core.production;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaterialWorthTest {
    @Test void onePieceAndAStackAreShownEvenBelowACent() {
        var iron = IndustryService.worth("IRON_INGOT");
        assertTrue(iron.get(0).contains("0,16 $") && iron.get(0).contains("10,24 $") && iron.get(0).contains("(64)"), iron.toString());
        assertTrue(iron.getLast().contains("0,80 $") && iron.getLast().contains("51,20 $"), iron.toString());
        assertTrue(iron.get(0).contains("AutoSprzedawca dostanie") && iron.get(1).contains("Ty w /sklep rotacja"), iron.toString());
        assertTrue(IndustryService.worth("COBBLESTONE").get(0).contains("0,006 $"), IndustryService.worth("COBBLESTONE").toString());
        assertTrue(IndustryService.worth("ENDER_PEARL").get(0).contains("(16)"));
        assertEquals(1, IndustryService.worth("TORCHFLOWER").size());
    }
}
