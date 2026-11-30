package pl.lokos.core.lostfound;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import java.util.Set;

/** Only gestures confined to the real lower inventory can use vanilla handling. */
public final class LostFoundMenuPolicy {
    private LostFoundMenuPolicy(){}
    private static final Set<InventoryAction> LOCAL=Set.of(
            InventoryAction.NOTHING,InventoryAction.PICKUP_ALL,InventoryAction.PICKUP_SOME,
            InventoryAction.PICKUP_HALF,InventoryAction.PICKUP_ONE,InventoryAction.PLACE_ALL,
            InventoryAction.PLACE_SOME,InventoryAction.PLACE_ONE,InventoryAction.SWAP_WITH_CURSOR,
            InventoryAction.HOTBAR_SWAP,InventoryAction.HOTBAR_MOVE_AND_READD,
            InventoryAction.DROP_ALL_SLOT,InventoryAction.DROP_ONE_SLOT);
    public static boolean localInventoryClick(int raw,int top,ClickType click,InventoryAction action){
        return raw>=top&&raw<top+36&&click!=ClickType.DOUBLE_CLICK
                &&click!=ClickType.SHIFT_LEFT&&click!=ClickType.SHIFT_RIGHT&&LOCAL.contains(action);
    }
    public static boolean localDrag(Set<Integer> slots,int top){
        return !slots.isEmpty()&&slots.stream().allMatch(slot->slot>=top&&slot<top+36);
    }
}
