package pl.lokos.core.backup;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class DeathRemainsTombstonesTest {
    @Test void successfulSqlDeletionMustNotResurrectAHead(){
        var tombstones=new DeathRemainsTombstones();
        UUID death=UUID.randomUUID();
        long deathExpires=999_000L;
        tombstones.hide(death,deathExpires);
        // A successful SQL deletion is deliberately not an unhide signal.
        assertTrue(tombstones.hidden(death,998_999L));
        tombstones.prune(998_999L);
        assertEquals(1,tombstones.size());
        assertTrue(tombstones.hidden(death,998_999L));
        tombstones.prune(999_000L);
        assertFalse(tombstones.hidden(death,999_000L));
        assertEquals(0,tombstones.size());
    }
    @Test void duplicateReservesOnlyExtendProtection(){
        var tombstones=new DeathRemainsTombstones();
        UUID death=UUID.randomUUID();
        tombstones.hide(death,1_000L);
        tombstones.hide(death,900L);
        assertTrue(tombstones.hidden(death,999L));
        tombstones.hide(death,1_500L);
        assertTrue(tombstones.hidden(death,1_499L));
        assertEquals(1,tombstones.size());
    }
    @Test void unrelatedClaimsAreIndependent(){
        var tombstones=new DeathRemainsTombstones();
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        tombstones.hide(first,1_000L);
        tombstones.hide(second,2_000L);
        tombstones.prune(1_000L);
        assertFalse(tombstones.hidden(first,1_000L));
        assertTrue(tombstones.hidden(second,1_000L));
        assertEquals(1,tombstones.size());
    }
    @Test void invalidInputFailsClosed(){
        var tombstones=new DeathRemainsTombstones();
        assertThrows(NullPointerException.class,()->tombstones.hide(null,1L));
        assertThrows(IllegalArgumentException.class,()->tombstones.hide(UUID.randomUUID(),0L));
        assertThrows(NullPointerException.class,()->tombstones.hidden(null,1L));
    }
}
