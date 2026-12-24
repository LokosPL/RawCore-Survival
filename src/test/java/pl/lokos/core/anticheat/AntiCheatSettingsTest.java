package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Pure settings checks; never starts Bukkit or accesses production SQL. */
class AntiCheatSettingsTest {
    @Test void newInstallsObserveWithoutAutomaticBansButRetainStatistics(){
        var defaults=new AntiCheatManager.Settings();
        assertFalse(defaults.automaticBansEnabled());
        assertTrue(defaults.statisticsBroadcastEnabled());
        assertEquals(60,defaults.statisticsBroadcastIntervalMinutes());
    }
    @Test void announcementsCannotBeDisabledEvenWhenOldSqlStoresFalse(){
        var defaults=new AntiCheatManager.Settings();
        assertTrue(defaults.withStatisticsBroadcast(false,60,"{players}").statisticsBroadcastEnabled());
        assertEquals(20_160,defaults.automaticBanDurationMinutes());
        assertThrows(IllegalArgumentException.class,()->defaults.withBanPolicy(80,1));
    }
    @Test void announcementsUseAnIndependentPersistableSettingsCopy(){
        var original=new AntiCheatManager.Settings();
        var modified=original.withStatisticsBroadcast(true,45,
                "&#FFBE70[AC] {players} {ac_bans} {admin_bans} {violations}");
        assertTrue(modified.statisticsBroadcastEnabled());
        assertEquals(45,modified.statisticsBroadcastIntervalMinutes());
        assertTrue(modified.statisticsBroadcastText().contains("{players}"));
        assertFalse(modified.automaticBansEnabled());
        assertTrue(original.statisticsBroadcastEnabled());
        assertEquals(60,original.statisticsBroadcastIntervalMinutes());
    }
    @Test void enablingAutomaticBansDoesNotChangeAlertSettings(){
        var original=new AntiCheatManager.Settings();
        var modified=original.withAutomaticBans(false);
        assertFalse(modified.automaticBansEnabled());
        assertFalse(original.automaticBansEnabled());
        assertTrue(modified.statisticsBroadcastEnabled());
        assertTrue(original.withAutomaticBans(true).automaticBansEnabled());
    }
    @Test void advancedDetectionsCanBeToggledIndependently(){
        var defaults=new AntiCheatManager.Settings();
        assertTrue(defaults.advancedMovementCheck());
        assertTrue(defaults.advancedCombatCheck());
        assertTrue(defaults.advancedWorldCheck());
        var movementOnly=defaults.withAdvancedCheck("ruch",false);
        assertFalse(movementOnly.advancedMovementCheck());
        assertTrue(movementOnly.advancedCombatCheck());
        assertTrue(movementOnly.advancedWorldCheck());
        var worldOff=movementOnly.withAdvancedCheck("swiat",false);
        assertFalse(worldOff.advancedWorldCheck());
        assertThrows(IllegalArgumentException.class,()->defaults.withAdvancedCheck("unknown",false));
    }
    @Test void alertCooldownConfigurationRemainsPersistentAndIndependent(){
        var original=new AntiCheatManager.Settings();
        assertEquals(8,original.alertCooldownSeconds());
        var changed=original.withAlertCooldown(3);
        assertEquals(3,changed.alertCooldownSeconds());
        assertEquals(8,original.alertCooldownSeconds());
        assertThrows(IllegalArgumentException.class,()->original.withAlertCooldown(0));
        assertThrows(IllegalArgumentException.class,()->original.withAlertCooldown(301));
    }
    @Test void thresholdsRemainConfigurableForTesters(){
        var defaults=new AntiCheatManager.Settings();
        var changes=defaults.withBanPolicy(80,20_160);
        assertEquals(80,changes.automaticBanMinVl());
        assertEquals(20_160,changes.automaticBanDurationMinutes());
        assertEquals(40,defaults.automaticBanMinVl());
        assertFalse(changes.automaticBansEnabled());
        assertThrows(IllegalArgumentException.class,()->defaults.withBanPolicy(1,20_160));
        assertThrows(IllegalArgumentException.class,()->defaults.withBanPolicy(80,20_159));
    }
    @Test void announcementUsesSqlStatisticsForEveryPlaceholder(){
        var stats=new AntiCheatHistory.Statistics(4,5,3,27);
        assertEquals("14d: 4 graczy, AC 5, ADMIN 3, VL 27",
                AntiCheatManager.statisticsText(stats,
                        "{days}d: {players} graczy, AC {ac_bans}, ADMIN {admin_bans}, VL {violations}"));
    }
    @Test void announcementHasOneHeadingAndOneFactInALine(){
        var stats=new AntiCheatHistory.Statistics(5,0,8,28663);
        var lines=AntiCheatManager.statisticsLines(AntiCheatManager.statisticsText(stats,new AntiCheatManager.Settings().statisticsBroadcastText()));
        assertEquals(java.util.List.of("Wykryte sygnały: &#FFE47A28663","Zbanowani gracze: &#FFE47A5","Bany automatyczne: &#FFE47A0","Bany od ekipy: &#FFE47A8"),lines);
        // A text saved earlier in the old card look loses its own heading and bars.
        assertEquals(java.util.List.of("&#E8EEF6Bany: 3"),AntiCheatManager.statisticsLines("&#70D6E8&lANTICHEAT &#687A8C• 14 DNI&r\n&#42586C│ &#E8EEF6Bany: 3\n&#42586C│ "));
        assertEquals(java.util.List.of("Bany: 3"),AntiCheatManager.statisticsLines("&#61C7DD[Anticheat] &fBany: 3"));
    }
    @Test void rejectsUnsafeAnnouncementSettings(){
        var original=new AntiCheatManager.Settings();
        assertThrows(IllegalArgumentException.class,
                ()->original.withStatisticsBroadcast(true,5,"Message"));
        assertThrows(IllegalArgumentException.class,
                ()->original.withStatisticsBroadcast(true,90,"x".repeat(1001)));
    }
}
