package pl.lokos.core.cosmetics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StaffWingsTest {
    @Test void rawcraftWingsAreStaffOnly(){
        var wings=CosmeticCatalog.get("wings_rawcraft");
        assertNotNull(wings);
        assertEquals(CosmeticCatalog.Slot.WINGS,wings.slot());
        assertEquals(CosmeticCatalog.Source.STAFF,wings.source());
        assertFalse(wings.hint().isBlank());
        assertEquals(java.util.List.of(wings),CosmeticCatalog.inSource(CosmeticCatalog.Source.STAFF));
        assertFalse(CosmeticPool.defaults().containsKey("voucher_wings_rawcraft_rnd"),"nie do wylosowania ze skrzyni");
    }
    @Test void onlyAdminAndOwnerRanksGetThemAutomatically(){
        for(var rank:CosmeticService.RANK_REWARDS.entrySet()){
            boolean staff=rank.getKey().equals("admin")||rank.getKey().equals("wlasciciel");
            assertEquals(staff,rank.getValue().contains("wings_rawcraft"),rank.getKey());
            rank.getValue().forEach(id->assertTrue(CosmeticCatalog.known(id),id));
        }
    }
}
