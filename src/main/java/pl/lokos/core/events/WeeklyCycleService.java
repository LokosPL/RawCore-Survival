package pl.lokos.core.events;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.market.MarketOrdersService;
import pl.lokos.core.market.WeeklyDemand;
import pl.lokos.core.notifications.DiscordFeed;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.raid.RaidService;
import pl.lokos.core.raid.RaidState;
import pl.lokos.core.zone.ZoneService;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Announces the shared RawCraft week in game (chat, sound) and on Discord.
 * Everything it says comes from existing Core state: weekly demand, the Abyss
 * schedule, zone points, raid chronicle and balances. Each beat fires once per
 * week (stored in WeeklyCycle.json), also across restarts.
 */
public final class WeeklyCycleService implements AutoCloseable {
    /** Beats already announced, e.g. "2026-W46:WAR"; only the last few weeks are kept. */
    public record State(Set<String> done) {
        public State {
            done = done == null ? Set.of() : Set.copyOf(done);
        }

        public State() {
            this(Set.of());
        }

        State with(String key) {
            java.util.TreeSet<String> next = new java.util.TreeSet<>(done);
            next.add(key);
            while (next.size() > 32) next.pollFirst();
            return new State(next);
        }

        void validate() {
        }
    }

    private final JavaPlugin plugin;
    private final StateFile<State> store;
    private final BukkitTask ticker;
    private volatile DiscordFeed discord = DiscordFeed.NONE;
    private volatile Supplier<EconomyManager> economy = () -> null;
    private volatile Supplier<ZoneService> zone = () -> null;
    private volatile Supplier<PlotsManager> plots = () -> null;
    private volatile Supplier<RaidService> raids = () -> null;
    private volatile Supplier<MarketOrdersService> orders = () -> null;
    private final java.util.Set<String> firing = new java.util.HashSet<>();

