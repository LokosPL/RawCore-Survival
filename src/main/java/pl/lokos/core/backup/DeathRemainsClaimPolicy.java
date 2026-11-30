package pl.lokos.core.backup;

import java.util.Objects;
import java.util.UUID;

/**
 * Pure admission predicate used by both the GUI and the final claim path.
 * This is a conservative custody policy, not evidence of an SQL lease.
 */
public final class DeathRemainsClaimPolicy {
    private DeathRemainsClaimPolicy(){}

    public static boolean allowed(boolean featureEnabled,boolean escrowed,
                                  boolean keepInventory,UUID owner,UUID claimant,
                                  long expiresAt,long now){
        return featureEnabled && escrowed && !keepInventory
                && owner!=null && owner.equals(claimant)
                && now>=0 && DeathRemainsWindow.visible(expiresAt,now);
    }

    public static boolean inventoryEmpty(boolean storageEmpty,boolean armorEmpty,
                                         boolean extrasEmpty,boolean cursorEmpty){
        return storageEmpty&&armorEmpty&&extrasEmpty&&cursorEmpty;
    }
}
