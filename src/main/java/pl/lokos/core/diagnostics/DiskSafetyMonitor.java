package pl.lokos.core.diagnostics;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Low-cost async disk warning; never deletes data, chunks or backups.
 * The plugin's SQL/World critical errors remain independent of this monitor.
 */
public final class DiskSafetyMonitor {
    private static final long TWO_GIB=2L*1024*1024*1024;
    private static final long WARN_INTERVAL_NANOS=TimeUnit.MINUTES.toNanos(30);
    private final JavaPlugin plugin;
    private BukkitTask task;
    private volatile long lastWarningNanos;

    public DiskSafetyMonitor(JavaPlugin plugin) {
        this.plugin=Objects.requireNonNull(plugin);
    }

    public static boolean lowSpace(long freeBytes,long thresholdBytes) {
        return freeBytes>=0 && freeBytes<thresholdBytes;
    }

    public void start() {
        if(task!=null)return;
        // Filesystem operations may block: never sample disk on Paper's tick thread.
        task=Bukkit.getScheduler().runTaskTimerAsynchronously(plugin,this::check,
                20L*60,20L*60*5);
    }

    private void check() {
        try {
            FileStore store=Files.getFileStore(plugin.getDataFolder().toPath());
            long free=store.getUsableSpace();
            long total=store.getTotalSpace();
            // Skip warnings for legitimately tiny (< 4 GiB) test volumes.
            if(total<TWO_GIB*2 || !lowSpace(free,TWO_GIB))return;
            long now=System.nanoTime();
            if(lastWarningNanos!=0 && now-lastWarningNanos<WARN_INTERVAL_NANOS)return;
            lastWarningNanos=now;
            plugin.getLogger().warning(""+pl.lokos.core.config.GeneralConfig.active().serverName()+" DYSK: pozostalo "
                    +free/(1024*1024)+" MiB na wolumenie danych serwera. "
                    +"Sprawdz kopie zapasowe, przyrost swiata i pojemnosc dysku; "
                    +"Core nie usuwa plikow automatycznie.");
        } catch(IOException | SecurityException error) {
            long now=System.nanoTime();
            if(lastWarningNanos==0||now-lastWarningNanos>=WARN_INTERVAL_NANOS){
                lastWarningNanos=now;
                plugin.getLogger().warning(""+pl.lokos.core.config.GeneralConfig.active().serverName()+" DYSK: blad odczytu wolnego miejsca: "
                        +error.getClass().getSimpleName());
            }
        }
    }

    public void stop(){
        if(task!=null){task.cancel();task=null;}
    }
}
