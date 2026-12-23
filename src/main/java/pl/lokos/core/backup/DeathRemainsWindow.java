package pl.lokos.core.backup;

/** Deterministic 180-second lifetime, shared by SQL receipts and entity views. */
public final class DeathRemainsWindow {
    public static final long TTL_MILLIS=180_000L;
    /** Without a head the owner collects the items at spawn. He has to respawn and walk, so he gets more time. */
    public static final long PICKUP_MILLIS=30*60_000L;
    private DeathRemainsWindow(){}

    public static long expiresAt(long occurredAt) {
        if(occurredAt<=0||occurredAt>Long.MAX_VALUE-TTL_MILLIS)
            throw new IllegalArgumentException("Invalid death timestamp");
        return occurredAt+TTL_MILLIS;
    }

    public static boolean visible(long expiresAt,long now) {
        return now>=0&&now<expiresAt;
    }
}
