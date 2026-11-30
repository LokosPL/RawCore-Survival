package pl.lokos.core.rtp;

import java.util.Locale;

/**
 * Only harmless passable plants may share the player's feet/head space.
 * Passability alone is NOT sufficient: fluids, fire and dangerous plants
 * may be passable and must still be rejected.
 */
public final class RtpCoverPolicy {
    private RtpCoverPolicy(){}
    public static boolean safe(String material,boolean passable){
        if(!passable||material==null)return false;
        String name=material.toUpperCase(Locale.ROOT);
        for(String hazard:new String[]{
                "WATER","LAVA","FIRE","MAGMA","BERRY_BUSH",
                "WITHER_ROSE","POWDER_SNOW","COBWEB","WEB",
                "CACTUS","CAMPFIRE","PORTAL","POINTED_DRIPSTONE",
                "TRIPWIRE","PITCHER_CROP","SWEET_BERRY"
        }){
            if(name.contains(hazard))return false;
        }
        return true;
    }
}
