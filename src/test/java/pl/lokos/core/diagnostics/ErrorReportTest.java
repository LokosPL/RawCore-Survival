package pl.lokos.core.diagnostics;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class ErrorReportTest {
    @AfterEach void stop(){ErrorReport.shutdown();}

    @Test void groupsRepeatsPostsSevereAtOnceWarningOnSecondAndKeepsSevenDays(@TempDir Path dir)throws Exception{
        LocalDate today=LocalDate.now(ErrorReport.ZONE);
        Files.writeString(dir.resolve(ErrorReport.DAY.format(today.minusDays(7))+".log"),"old");
        Files.writeString(dir.resolve(ErrorReport.DAY.format(today.minusDays(6))+".log"),"keep");
        Logger plugin=Logger.getAnonymousLogger();plugin.setUseParentHandlers(false);
        ErrorReport.install(plugin,null,dir);
        List<String> posted=new ArrayList<>();List<LocalDate> pruned=new ArrayList<>();
        ErrorReport.attachDiscord(new ErrorReport.Sink(){
            @Override public void post(LocalDate d,ErrorReport.Incident i,java.util.function.Consumer<String> id){posted.add(i.owner);id.accept("1");}
            @Override public void edit(LocalDate d,ErrorReport.Incident i){}
            @Override public void prune(LocalDate oldest){pruned.add(oldest);}
        });
        RuntimeException failure=new IllegalStateException("gracz 17");
        plugin.log(Level.WARNING,"Problem 1",failure);
        ErrorReport.flushNow();assertTrue(posted.isEmpty(),"A single WARNING stays in the file only");
        plugin.log(Level.WARNING,"Problem 2",failure);
        plugin.info("routine");
        ErrorReport.flushNow();
        assertEquals(1,posted.size(),"a repeated WARNING is posted once");assertEquals(2,ErrorReport.today(5).getFirst().count());
        plugin.log(Level.SEVERE,"Awaria",new IllegalArgumentException("inna"));
        ErrorReport.flushNow();
        assertEquals(2,posted.size(),"a SEVERE error is posted at once");
        assertEquals("diagnostics",ErrorReport.today(5).getFirst().module);
        Thread.sleep(200);
        assertFalse(Files.exists(dir.resolve(ErrorReport.DAY.format(today.minusDays(7))+".log")));
        assertTrue(Files.exists(dir.resolve(ErrorReport.DAY.format(today.minusDays(6))+".log")));
        assertTrue(Files.readString(dir.resolve(ErrorReport.DAY.format(today)+".log")).contains("IllegalStateException"));
    }
    @Test void helpersNameModuleAndIgnoreNumbers(){
        assertEquals("border",ErrorReport.module("pl.lokos.core.border.NpcMapBoard"));
        assertEquals("inne",ErrorReport.module("org.bukkit.Server"));
        assertEquals(ErrorReport.normalize("gracz 12 x=-40"),ErrorReport.normalize("gracz 99 x=-7"));
        assertEquals("10.1.x.x",ErrorReport.mask("10.1.2.3"));
        assertFalse(ErrorReport.ownFrame("pl.lokos.core.libs.packetevents.api.PacketEvents"));
        RuntimeException foreign=new RuntimeException();
        foreign.setStackTrace(new StackTraceElement[]{new StackTraceElement("org.x.Y","m","Y.java",1)});
        assertFalse(ErrorReport.ours(foreign),"Other plugins' errors are not reported");
    }
}
