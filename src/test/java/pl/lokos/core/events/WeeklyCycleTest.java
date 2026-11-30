package pl.lokos.core.events;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class WeeklyCycleTest {
    private static long at(int year, int month, int day, int hour, int minute) {
        return LocalDateTime.of(year, month, day, hour, minute).atZone(WeeklyCycle.ZONE).toInstant().toEpochMilli();
    }

    @Test
    void fridayEveningDoublesZonePoints() {
        // 2026-11-20 is a Friday.
        assertEquals(1, WeeklyCycle.zoneMultiplier(at(2026, 11, 20, 17, 59)));
        assertEquals(2, WeeklyCycle.zoneMultiplier(at(2026, 11, 20, 18, 0)));
        assertEquals(2, WeeklyCycle.zoneMultiplier(at(2026, 11, 20, 22, 59)));
        assertEquals(1, WeeklyCycle.zoneMultiplier(at(2026, 11, 20, 23, 0)));
        assertEquals(1, WeeklyCycle.zoneMultiplier(at(2026, 11, 19, 20, 0)));
    }

    @Test
    void beatsFireOnTheirDayAndNotWhenFarTooLate() {
        long monday = at(2026, 11, 16, 0, 10);
        assertFalse(WeeklyCycle.due(monday).contains(WeeklyCycle.Beat.ORDERS));
        assertFalse(WeeklyCycle.due(at(2026, 11, 16, 12, 0)).contains(WeeklyCycle.Beat.ORDERS));
        assertTrue(WeeklyCycle.due(at(2026, 11, 22, 20, 1)).contains(WeeklyCycle.Beat.SUMMARY));
        assertEquals("2026-W47:ORDERS", WeeklyCycle.Beat.ORDERS.key(monday));
        // Sunday night: next beat is next Monday's orders
        assertEquals(WeeklyCycle.Beat.WAR, WeeklyCycle.next(at(2026, 11, 22, 21, 0)));
        assertNull(WeeklyCycle.of(java.time.DayOfWeek.WEDNESDAY));
        assertNull(WeeklyCycle.of(java.time.DayOfWeek.MONDAY));
        assertEquals(WeeklyCycle.Beat.WAR, WeeklyCycle.next(at(2026, 11, 19, 12, 0)));
    }
}
