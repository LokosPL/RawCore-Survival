package pl.lokos.core.backup;

/** Empty death behavior is independent of the claim-only inventoryEmpty predicate. */
public final class DeathRemainsEmptyPolicy {
    private DeathRemainsEmptyPolicy(){}
    public static boolean createHead(int capturedSlots){return capturedSlots>0;}
    public static boolean visualLightning(int capturedSlots){return capturedSlots==0;}
    public static boolean killerTitle(int capturedSlots,boolean killedByPlayer){
        return capturedSlots==0&&killedByPlayer;
    }
}
