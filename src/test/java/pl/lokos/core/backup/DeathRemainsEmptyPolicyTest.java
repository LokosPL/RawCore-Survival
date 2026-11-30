package pl.lokos.core.backup;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DeathRemainsEmptyPolicyTest {
    @Test void emptyInventoryNeverCreatesHeadAndUsesCosmeticEffect(){
        assertFalse(DeathRemainsEmptyPolicy.createHead(0));
        assertTrue(DeathRemainsEmptyPolicy.visualLightning(0));
        assertFalse(DeathRemainsClaimPolicy.inventoryEmpty(false,true,true,true));
        assertTrue(DeathRemainsClaimPolicy.inventoryEmpty(true,true,true,true));
    }
    @Test void playerKillerReceivesTitleButMobAndEnvironmentDoNot(){
        assertTrue(DeathRemainsEmptyPolicy.killerTitle(0,true));
        assertFalse(DeathRemainsEmptyPolicy.killerTitle(0,false));
        assertFalse(DeathRemainsEmptyPolicy.killerTitle(2,true));
    }
    @Test void occupiedInventoryGetsHeadWithoutLightning(){
        assertTrue(DeathRemainsEmptyPolicy.createHead(1));
        assertFalse(DeathRemainsEmptyPolicy.visualLightning(1));
    }
}
