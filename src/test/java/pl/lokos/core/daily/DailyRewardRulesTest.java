package pl.lokos.core.daily;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DailyRewardRulesTest {
    private static final long FIRST = 1_800_000_000_000L;
    @Test void firstRewardOpensImmediatelyAndHasAnExact24HourWindow() {
        assertEquals(DailyRewardRules.Status.LOCKED, DailyRewardRules.status(FIRST, 0, 1, 0, FIRST - 1));
        assertEquals(DailyRewardRules.Status.AVAILABLE, DailyRewardRules.status(FIRST, 0, 1, 0, FIRST));
        assertEquals(DailyRewardRules.Status.AVAILABLE, DailyRewardRules.status(FIRST, 0, 1, 0, FIRST + DailyRewardRules.DAY - 1));
        assertEquals(DailyRewardRules.Status.MISSED, DailyRewardRules.status(FIRST, 0, 1, 0, FIRST + DailyRewardRules.DAY));
        assertEquals(DailyRewardRules.Status.AVAILABLE, DailyRewardRules.status(FIRST, 0, 2, 0, FIRST + DailyRewardRules.DAY));
    }
    @Test void everyInstantHasAtMostOneAvailableRewardAndMissingDaysDoesNotResetTheClock() {
        for (int hour = 0; hour < 24 * 96; hour++) {
            long now = FIRST + hour * 3_600_000L, cycle = DailyRewardRules.cycle(FIRST, now);
            int count = 0;
            for (int day = 1; day <= 31; day++) if (DailyRewardRules.status(FIRST, cycle, day, 0, now) == DailyRewardRules.Status.AVAILABLE) count++;
            assertEquals(1, count);
        }
        long now = FIRST + 20 * DailyRewardRules.DAY;
        assertEquals(DailyRewardRules.Status.MISSED, DailyRewardRules.status(FIRST, 0, 2, 0, now));
        assertEquals(DailyRewardRules.Status.AVAILABLE, DailyRewardRules.status(FIRST, 0, 21, 0, now));
    }
    @Test void day31AndNextCycleDoNotOverlapOrShareClaims() {
        long now = FIRST + 30 * DailyRewardRules.DAY;
        assertEquals(0, DailyRewardRules.cycle(FIRST, now));
        assertEquals(DailyRewardRules.Status.AVAILABLE, DailyRewardRules.status(FIRST, 0, 31, 0, now));
        assertEquals(1, DailyRewardRules.cycle(FIRST, now + DailyRewardRules.DAY));
        assertEquals(now + DailyRewardRules.DAY, DailyRewardRules.opens(FIRST, 1, 1));
        assertNotEquals(DailyRewardRepository.receipt(new UUID(1, 2), 0, 1), DailyRewardRepository.receipt(new UUID(1, 2), 1, 1));
    }
    @Test void claimedRewardRemainsClaimedAfterItsWindow() {
        assertEquals(DailyRewardRules.Status.CLAIMED, DailyRewardRules.status(FIRST, 0, 1, 1, FIRST + 8 * DailyRewardRules.DAY));
    }
    @Test void polishDaylightSavingChangesDoNotShortenOrLengthenThe24HourWindow() {
        for (LocalDate date : List.of(LocalDate.of(2026, 3, 28), LocalDate.of(2026, 10, 24))) {
            long first = date.atTime(12, 0).atZone(ZoneId.of("Europe/Warsaw")).toInstant().toEpochMilli();
            assertEquals(0, DailyRewardRules.opens(first, 0, 1) - first);
            assertEquals(86_400_000L, DailyRewardRules.opens(first, 0, 2) - DailyRewardRules.opens(first, 0, 1));
        }
    }
    @Test void catalogueIsBoundedAndAll31SlotsAreUnique() {
        int keys = 0; long money = 0, wallet = 0; Set<Integer> slots = new HashSet<>();
        for (int day = 1; day <= 31; day++) {
            var bundle = DailyRewardCatalog.get(day);
            assertFalse(bundle.rewards().isEmpty());
            for (var reward : bundle.rewards()) {
            assertTrue(reward.amount() > 0 && reward.amount() <= 16);
            assertTrue(reward.cents() >= 0 && reward.cents() <= DailyRewardCatalog.MAX_DAY_MONEY_CENTS);
            if (reward.kind() == DailyRewardCatalog.Kind.KEY) keys += reward.amount();
            if (reward.kind() == DailyRewardCatalog.Kind.MONEY) money += reward.cents();
            if (reward.kind() == DailyRewardCatalog.Kind.WALLET) { wallet += reward.cents(); assertEquals(25, day); }
            }
            int slot = DailyRewardService.slot(day);
            assertTrue(slot >= 9 && slot < 45); assertTrue(slots.add(slot));
        }
        assertEquals(3, keys); assertEquals(100_000, money); assertEquals(500, wallet); assertEquals(31, slots.size());
        assertEquals(5000, DailyRewardCatalog.get(8).moneyCents());
        assertTrue(DailyRewardCatalog.get(8).rewards().stream().anyMatch(r -> r.kind() == DailyRewardCatalog.Kind.KEY && r.key().equals("zwykla")));
        assertThrows(IllegalArgumentException.class, () -> DailyRewardCatalog.get(0));
        assertThrows(IllegalArgumentException.class, () -> DailyRewardRules.opens(FIRST, 0, 32));
    }
    @Test void returningAfterAWeekExposesOnlyDayEight() {
        long now = FIRST + 7 * DailyRewardRules.DAY;
        for (int day = 1; day <= 7; day++) assertEquals(DailyRewardRules.Status.MISSED, DailyRewardRules.status(FIRST, 0, day, 0, now));
        assertEquals(DailyRewardRules.Status.AVAILABLE, DailyRewardRules.status(FIRST, 0, 8, 0, now));
        assertEquals(DailyRewardRules.Status.LOCKED, DailyRewardRules.status(FIRST, 0, 9, 0, now));
    }
}
