package pl.lokos.core.crates;

/**
 * Pure rules for the AFK slime bounce. Velocity is smaller than a normal
 * Minecraft jump (0.42). Guarding the landing and the cooldown prevents
 * per-tick acceleration, infinite upward stacking and a velocity launch.
 */
public final class AfkSlimeBouncePolicy {
    private AfkSlimeBouncePolicy(){}
    public static final double UPWARD_VELOCITY=0.29D;
    public static final long COOLDOWN_TICKS=16L;

    public static boolean shouldBounce(boolean inAfk,boolean onSlime,boolean onGround,
                                       boolean activePlayer,boolean sneaking,
                                       double currentYVelocity,long ticks,long lastBounceTick){
        return inAfk&&onSlime&&onGround&&activePlayer&&!sneaking
                &&Double.isFinite(currentYVelocity)&&currentYVelocity>=-0.12D&&currentYVelocity<=0.08D
                &&ticks-lastBounceTick>=COOLDOWN_TICKS;
    }
}
