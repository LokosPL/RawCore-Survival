package pl.lokos.core.backup;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class DeathRemainsClaimPolicyTest {
    private final UUID owner=UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final UUID stranger=UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final long expired=200_000L;

    @Test void onlyOwnerOfVerifiedEscrowMayClaim(){
        assertTrue(DeathRemainsClaimPolicy.allowed(true,true,false,
                owner,owner,expired,expired-1));
        assertFalse(DeathRemainsClaimPolicy.allowed(true,true,false,
                owner,stranger,expired,expired-1));
    }
    @Test void defaultFeatureOffRefuses(){
        assertFalse(DeathRemainsClaimPolicy.allowed(false,true,false,
                owner,owner,expired,expired-1));
    }
    @Test void normalDropsAndKeepInventoryNeverClaimable(){
        assertFalse(DeathRemainsClaimPolicy.allowed(true,false,false,
                owner,owner,expired,expired-1));
        assertFalse(DeathRemainsClaimPolicy.allowed(true,true,true,
                owner,owner,expired,expired-1));
    }
    @Test void expiryCannotBeResetOnRestart(){
        assertFalse(DeathRemainsClaimPolicy.allowed(true,true,false,
                owner,owner,expired,expired));
        assertFalse(DeathRemainsClaimPolicy.allowed(true,true,false,
                owner,owner,expired,expired+1000));
    }
    @Test void missingOwnerAndNegativeClockRefused(){
        assertFalse(DeathRemainsClaimPolicy.allowed(true,true,false,
                null,owner,expired,expired-1));
        assertFalse(DeathRemainsClaimPolicy.allowed(true,true,false,
                owner,owner,expired,-1));
    }
    @Test void emptyInventoryIncludesCursorAndEquipment(){
        assertTrue(DeathRemainsClaimPolicy.inventoryEmpty(true,true,true,true));
        assertFalse(DeathRemainsClaimPolicy.inventoryEmpty(false,true,true,true));
        assertFalse(DeathRemainsClaimPolicy.inventoryEmpty(true,false,true,true));
        assertFalse(DeathRemainsClaimPolicy.inventoryEmpty(true,true,false,true));
        assertFalse(DeathRemainsClaimPolicy.inventoryEmpty(true,true,true,false));
    }
}
