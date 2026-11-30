package pl.lokos.core.events;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/**
 * One shared RawCraft week, so players know when to log in:
 * Monday – new weekly orders, Wednesday – Abyss evening, Friday – zone war (points ×2),
 * Sunday – summary on Discord. Pure time rules; {@link WeeklyCycleService} does the announcing.
 */
public final class WeeklyCycle {
    public static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    /** Friday zone war: points count double in this window. */
    public static final LocalTime WAR_FROM = LocalTime.of(18, 0), WAR_TO = LocalTime.of(23, 0);
    /** A beat that is more than this late (server was off) is skipped, not announced. */
    public static final long LATE_LIMIT = 6L * 3_600_000L;

    public enum Beat {
        ORDERS(DayOfWeek.MONDAY, LocalTime.of(0, 5), "Nowa rotacja skupu",
                "Lepsze ceny skupu drewna, budulca i plonów", "EMERALD", "#89E5B0"),
        WAR(DayOfWeek.FRIDAY, WAR_FROM, "Wojna o Strefę",
                "18:00–23:00 punkty strefy ×2", "IRON_SWORD", "#FF727F"),
        SUMMARY(DayOfWeek.SUNDAY, LocalTime.of(20, 0), "Podsumowanie tygodnia",
                "Topki, najlepszy napad i rekordy na Discordzie", "WRITABLE_BOOK", "#FFE47A");

        public final DayOfWeek day;
        public final LocalTime time;
        public final String title, hint, icon, color;

        Beat(DayOfWeek day, LocalTime time, String title, String hint, String icon, String color) {
            this.day = day;
            this.time = time;
            this.title = title;
            this.hint = hint;
            this.icon = icon;
            this.color = color;
        }

        /** When this beat happens in the week containing {@code now}. */
        public ZonedDateTime at(long now) {
            ZonedDateTime local = Instant.ofEpochMilli(now).atZone(ZONE);
            return local.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toLocalDate()
                    .plusDays(day.getValue() - 1L).atTime(time).atZone(ZONE);
        }

        /** Unique id of this beat in the week of {@code now}, e.g. "2026-W46:WAR". */
        public String key(long now) {
            return pl.lokos.core.zone.ZoneRules.weekKey(at(now).toInstant().toEpochMilli()) + ":" + name();
        }
    }

    private WeeklyCycle() {
    }

    /** The beat of a given day of the week, or null. */
    public static Beat of(DayOfWeek day) {
        for (Beat beat : Beat.values()) if (beat != Beat.ORDERS && beat.day == day) return beat;
        return null;
    }

    /** Beats whose time has come this week but at most {@link #LATE_LIMIT} ago. */
    public static List<Beat> due(long now) {
        return java.util.Arrays.stream(Beat.values()).filter(beat -> beat != Beat.ORDERS).filter(beat -> {
            long at = beat.at(now).toInstant().toEpochMilli();
            return now >= at && now - at <= LATE_LIMIT;
        }).toList();
    }

    /** Zone war multiplier: 2 on Friday 18:00–23:00 (Warsaw), otherwise 1. */
    public static int zoneMultiplier(long now) {
        ZonedDateTime local = Instant.ofEpochMilli(now).atZone(ZONE);
        if (local.getDayOfWeek() != DayOfWeek.FRIDAY) return 1;
        LocalTime time = local.toLocalTime();
        return !time.isBefore(WAR_FROM) && time.isBefore(WAR_TO) ? 2 : 1;
    }

    /** The next beat after {@code now} (wraps to next week). */
    public static Beat next(long now) {
        Beat best = null;
        long bestAt = Long.MAX_VALUE;
        for (Beat beat : Beat.values()) {
            if (beat == Beat.ORDERS) continue;
            long at = beat.at(now).toInstant().toEpochMilli();
            if (at <= now) at = beat.at(now).plusWeeks(1).toInstant().toEpochMilli();
            if (at < bestAt) {
                bestAt = at;
                best = beat;
            }
        }
        return best;
    }

    /** "za 2 d 4 h" / "za 35 min" / "teraz". */
    public static String until(long now, long at) {
        long minutes = (at - now) / 60_000L;
        if (minutes <= 0) return "teraz";
        if (minutes < 60) return "za " + minutes + " min";
        long hours = minutes / 60;
        if (hours < 24) return "za " + hours + " h " + minutes % 60 + " min";
        return "za " + hours / 24 + " d " + hours % 24 + " h";
    }
}
