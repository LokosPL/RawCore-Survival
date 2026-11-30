package pl.lokos.core.security;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import pl.lokos.core.database.DatabaseManager;

import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

/**
 * Mandatory admission interlock: a Paper server may boot without SQL/Discord
 * for diagnostics, but cannot admit a player until all authorities are ready.
 * A failed SQL heartbeat closes admissions until a controlled restart.
 */
public final class ConnectionAdmissionGate implements Listener {
    // Legacy-section string is required by Paper's async login disallow and
    // the synchronous kickPlayer fallback; never call Bukkit on the async path.
    public static String refusal(){return
            net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
                    .builder().character('§').hexColors()
                    .useUnusualXRepeatedCharacterHexFormat().build()
                    .serialize(pl.lokos.core.helpers.Colors.color(
                            "&#72CFED&l"+pl.lokos.core.config.GeneralConfig.active().serverName()+"\n"
                            + "&#687A8C&m────────────────────────\n\n"
                            + "&#FFC36D• &#FFC36D&lTRWA URUCHAMIANIE SERWERA &#FFC36D•\n\n"
                            + "&#B6B6B6Dostęp będzie możliwy po zakończeniu uruchamiania.\n"
                            + "&#B6B6B6Spróbuj ponownie za chwilę.\n\n"
                            + "&#687A8C» &#72CFED"+pl.lokos.core.config.GeneralConfig.active().serverName()));}
    private static final long SQL_PROBE_MAX_AGE_NANOS = TimeUnit.SECONDS.toNanos(15);

    private final BooleanSupplier snapshotsReady;
    private final BooleanSupplier discordReady;
    private final Logger log;
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private volatile DatabaseManager database;
    private volatile long lastSqlSuccessNanos;
    private volatile boolean failed;

    public ConnectionAdmissionGate(BooleanSupplier snapshotsReady,
                                   BooleanSupplier discordReady, Logger log) {
        this.snapshotsReady=Objects.requireNonNull(snapshotsReady);
        this.discordReady=Objects.requireNonNull(discordReady);
        this.log=Objects.requireNonNull(log);
    }
    public void attach(DatabaseManager database) { this.database=Objects.requireNonNull(database); }
    public void failStartup() { failed=true; }

    /** AND, never OR: no one dependency can bypass a missing authority. */
    public static boolean policy(boolean startupOk, boolean databaseConfigured,
                                 boolean sqlRecentlyHealthy, boolean sqlStateLoaded,
                                 boolean discordConnected) {
        return startupOk && databaseConfigured && sqlRecentlyHealthy
                && sqlStateLoaded && discordConnected;
    }

    /** Diagnostics only; never open admission to silence a startup warning. */
    public String blockedReason(){
        if(failed)return "Błąd inicjalizacji lub utrata SQL — sprawdź wcześniejsze SEVERE i /corestatus w konsoli.";
        if(database==null)return "Baza SQL nie została podłączona.";
        long age=System.nanoTime()-lastSqlSuccessNanos;
        if(lastSqlSuccessNanos==0||age<0||age>SQL_PROBE_MAX_AGE_NANOS)return "Oczekiwanie na aktualny heartbeat SQL.";
        if(!snapshotsReady.getAsBoolean())return "Dane / regiony / receptury / granica nie są jeszcze gotowe.";
        if(!discordReady.getAsBoolean())return "Discord Auth nie potwierdził gotowości.";
        return "Gotowe — wejście otwarte.";
    }
    public boolean admitting() {
        long checked=lastSqlSuccessNanos, age=System.nanoTime()-checked;
        boolean recent=checked!=0 && age>=0 && age<=SQL_PROBE_MAX_AGE_NANOS;
        return policy(!failed,database!=null,recent,
                snapshotsReady.getAsBoolean(),discordReady.getAsBoolean());
    }

    /**
     * Called by Paper's 5s task. Actual SQL work is dispatched to DatabaseManager
     * and NEVER runs on the server tick. On failure stay locked until restart
     * so stale in-memory SQL snapshots cannot be used after reconnection.
     */
    public void probeDatabase() {
        DatabaseManager db=database;
        if(db==null||failed||!inFlight.compareAndSet(false,true))return;
        db.query(connection->{
            if(!connection.isValid(2))throw new SQLException("SQL heartbeat invalid");
            return null;
        }).whenComplete((ignored,error)->{
            inFlight.set(false);
            if(error!=null){
                failed=true;
                log.severe("CORE LOGIN GATE CLOSED: SQL heartbeat failed. "
                        +"Inspect SQL and restart after checking pending writes. "
                        +error.getClass().getSimpleName());
            }else lastSqlSuccessNanos=System.nanoTime();
        });
    }

    private static net.kyori.adventure.text.Component startKick(){
        return pl.lokos.core.motd.ServerListMotd.kick("starting",
                java.util.Map.of());
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void preLogin(AsyncPlayerPreLoginEvent event) {
        if(!admitting())event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,startKick());
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void login(io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent event){
        if(!admitting())event.kickMessage(startKick());
    }
}
