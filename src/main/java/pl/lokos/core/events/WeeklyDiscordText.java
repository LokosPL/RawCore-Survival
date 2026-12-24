package pl.lokos.core.events;

import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.market.MarketOrdersService;
import pl.lokos.core.market.WeeklyDemand;
import pl.lokos.core.market.DemandRotation;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/** Readable Discord prose; untrusted names are escaped before adding authored markdown. */
public final class WeeklyDiscordText {
    public record MoneyLeader(String name, long cents) {}
    public record ZoneLeader(String owner, long points) {}
    public record BestRaid(String thief, String owner, String loot) {}

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
    private static final DateTimeFormatter ROTATION_TIME=DateTimeFormatter.ofPattern("dd.MM HH:mm")
            .withZone(DemandRotation.ZONE);

    private WeeklyDiscordText() {}

    public static String orders(long now, List<WeeklyDemand.Demand> demands) {
        return orders(now,demands,DemandRotation.BOOST_POOL_CENTS);
    }

    public static String orders(long now,List<WeeklyDemand.Demand> demands,long boostRemainingCents) {
        var rotation=DemandRotation.period(now);
        var boost=DemandRotation.boost(now);
        StringBuilder out=new StringBuilder("**Skup • bieżąca rotacja**\n")
                .append(ROTATION_TIME.format(Instant.ofEpochMilli(rotation.start()))).append("–")
                .append(ROTATION_TIME.format(Instant.ofEpochMilli(rotation.end()))).append("\n\n")
                .append("**").append(demands.size()).append(" surowce** z puli **").append(WeeklyDemand.ROTATING_SIZE).append("**. Płacimy **")
                .append(100+WeeklyDemand.MIN_BONUS).append("–").append(100+WeeklyDemand.MAX_BONUS).append("% ceny bazowej**. ")
                .append("Nowy zestaw co **2–3 dni**.\n\n")
                .append("**📦 Aktualne ceny skupu**\n\n");
        for (WeeklyDemand.Demand base : demands) {
            var demand=DemandRotation.effectiveDemand(base,now);
            out.append(MarketOrdersService.name(demand.material())).append(" — **")
                    .append(EconomyManager.format(demand.unitCents())).append(" $/szt.**");
            if(DemandRotation.unlimited(demand.material(),now))out.append(" ⚡ **BOOST • WSPÓLNA PULA**");
            out.append("\n");
        }
        out.append("\n");
        if(boost!=null){
            out.append("**⚡ Boost skupu trwa**\n")
                    .append(MarketOrdersService.name(boost.material())).append(" — cena wyższa o **")
                    .append(boost.percent()).append("%**, bez osobistego limitu sztuk.\n")
                    .append("Pozostała pula boosta: **").append(EconomyManager.format(Math.clamp(boostRemainingCents,0,DemandRotation.BOOST_POOL_CENTS)))
                    .append(" $**. Sprzedaż do jej wyczerpania lub końca czasu.\n")
                    .append("Do **").append(ROTATION_TIME.format(Instant.ofEpochMilli(boost.end())))
                    .append("** (<t:").append(boost.end()/1000).append(":R>).\n\n");
        }else{
            var next=DemandRotation.nextBoost(now);
            out.append("**⚡ Najbliższy boost**\n")
                    .append(MarketOrdersService.name(next.material())).append(" — **+").append(next.percent())
                    .append("%**, pula **").append(EconomyManager.format(DemandRotation.BOOST_POOL_CENTS)).append(" $**.\n")
                    .append("Start: **").append(ROTATION_TIME.format(Instant.ofEpochMilli(next.start()))).append("**.\n\n");
        }
        return out.append("**Limity zwykłego skupu**\n")
                .append("Zwykłe oferty mają limit na gracza i na serwer. Boost pomija limit sztuk na osobę, ale ma wspólną pulę pieniędzy. Skup dzieli dzienny budżet nagród z aktywnościami.\n\n")
                .append("**Gdzie sprzedać?**\n")
                .append("`/sklep` → **Rotacja skupu**\n")
                .append("Następna zmiana: <t:").append(rotation.end()/1000).append(":F>.")
                .toString();
    }

    /** Null section sources are unavailable, while empty lists represent an available empty ranking. */
    public static String summary(long now, List<MoneyLeader> richest, List<ZoneLeader> zone,
                                 Integer raidWins, Integer defended, BestRaid best, Long sold) {
        StringBuilder out = new StringBuilder(period(now));
        boolean hasSection = false;
        if (richest != null) {
            section(out, "💰 Najbogatsi");
            if (richest.isEmpty()) out.append("Brak wyników do pokazania.\n");
            for (int i = 0; i < Math.min(5, richest.size()); i++) {
                MoneyLeader row = richest.get(i);
                out.append("**").append(i + 1).append(".** ").append(player(row.name()))
                        .append(" — **").append(EconomyManager.format(row.cents())).append(" $**\n");
            }
            hasSection = true;
        }
        if (zone != null) {
            section(out, "⚔ Wojna o Strefę");
            if (zone.isEmpty()) out.append("W tym tygodniu nikt nie punktował.\n");
            for (int i = 0; i < Math.min(3, zone.size()); i++) {
                ZoneLeader row = zone.get(i);
                out.append("**").append(i + 1).append(".** ").append(player(row.owner()))
                        .append(" — **").append(row.points()).append(" pkt**\n");
            }
            hasSection = true;
        }
        if (raidWins != null && defended != null) {
            section(out, "🔓 Napady");
            out.append("Udane napady: **").append(raidWins).append("**\n")
                    .append("Obronione napady: **").append(defended).append("**\n");
            if (best != null) {
                out.append("\n**Najlepszy napad**\n")
                        .append(player(best.thief())).append(" → ").append(player(best.owner())).append('\n')
                        .append("Łup: ").append(field(best.loot(), 160)).append('\n');
            }
            hasSection = true;
        }
        if (sold != null) {
            section(out, "📦 Skup serwera");
            out.append("W tym tygodniu gracze sprzedali serwerowi **").append(sold).append(" szt. surowców**.\n");
            hasSection = true;
        }
        if (!hasSection) out.append("\n\nSpokojny tydzień na serwerze.");
        return out.toString().strip();
    }

    private static String period(long now) {
        var monday = Instant.ofEpochMilli(now).atZone(WeeklyCycle.ZONE).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return "**Tydzień " + DATE.format(monday) + "–" + DATE.format(monday.plusDays(6)) + "**";
    }

    private static void section(StringBuilder out, String title) {
        while (!out.isEmpty() && out.charAt(out.length() - 1) == '\n') out.setLength(out.length() - 1);
        out.append("\n\n**").append(title).append("**\n\n");
    }

    private static String player(String name) {
        return field(name == null || name.isBlank() ? "Nieznany gracz" : name, 64);
    }

    private static String field(String value, int maxLength) {
        String plain = Colors.plain(value == null ? "" : value).replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]+", " ")
                .replaceAll("\\s+", " ").strip();
        if (plain.length() > maxLength) plain = plain.substring(0, maxLength - 1) + "…";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if ("\\`*_~|<>[]()#".indexOf(c) >= 0) out.append('\\');
            out.append(c);
            if (c == '@') out.append('\u200B');
        }
        return out.toString();
    }
}
