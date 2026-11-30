package pl.lokos.core.lostfound;

import org.bukkit.event.inventory.*;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class LostFoundMenuPolicyTest {
    @Test void realInventorySupportsPickingPlacingSplittingAndHotbarSwaps(){
        assertTrue(LostFoundMenuPolicy.localInventoryClick(54,54,ClickType.LEFT,InventoryAction.PICKUP_ALL));
        assertTrue(LostFoundMenuPolicy.localInventoryClick(89,54,ClickType.RIGHT,InventoryAction.PLACE_ONE));
        assertTrue(LostFoundMenuPolicy.localInventoryClick(54,54,ClickType.RIGHT,InventoryAction.PICKUP_HALF));
        assertTrue(LostFoundMenuPolicy.localInventoryClick(80,54,ClickType.NUMBER_KEY,InventoryAction.HOTBAR_SWAP));
        assertTrue(LostFoundMenuPolicy.localDrag(Set.of(54,55,89),54));
    }
    @Test void virtualPreviewCannotBeTakenWithVanillaShiftCollectCloneOrDrag(){
        for(int raw:new int[]{-999,0,44,45,53,90})
            assertFalse(LostFoundMenuPolicy.localInventoryClick(raw,54,ClickType.LEFT,InventoryAction.PICKUP_ALL));
        assertFalse(LostFoundMenuPolicy.localInventoryClick(54,54,ClickType.SHIFT_LEFT,InventoryAction.MOVE_TO_OTHER_INVENTORY));
        assertFalse(LostFoundMenuPolicy.localInventoryClick(54,54,ClickType.DOUBLE_CLICK,InventoryAction.COLLECT_TO_CURSOR));
        assertFalse(LostFoundMenuPolicy.localInventoryClick(54,54,ClickType.MIDDLE,InventoryAction.CLONE_STACK));
        assertFalse(LostFoundMenuPolicy.localDrag(Set.of(0,54),54));
        assertFalse(LostFoundMenuPolicy.localDrag(Set.of(),54));
    }
}
