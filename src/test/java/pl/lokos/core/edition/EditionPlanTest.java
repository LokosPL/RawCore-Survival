package pl.lokos.core.edition;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class EditionPlanTest {
    @TempDir Path folder;
    @Test void plannedLaunchIsDueWarnsAndSurvivesARestartUntilApplied()throws Exception{
        Path file=folder.resolve("edition-plan.json");
        var plan=new EditionPlan(file);
        assertNull(plan.state());assertFalse(plan.due(System.currentTimeMillis()));
        long at=System.currentTimeMillis()+10*60_000L;
        plan.plan(at,"LokosPL");
        assertEquals(10,plan.minutesLeft(at-10*60_000L));assertEquals(1,plan.minutesLeft(at-30_000L));
        assertFalse(plan.due(at-1));assertTrue(plan.due(at));
        plan.afterRestart(EditionService.Phase.LIVE,4);
        var reloaded=new EditionPlan(file);
        assertEquals(EditionPlan.Stage.AFTER_RESTART,reloaded.state().stage());
        assertFalse(reloaded.due(at+1),"Never runs the reset twice");
        assertFalse(reloaded.applied(4),"Reset not applied yet: same edition");
        assertTrue(reloaded.applied(5));assertEquals(EditionService.Phase.LIVE,reloaded.pendingPhase());
        reloaded.clear();assertFalse(Files.exists(file));
    }
    @Test void failureIsRecordedOnlyForAPlannedLaunchAndStopsIt()throws Exception{
        var plan=new EditionPlan(folder.resolve("p.json"));
        plan.failed("x");assertNull(plan.state(),"A manual reset leaves no plan behind");
        long at=System.currentTimeMillis()+120_000L;plan.plan(at,"a");plan.failed("kopia");
        var reloaded=new EditionPlan(folder.resolve("p.json"));
        assertEquals(EditionPlan.Stage.FAILED,reloaded.state().stage());assertFalse(reloaded.due(at+1));
        assertEquals("kopia",reloaded.state().reason());
    }
    @Test void sqlRestartRestoresThePreviousPhaseAndBuildNeedsNoSwitch()throws Exception{
        var plan=new EditionPlan(folder.resolve("q.json"));
        plan.afterRestart(EditionService.Phase.BETA,2);assertEquals(EditionService.Phase.BETA,plan.pendingPhase());
        plan.afterRestart(null,2);assertNull(plan.state());
    }
    @Test void polishAndIsoDatesAreAcceptedInTheFuture(){
        var next=java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw")).plusDays(3);
        long a=EditionScheduleService.parseFlexible(next.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")),"17:00");
        long b=EditionScheduleService.parseFlexible(next.toString(),"17:00");
        assertEquals(a,b);
        assertEquals(a,EditionScheduleService.parseFlexible(next.format(java.time.format.DateTimeFormatter.ofPattern("d.M.uuuu")),"17:00"));
        assertThrows(IllegalArgumentException.class,()->EditionScheduleService.parseFlexible("01.01.2020","17:00"));
        assertThrows(IllegalArgumentException.class,()->EditionScheduleService.parseFlexible("jutro","17:00"));
        assertTrue(EditionScheduleService.isDate("01.12.2026"));assertFalse(EditionScheduleService.isDate("17:00"));
    }
    @Test void maintenanceEndsByItselfAndAcceptsATimeOfDay()throws Exception{
        var window=new MaintenanceWindow(folder.resolve("m.json"));
        assertFalse(window.active(System.currentTimeMillis()));
        long until=MaintenanceWindow.today("23:59");
        assertTrue(until>System.currentTimeMillis());
        window.set(until,"LokosPL");
        assertTrue(new MaintenanceWindow(folder.resolve("m.json")).active(System.currentTimeMillis()));
        assertFalse(window.active(until));
        assertTrue(window.refusalText().contains("23:59"));
        window.clear();assertFalse(new MaintenanceWindow(folder.resolve("m.json")).active(0));
        assertThrows(java.io.IOException.class,()->window.set(1000,"x"));
    }
}
