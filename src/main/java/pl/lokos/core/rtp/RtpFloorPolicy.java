package pl.lokos.core.rtp;

import java.util.Locale;

/** Strict surface policy; absence of a known safe surface denies teleport. */
public final class RtpFloorPolicy {
    private RtpFloorPolicy(){}
    public static boolean safe(String name,boolean solid){
        if(name==null)return false;
        String n=name.toUpperCase(Locale.ROOT);
        // Leaves are a valid top surface regardless of Paper material metadata.
        // The live validator independently rejects waterlogged leaves and
        // requires safe open space above them.
        if(!solid&&!n.endsWith("_LEAVES"))return false;
        // Dry leaf crowns are solid and safe when their headroom is empty.
        // Waterlogged leaves are rejected by the live block-data validator.
        if(n.endsWith("_CORAL")||
                n.endsWith("_CORAL_BLOCK")||n.endsWith("_ICE")||
                n.endsWith("_SLAB")||n.endsWith("_STAIRS")||
                n.endsWith("_BED")||n.endsWith("_CARPET"))return false;
        for(String forbidden:new String[]{
                "LAVA","WATER","FIRE","MAGMA","CACTUS","CAMPFIRE",
                "SWEET_BERRY","POWDER_SNOW","DRIPSTONE","FENCE",
                "WALL","TRAPDOOR","TNT","FARMLAND","WITHER_ROSE",
                "GLASS_PANE","PRESSURE_PLATE","HONEY_BLOCK",
                "SLIME_BLOCK","BUBBLE_COLUMN","COBWEB","WEB"
        }){
            if(n.contains(forbidden))return false;
        }
        return true;
    }
}
