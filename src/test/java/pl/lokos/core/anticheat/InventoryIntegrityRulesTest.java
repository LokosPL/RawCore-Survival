package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InventoryIntegrityRulesTest {
    @Test void enchantmentsAreNormalUnusualOrImpossible(){
        assertFalse(InventoryIntegrityListener.invalidEnchantment(5,5));assertFalse(InventoryIntegrityListener.unusualEnchantment(5,5));
        assertTrue(InventoryIntegrityListener.unusualEnchantment(6,5));assertFalse(InventoryIntegrityListener.invalidEnchantment(10,5));
        assertTrue(InventoryIntegrityListener.invalidEnchantment(11,5));assertTrue(InventoryIntegrityListener.invalidEnchantment(0,5));
        assertTrue(InventoryIntegrityListener.invalidEnchantment(255,1));
    }
    @Test void onlyStacksAboveTheGameLimitAreSuspicious(){
        assertFalse(InventoryIntegrityListener.oversized(64,64));assertTrue(InventoryIntegrityListener.oversized(65,64));
        assertTrue(InventoryIntegrityListener.oversized(2,1));assertFalse(InventoryIntegrityListener.oversized(99,99));
    }
}
