package pl.lokos.core.manager;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.PlayerRepository;
import pl.lokos.core.database.PlayerSnapshot;
import pl.lokos.core.utils.ThreadChecks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

public final class PlayerDataManager {
    private final JavaPlugin plugin;
    private final PlayerRepository repository;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, UUID> onlineSessions = new HashMap<>();
    private boolean closed;
    private record Playtime(UUID session,long startedNanos,long saved){}
    private final java.util.concurrent.ConcurrentHashMap<UUID,Playtime> chatPlaytime=new java.util.concurrent.ConcurrentHashMap<>();
    /** Safe in AsyncChatEvent; only time after authentication is counted. */
    public long playtimeMillis(UUID id){
        Playtime p=chatPlaytime.get(id);return p==null?0:Math.max(0,p.saved())+Math.max(0,(System.nanoTime()-p.startedNanos())/1_000_000L);
    }

    /**
     * Play time for the sidebar (server thread): everything already saved in MySQL for this edition plus this
     * session without the AFK time — the same number the database will hold after the next save.
     */
    public long activePlaytimeMillis(UUID id){
        Playtime p=chatPlaytime.get(id);
        if(p==null)return 0;
        UUID sessionId=onlineSessions.get(id);
        Session session=sessionId==null?null:sessions.get(sessionId);
        long current=session==null?0:session.elapsedMillis();
        return Math.max(0,p.saved())+Math.max(0,current);
    }

    /** Time that does not count as play time: AFK zone and 5 minutes without moving (IdleNotice). */
    private java.util.function.Predicate<UUID> paused = id -> false;
    public void setPaused(java.util.function.Predicate<UUID> paused) {
        this.paused = java.util.Objects.requireNonNull(paused);
    }
    private boolean paused(UUID id) {
        try { return paused.test(id); } catch (RuntimeException notReady) { return false; }
    }
    /** Every second: counts play time only while the player is not paused (called by CorePlugin). */
    public void tick() {
        ThreadChecks.requirePrimaryThread();
        if (closed) return;
        for (Session session : sessions.values()) {
            if (!session.online) continue;
            boolean pause = paused(session.playerId);
            session.captureTime(pause);
            // The vanilla statistic (/profil, TAB) also stops: take back the 20 ticks it added this second.
            Player player = pause ? plugin.getServer().getPlayer(session.playerId) : null;
            if (player != null) {
                int ticks = player.getStatistic(org.bukkit.Statistic.PLAY_ONE_MINUTE);
                player.setStatistic(org.bukkit.Statistic.PLAY_ONE_MINUTE, Math.max(0, ticks - 20));
            }
        }
    }

    public PlayerDataManager(JavaPlugin plugin, PlayerRepository repository) {
        this.plugin = plugin;
        this.repository = repository;
    }

    /** Called after accepting the network grant. */
    public void playerAuthenticated(Player player) {
        ThreadChecks.requirePrimaryThread();
        if (closed || !player.isOnline() || onlineSessions.containsKey(player.getUniqueId())) {
            return;
        }
        long now = System.currentTimeMillis();
        Session session = new Session(UUID.randomUUID(), player.getUniqueId(), player.getName(), now);
        sessions.put(session.sessionId, session);
        onlineSessions.put(session.playerId, session.sessionId);
        chatPlaytime.put(session.playerId,new Playtime(session.sessionId,System.nanoTime(),0));
        repository.playtimeMillis(session.playerId).whenComplete((saved,error)->{
            if(error!=null){plugin.getLogger().log(Level.WARNING,"Nie wczytano czasu gry do limitu czatu",error);return;}
            chatPlaytime.computeIfPresent(session.playerId,(id,current)->current.session().equals(session.sessionId)?new Playtime(current.session(),current.startedNanos(),saved):current);
        });
        repository.recordJoin(session.playerId, session.name, now).whenComplete((result, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Nie udalo sie zapisac dolaczenia gracza " + session.name, error);
            }
        });
    }

    public void playerQuit(Player player) {
        ThreadChecks.requirePrimaryThread();
        chatPlaytime.remove(player.getUniqueId());
        UUID sessionId = onlineSessions.remove(player.getUniqueId());
        if (sessionId == null) {
            return;
        }
        Session session = sessions.get(sessionId);
        if (session != null) {
            session.captureTime(paused(session.playerId));
            session.online = false;
            flush(session);
        }
    }

    public void autosave() {
        ThreadChecks.requirePrimaryThread();
        if (closed) {
            return;
        }
        for (Session session : new ArrayList<>(sessions.values())) {
            if (session.online) {
                session.captureTime(paused(session.playerId));
            }
            flush(session);
        }
    }

    public int onlineCount() {
        return onlineSessions.size();
    }

    private void flush(Session session) {
        if (session.writing || session.elapsedMillis() <= session.persistedMillis) {
            cleanupIfFinished(session);
            return;
        }
        session.writing = true;
        long snapshotMillis = session.elapsedMillis();
        PlayerSnapshot snapshot = session.snapshot(snapshotMillis);
        repository.saveSession(snapshot).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled() || closed) {
                return;
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                session.writing = false;
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING,
                            "Blad zapisu sesji gracza " + session.name + " (ponowienie przy kolejnym autosave)", error);
                    return;
                }
                session.persistedMillis = Math.max(session.persistedMillis, snapshotMillis);
                if (session.elapsedMillis() > session.persistedMillis) {
                    flush(session);
                } else {
                    cleanupIfFinished(session);
                }
            });
        });
    }

    private void cleanupIfFinished(Session session) {
        if (!session.online && !session.writing && session.elapsedMillis() <= session.persistedMillis) {
            sessions.remove(session.sessionId);
        }
    }

    public CompletableFuture<Void> shutdownAndFlush() {
        ThreadChecks.requirePrimaryThread();
        closed = true;
        ArrayList<CompletableFuture<Void>> pending = new ArrayList<>();
        for (Session session : sessions.values()) {
            if (session.online) {
                session.captureTime(paused(session.playerId));
            }
            // Ponowne zapisanie tej samej sesji jest bezpieczne:
            // SQL GREATEST nigdy nie doda dwa razy tego samego czasu.
            pending.add(repository.saveSession(session.snapshot(session.elapsedMillis())));
        }
        sessions.clear();chatPlaytime.clear();
        onlineSessions.clear();
        return CompletableFuture.allOf(pending.toArray(new CompletableFuture[0]));
    }

    private static final class Session {
        private final UUID sessionId;
        private final UUID playerId;
        private final String name;
        private final long startedAt;
        private long lastCaptureNanos = System.nanoTime();
        private long elapsedNanos;
        private long persistedMillis = -1;
        private boolean writing;
        private boolean online = true;

        private Session(UUID sessionId, UUID playerId, String name, long startedAt) {
            this.sessionId = sessionId;
            this.playerId = playerId;
            this.name = name;
            this.startedAt = startedAt;
        }

        /** Adds the time since the last capture, unless the player is paused (AFK zone / idle). */
        private void captureTime(boolean paused) {
            long now = System.nanoTime();
            if (!paused) elapsedNanos += Math.max(0L, now - lastCaptureNanos);
            lastCaptureNanos = now;
        }

        private long elapsedMillis() {
            return elapsedNanos / 1_000_000L;
        }

        private PlayerSnapshot snapshot(long durationMs) {
            return new PlayerSnapshot(sessionId, playerId, name, startedAt,
                    System.currentTimeMillis(), durationMs);
        }
    }
}