    public WeeklyCycleService(JavaPlugin plugin, DatabaseExecutor database) throws IOException {
        this.plugin = plugin;
        this.store = new StateFile<>(plugin.getDataFolder().toPath(), "WeeklyCycle.json", State.class,
                State::new, State::validate, database);
        this.ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 30, 20L * 30);
    }

    public CompletableFuture<Void> ready() {
        return store.ready();
    }

    public void setDiscordFeed(DiscordFeed feed) {
        discord = feed == null ? DiscordFeed.NONE : feed;
    }

    public void setSources(Supplier<EconomyManager> economy, Supplier<ZoneService> zone, Supplier<PlotsManager> plots,
                           Supplier<RaidService> raids, Supplier<MarketOrdersService> orders) {
        this.economy = economy == null ? () -> null : economy;
        this.zone = zone == null ? () -> null : zone;
        this.plots = plots == null ? () -> null : plots;
        this.raids = raids == null ? () -> null : raids;
        this.orders = orders == null ? () -> null : orders;
    }

    private void tick() {
        if (!store.ready().isDone() || store.ready().isCompletedExceptionally()) return;
        long now = System.currentTimeMillis();
        MarketOrdersService demandService=orders.get();
        if(demandService!=null&&demandService.loaded()){
        var period=pl.lokos.core.market.DemandRotation.period(now);
        once(WeeklyDemand.week(period.start())+":DEMAND:"+period.key(),()->{
            long current=System.currentTimeMillis();
            if(period.key().equals(pl.lokos.core.market.DemandRotation.period(current).key()))fire(WeeklyCycle.Beat.ORDERS,current);
        });
        var boost=pl.lokos.core.market.DemandRotation.boost(now);
        if(boost!=null)once(WeeklyDemand.week(boost.start())+":BOOST:"+boost.periodKey(),()->{
            long current=System.currentTimeMillis();
            var live=pl.lokos.core.market.DemandRotation.boost(current);
            if(live==null||!live.equals(boost))return;
            String endsAt=java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                    .withZone(WeeklyCycle.ZONE).format(java.time.Instant.ofEpochMilli(boost.end()));
            broadcastBoost(List.of("&#FFE47A"+MarketOrdersService.name(boost.material())
                    +" &#89E5B0+"+boost.percent()+"% &#E8EEF6do ceny sprzedaży.",
                    "&#E8EEF6Wspólna pula premii: &#FFE47A"+EconomyManager.format(demandService.state().demandBoostLeft(boost.periodKey()))+" $",
                    "&#E8EEF6Do &#FFE47A"+endsAt+" &#E8EEF6lub do wyczerpania puli."));
            discord.post("⚡ Boost skupu • wspólna pula",pl.lokos.core.market.MarketDemandNotices.boostDiscord(current,
                    demandService.state().demandBoostLeft(boost.periodKey())),0xFFE47A);
        });
        }
        var barter=pl.lokos.core.vouchers.BarterRotation.period(now);
        once(WeeklyDemand.week(barter.start())+":BARTER:"+barter.key(),()->{
            long current=System.currentTimeMillis();
            if(!barter.key().equals(pl.lokos.core.vouchers.BarterRotation.period(current).key()))return;
            announce("Nowe zamiany","[prezent]",pl.lokos.core.vouchers.ExchangeNotices.lines(current),"/wymiana zamiana");
            discord.post("🔁 Nowe zamiany u NPC Wymiana",pl.lokos.core.vouchers.ExchangeNotices.discord(current),0x9CF2FF);
        });
        for (WeeklyCycle.Beat beat : WeeklyCycle.due(now)) {
            once(beat.key(now),()->fire(beat,now));
        }
    }

    private void once(String key,Runnable action){
            if (store.get().done().contains(key) || !firing.add(key)) return;
            store.updateCommitted(s -> s.with(key)).whenComplete((ok, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
                firing.remove(key);
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING, "Tydzień RawCraft: nie zapisano " + key, error);
                    return;
                }
                try {
                    action.run();
                } catch (RuntimeException failure) {
                    plugin.getLogger().log(Level.WARNING, "Tydzień RawCraft: błąd ogłoszenia " + key, failure);
                }
            }));
    }

    /** Text lines (chat colours) of what a beat brings; also used by the /wydarzenia hub. */
    public List<String> details(WeeklyCycle.Beat beat, long now) {
        List<String> lines = new ArrayList<>();
        switch (beat) {
            case ORDERS -> {
                lines.addAll(pl.lokos.core.market.MarketDemandNotices.orderLines(now));
            }
            case WAR -> {
                lines.add("&#A8B7C9Piątek &f18:00–23:00&#A8B7C9: punkty Strefy &#FF727F×2");
                lines.add("&#A8B7C9Nagrody w poniedziałek dla 3 najlepszych działek.");
                lines.add("&#A8B7C9Szczegóły: &f/strefa");
            }
            case SUMMARY -> {
                lines.add("&#A8B7C9Niedziela 20:00 na Discordzie:");
                lines.add("&#A8B7C9najbogatsi, Strefa, najlepszy napad i obrony.");
            }
        }
        return lines;
    }

    private void fire(WeeklyCycle.Beat beat, long now) {
        if (beat == WeeklyCycle.Beat.SUMMARY) {
            summary(now);
            return;
        }
        List<String> lines = details(beat, now);
        broadcast(beat, lines);
        if (beat == WeeklyCycle.Beat.ORDERS) {
            MarketOrdersService demandSource=orders.get();
            long remaining=demandSource!=null&&demandSource.loaded()
                    ?demandSource.state().demandBoostLeft(pl.lokos.core.market.DemandRotation.period(now).key())
                    :pl.lokos.core.market.DemandRotation.BOOST_POOL_CENTS;
            discord.post(icon(beat) + " " + beat.title,
                    WeeklyDiscordText.orders(now, pl.lokos.core.market.DemandRotation.demands(now),remaining), color(beat));
            return;
        }
        StringBuilder text = new StringBuilder();
        for (String line : lines) text.append(Colors.plain(line)).append('\n');
        discord.post(icon(beat) + " " + beat.title, text.toString().strip(), color(beat));
    }

    private static String icon(WeeklyCycle.Beat beat) {
        return switch (beat) {
            case ORDERS -> "📦";
            case WAR -> "⚔";
            case SUMMARY -> "🏆";
        };
    }

    private static int color(WeeklyCycle.Beat beat) {
        return Integer.parseInt(beat.color.substring(1), 16);
    }

    private void broadcast(WeeklyCycle.Beat beat, List<String> lines) {
        String icon = switch (beat) { case ORDERS -> "[moneta]"; case WAR -> "[event]"; case SUMMARY -> "[puchar]"; };
        announce(beat.title, icon, lines, switch (beat) { case ORDERS -> "/sklep rotacja"; case WAR -> "/strefa"; case SUMMARY -> "/wydarzenia"; });
    }

    private void broadcastBoost(List<String> lines){
        announce("Boost skupu","[moneta]",lines,"/sklep rotacja");
    }

    /** The common announcement card; the command is its last line, so a body line that only names it is left out. */
    private static void announce(String title,String icon,List<String> lines,String command){
        for(Player player:Bukkit.getOnlinePlayers()){
            var card=pl.lokos.core.helpers.ChatCard.titled(title).icon(player,icon);
            for(String line:lines)if(!Colors.plain(line).contains(command))card.line(line);
            player.sendMessage(card.command(command).build());
            CoreSounds.play(player,CoreSounds.WEEK_START,0.8f,1.0f);
        }
    }

    /** Sunday post: richest players, zone leaders, best raid and defences of the week. */
    public String summaryText(long now) {
        List<WeeklyDiscordText.MoneyLeader> richest = null;
        List<WeeklyDiscordText.ZoneLeader> leaders = null;
        Integer wins = null, defended = null;
        WeeklyDiscordText.BestRaid bestRaid = null;
        Long sold = null;
        EconomyManager money = economy.get();
        if (money != null) {
            List<Map.Entry<String, EconomyState.Account>> rows = new ArrayList<>(money.state().accounts().entrySet());
            rows.sort((a, b) -> Long.compare(b.getValue().moneyCents(), a.getValue().moneyCents()));
            richest = rows.stream().limit(5).map(row -> new WeeklyDiscordText.MoneyLeader(
                    row.getValue().lastName(), row.getValue().moneyCents())).toList();
        }
        ZoneService war = zone.get();
        PlotsManager land = plots.get();
        if (war != null) {
            List<Map.Entry<String, Long>> rows = new ArrayList<>(war.state().points().entrySet());
            rows.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
            leaders = new ArrayList<>();
            for (int i = 0; i < Math.min(3, rows.size()); i++) {
                var plot = land == null ? null : land.state().plots().get(rows.get(i).getKey());
                leaders.add(new WeeklyDiscordText.ZoneLeader(plot == null ? "Nieznana działka" : plot.ownerName(),
                        rows.get(i).getValue()));
            }
        }
        RaidService raid = raids.get();
        if (raid != null) {
            long since = now - 7L * 24 * 3_600_000L;
            wins = 0;
            defended = 0;
            RaidState.Chronicle best = null;
            for (RaidState.Chronicle c : raid.chronicle()) {
                if (c.at() < since) continue;
                if (c.defended()) defended++;
                else {
                    wins++;
                    if (best == null || c.value() > best.value()) best = c;
                }
            }
            if (best != null)
                bestRaid = new WeeklyDiscordText.BestRaid(best.thief(), best.owner(), best.loot());
        }
        MarketOrdersService market = orders.get();
        if (market != null && market.loaded()) {
            String week = WeeklyDemand.week(now);
            sold = market.state().weeklySold().getOrDefault(week,0L);
        }
        return WeeklyDiscordText.summary(now, richest, leaders, wins, defended, bestRaid, sold);
    }

    private void summary(long now) {
        String text = summaryText(now);
        discord.post("🏆 Podsumowanie tygodnia", text.isBlank() ? "Spokojny tydzień na serwerze." : text, color(WeeklyCycle.Beat.SUMMARY));
        var card = new pl.lokos.core.chat.AutoAnnouncementCatalog.Notice(
                "PODSUMOWANIE TYGODNIA",
                List.of("Sprawdź na Discordzie topki, najlepszy napad i wyniki Wojny o Strefę.",
                        "Oferty skupu i termin kolejnej rotacji znajdziesz na rynku."),
                "/market skup", false, "[megafon]");
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.sendMessage(pl.lokos.core.chat.AutoAnnouncementCatalog.render(card, player));
            CoreSounds.play(player, CoreSounds.WEEK_START, 0.8f, 1.0f);
        }
    }

    @Override
    public void close() {
        ticker.cancel();
        store.close();
    }
}
