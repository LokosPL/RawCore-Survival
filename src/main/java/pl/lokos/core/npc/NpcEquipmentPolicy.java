package pl.lokos.core.npc;

import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import java.util.Locale;

/** The editor copies only item types, never grants/consumes arbitrary item NBT. */
public final class NpcEquipmentPolicy {
    private NpcEquipmentPolicy(){}
    /** Cursor copy is intentional, but shift/hotbar gestures are not. */
    public static boolean editorClick(ClickType click){
        return click==ClickType.LEFT||click==ClickType.RIGHT;
    }
    public static String slot(int guiSlot){
        return switch(guiSlot){
            case 10->"helm";
            case 19->"klata";
            case 28->"spodnie";
            case 37->"buty";
            case 15->"reka";
            case 24->"lewa";
            default->null;
        };
    }
    public static boolean allowed(String slot,Material material){
        if(slot==null||material==null||material==Material.AIR||material.isLegacy())return false;
        String name=material.name();
        return switch(slot.toLowerCase(Locale.ROOT)){
            case "helm"->name.endsWith("_HELMET")||material==Material.TURTLE_HELMET
                    ||material==Material.CARVED_PUMPKIN||material==Material.PLAYER_HEAD;
            case "klata"->name.endsWith("_CHESTPLATE")||material==Material.ELYTRA;
            case "spodnie"->name.endsWith("_LEGGINGS");
            case "buty"->name.endsWith("_BOOTS");
            case "reka","lewa"->material.isItem();
            default->false;
        };
    }
}
