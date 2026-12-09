package pl.lokos.core.pass;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import pl.lokos.core.mailbox.MailboxEntry;
import pl.lokos.core.mailbox.MailboxService;

/**
 * Things waiting in /odbierz (keys, daily cash, pass items): when a player leaves them for 24 hours the mailbox says so.
 * The first sight of something waiting writes the reminder with a time 24 h ahead, so a restart does not reset the clock;
 * once everything is collected the reminder is withdrawn.
 */
public final class InboxReminders {
    public static final String KEY = "inbox:waiting";
    public static final long AFTER = 24L * 3_600_000L;

    private final MailboxService mailbox;
    private final Function<UUID, CompletableFuture<Integer>> waiting;
    private final Predicate<Player> ready;
    private final Set<UUID> told = ConcurrentHashMap.newKeySet();

    /** {@code waiting}: how many things this player has in /odbierz; {@code ready}: the player may be talked to now. */
    public InboxReminders(MailboxService mailbox, Function<UUID, CompletableFuture<Integer>> waiting, Predicate<Player> ready) {
        this.mailbox = mailbox;
        this.waiting = waiting;
        this.ready = ready;
    }

    public static MailboxEntry.Draft reminder(int count, long now) {
        String what = count == 1 ? "1 rzecz" : count + " rzeczy";
        return new MailboxEntry.Draft(MailboxEntry.Kind.INBOX, KEY, "Nieodebrane nagrody czekają w /odbierz",
                "Masz " + what + " do odebrania, które leżą tam od ponad doby. Odbierz je komendą /odbierz, zanim o nich zapomnisz.",
                "/odbierz", now + AFTER, 0);
    }

    /** Looks at every player who is online now (call about twice an hour). */
    public void sweep() {
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) {
            if (!ready.test(player)) continue;
            UUID id = player.getUniqueId();
            waiting.apply(id).whenComplete((count, error) -> {
                if (error != null || count == null) return;
                if (count == 0) { mailbox.withdraw(id, KEY); told.remove(id); return; }
                mailbox.repository().add(id, reminder(count, System.currentTimeMillis())).thenCompose(added ->
                        added ? CompletableFuture.completedFuture((MailboxEntry) null) : mailbox.repository().find(id, KEY))
                        .whenComplete((entry, failure) -> {
                            if (failure != null || entry == null) return;
                            if (entry.visibleFrom() <= System.currentTimeMillis() && !entry.read() && told.add(id))
                                mailbox.announceTitles(id, List.of(entry.title()));
                        });
            });
        }
    }

    public void forget(UUID player) { told.remove(player); }
}
