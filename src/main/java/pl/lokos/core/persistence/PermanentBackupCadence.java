package pl.lokos.core.persistence;

/** Rate-limits only recurring automatic permanent snapshots, never manual/shutdown backups.
 * The periodic task still runs every five minutes; in a quiet server the durable
 * recovery point is refreshed at least every ~30-35 minutes (tick alignment).
 */
public final class PermanentBackupCadence {
    public static final long ACTIVE_MS=300_000L;
    public static final long IDLE_MS=1_800_000L;
    private long lastSucceededAt=Long.MIN_VALUE;
    private boolean running;
    private boolean retry;

    public synchronized boolean begin(long now,boolean anyOnlinePlayers){
        if(running)return false;
        long interval=anyOnlinePlayers?ACTIVE_MS:IDLE_MS;
        if(!retry && lastSucceededAt!=Long.MIN_VALUE && now>=lastSucceededAt && now-lastSucceededAt<interval)return false;
        running=true;
        return true;
    }

    public synchronized void complete(long now,boolean success){
        if(success)lastSucceededAt=now;
        retry=!success;
        running=false;
    }
}
