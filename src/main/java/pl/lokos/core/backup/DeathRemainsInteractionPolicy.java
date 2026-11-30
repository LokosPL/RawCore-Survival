package pl.lokos.core.backup;

/** One geometry and click policy for both Paper attack event paths. */
public final class DeathRemainsInteractionPolicy {
    private DeathRemainsInteractionPolicy(){}
    public static final double HEAD_CENTER_ABOVE_FLOOR=.42;
    public static final double LABEL_ABOVE_FLOOR=1.30;
    public static final double HITBOX_ABOVE_FLOOR=0;
    public static final float HITBOX_WIDTH=.85f;
    public static final float HITBOX_HEIGHT=.90f;
    public static final long CLICK_DEBOUNCE_MILLIS=350L;
    public static boolean canOpenAgain(long previous,long now){
        return previous<=0||now<previous||now-previous>=CLICK_DEBOUNCE_MILLIS;
    }
    public enum Click {RIGHT_HAND,RIGHT_OFFHAND,PRE_ATTACK,DAMAGE}
    public static boolean opens(String role,Click click){
        return DeathRemainsRenderCounts.HITBOX.equals(role)
                &&click!=Click.RIGHT_OFFHAND;
    }
    public static double floorY(double recordedY){
        return Math.floor(recordedY);
    }
    public static boolean containsSkull(double headY,double interactionBottomY){
        double relative=headY-interactionBottomY;
        return relative>=0&&relative<=HITBOX_HEIGHT;
    }
}
