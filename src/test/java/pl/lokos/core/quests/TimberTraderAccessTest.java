package pl.lokos.core.quests;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TimberTraderAccessTest {
    @Test void authenticatedCrewAtATrophyCanUseSuppliesFarFromTheSpawnNpc(){
        assertTrue(TimberTraderAccess.permitted(true,()->true,()->{throw new AssertionError("A local trophy needs no spawn proximity");}));
    }
    @Test void combatAndOtherGameplayBlocksCannotBeBypassedByEitherPointOfPresence(){
        assertFalse(TimberTraderAccess.permitted(false,
                ()->{throw new AssertionError("Blocked player must not query trophy access");},
                ()->{throw new AssertionError("Blocked player must not query live NPCs");}));
    }
    @Test void revokedTrophyMembershipNeedsAnActualLiveSpawnNpcInstead(){
        assertFalse(TimberTraderAccess.permitted(true,()->false,()->false));
        assertTrue(TimberTraderAccess.permitted(true,()->false,()->true));
    }
}
