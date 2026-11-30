package pl.lokos.core.backup;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
class DeathRemainsRenderCountsTest {
    @Test void oneCompleteRenderExactlyThreeEntities(){
        var roles=Map.of("head",1,"label",1,"hitbox",1);
        assertTrue(DeathRemainsRenderCounts.complete(roles));
        assertFalse(DeathRemainsRenderCounts.duplicate(roles));
        assertEquals(3,DeathRemainsRenderCounts.total(roles));
    }
    @Test void detectsOverlappingCountdownLabels(){
        var roles=Map.of("head",1,"label",2,"hitbox",1);
        assertTrue(DeathRemainsRenderCounts.duplicate(roles));
        assertFalse(DeathRemainsRenderCounts.complete(roles));
    }
    @Test void detectsDuplicateHeadAndInteraction(){
        assertTrue(DeathRemainsRenderCounts.duplicate(Map.of("head",2,"label",1,"hitbox",2)));
        assertFalse(DeathRemainsRenderCounts.complete(Map.of("head",1,"label",1)));
    }
}
