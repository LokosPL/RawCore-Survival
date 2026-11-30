package pl.lokos.core.backup;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DeathRemainsInteractionPolicyTest {
    @Test void hitboxStartsOnFloorAndEnclosesSkull(){
        assertEquals(0,DeathRemainsInteractionPolicy.HITBOX_ABOVE_FLOOR);
        assertEquals(64,DeathRemainsInteractionPolicy.floorY(64.87));
        assertEquals(-64,DeathRemainsInteractionPolicy.floorY(-63.13));
        assertTrue(DeathRemainsInteractionPolicy.containsSkull(
                DeathRemainsInteractionPolicy.HEAD_CENTER_ABOVE_FLOOR,
                DeathRemainsInteractionPolicy.HITBOX_ABOVE_FLOOR));
        assertTrue(DeathRemainsInteractionPolicy.HITBOX_HEIGHT<1);
        assertTrue(DeathRemainsInteractionPolicy.LABEL_ABOVE_FLOOR
                >DeathRemainsInteractionPolicy.HITBOX_HEIGHT);
    }
    @Test void bothLeftAttackEventsAndRightMainHandOpenOnce(){
        for(var click:new DeathRemainsInteractionPolicy.Click[]{
                DeathRemainsInteractionPolicy.Click.PRE_ATTACK,
                DeathRemainsInteractionPolicy.Click.DAMAGE,
                DeathRemainsInteractionPolicy.Click.RIGHT_HAND})
            assertTrue(DeathRemainsInteractionPolicy.opens("hitbox",click));
        assertFalse(DeathRemainsInteractionPolicy.opens("hitbox",
                DeathRemainsInteractionPolicy.Click.RIGHT_OFFHAND));
        assertFalse(DeathRemainsInteractionPolicy.opens("label",
                DeathRemainsInteractionPolicy.Click.PRE_ATTACK));
    }
    @Test void preAttackAndDamageCallbacksOnSameClickAreDebounced(){
        assertTrue(DeathRemainsInteractionPolicy.canOpenAgain(0,1000));
        assertFalse(DeathRemainsInteractionPolicy.canOpenAgain(1000,1001));
        assertFalse(DeathRemainsInteractionPolicy.canOpenAgain(1000,1349));
        assertTrue(DeathRemainsInteractionPolicy.canOpenAgain(1000,1350));
        assertTrue(DeathRemainsInteractionPolicy.canOpenAgain(1000,999));
    }

}
