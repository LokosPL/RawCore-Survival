package pl.lokos.core.performance;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.diagnostics.ConsoleLogControl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.FileStore;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/**
 * Console-only, timed diagnostic of virtual governor decisions.
 * Real metrics are read, not manipulated. No artificial CPU or TPS lag.
 */
public final class PerformanceDiagnosticSimulation {
    private final JavaPlugin plugin;
    private final RuntimeGovernor governor;
    private final ConsoleLogControl consoleLog;
    private BukkitTask task;
    private GovernorSimulationScenario scenario;
    private int sample;
    private long startedAt;
    private double highestMspt;
    private double lowestRealTps;
    private long peakHeapMiB;
    private String lastReport="Jeszcze nie wykonano pomiaru.";

    public PerformanceDiagnosticSimulation(JavaPlugin plugin, RuntimeGovernor governor, ConsoleLogControl consoleLog) {
        this.plugin = Objects.requireNonNull(plugin);
        this.governor = Objects.requireNonNull(governor);
        this.consoleLog = Objects.requireNonNull(consoleLog);
    }

    public boolean running() { return task != null; }

    public void start(CommandSender sender) {
        if (running()) {
            sender.sendMessage(""+pl.lokos.core.config.GeneralConfig.active().serverName()+": symulacja już trwa. Postęp: " + sample + "/12 pomiarów.");
            return;
        }
        scenario = new GovernorSimulationScenario();
        sample = 0;
        startedAt = System.currentTimeMillis();
        highestMspt = 0.0;
        lowestRealTps = 20.0;
        peakHeapMiB = 0L;
        sender.sendMessage("["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Symulacja WIRTUALNA na 120 sekund uruchomiona.");
        sender.sendMessage("["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Nie generuje prawdziwych lagów, nie zmienia slotów, dystansów ani bazy.");
        sender.sendMessage("["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Testuje decyzje ochrony, a osobno zapisuje prawdziwe TPS/MSPT/RAM.");
        consoleLog.info(ConsoleLogControl.Kind.METRIC,
                "DIAGNOSTYKA: START symulacji 120 s; próbkowanie co 10 s.");
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 200L);
    }

    private void tick() {
        if (sample >= GovernorSimulationScenario.SAMPLE_COUNT) {
            finish(false);
            return;
        }
        RuntimeGovernor.Snapshot actual = governor.snapshot();
        double mspt = Bukkit.getAverageTickTime();
        if (Double.isFinite(mspt) && mspt >= 0) highestMspt = Math.max(highestMspt, mspt);
        lowestRealTps = Math.min(lowestRealTps, actual.tps());
        Runtime jvm = Runtime.getRuntime();
        long used = (jvm.totalMemory() - jvm.freeMemory()) / 1_048_576L;
        peakHeapMiB = Math.max(peakHeapMiB, used);
        GovernorSimulationScenario.Step virtual = scenario.step(sample,
                actual.regularLimit(), actual.realOnline());
        ++sample;

        if (sample == 1 || sample % 3 == 0 || sample == GovernorSimulationScenario.SAMPLE_COUNT) {
            consoleLog.info(ConsoleLogControl.Kind.METRIC,String.format(Locale.ROOT,
                    "DIAGNOSTYKA TEST %d/12 | wirtualne TPS %.1f, profil %d, limit nowych wejść %d "
                            + "| RZECZYWISTE TPS %.2f, MSPT %.1f ms, heap %d MiB",
                    sample,virtual.simulatedTps(),virtual.simulatedTier(),
                    virtual.simulatedAdmissionLimit(),actual.tps(),mspt,used));
        }
    }

    public void stop(CommandSender sender) {
        if (!running()) {
            sender.sendMessage(""+pl.lokos.core.config.GeneralConfig.active().serverName()+": nie ma aktywnej symulacji.");
            return;
        }
        sender.sendMessage(""+pl.lokos.core.config.GeneralConfig.active().serverName()+": kończę symulację na żądanie administratora.");
        finish(true);
    }

    private void finish(boolean cancelled) {
        if (task == null) return;
        task.cancel();
        task = null;
        RuntimeGovernor.Snapshot actual = governor.snapshot();
        long maxHeapMiB = Runtime.getRuntime().maxMemory() / 1_048_576L;
        long elapsedSeconds = (System.currentTimeMillis() - startedAt) / 1000L;
        plugin.getLogger().info("=========== "+pl.lokos.core.config.GeneralConfig.active().serverName()+" | WYNIK SYMULACJI ===========");
        plugin.getLogger().info("Status: " + (cancelled ? "PRZERWANA" : "ZAKOŃCZONA")
                + "; pomiary " + sample + "/12; czas " + elapsedSeconds + " s.");
        plugin.getLogger().info(String.format(Locale.ROOT,
                "RZECZYWISTE: TPS min %.2f, najwyższy uśredniony MSPT %.2f ms, "
                        + "szczyt zajętego heap %d MiB, Xmx %d MiB.",
                lowestRealTps,highestMspt,peakHeapMiB,maxHeapMiB));
        lastReport = String.format(Locale.ROOT,
                "Czas %ds, próbek %d/12, real TPS min %.2f, real MSPT max %.2f ms, "
                        + "heap max %d MiB / Xmx %d MiB, JVM CPU logiczne: %d. "
                        + "Bez rzeczywistego obciążenia nie da się wyliczyć docelowego sprzętu.",
                elapsedSeconds,sample,lowestRealTps,highestMspt,peakHeapMiB,maxHeapMiB,
                Runtime.getRuntime().availableProcessors());
        plugin.getLogger().info("CPU: JVM widzi " + Runtime.getRuntime().availableProcessors()
                + " procesorów logicznych (nie jest to benchmark wydajności rdzenia).");
        try {
            Path data = plugin.getDataFolder().toPath();
            Path existing = Files.exists(data) ? data : data.toAbsolutePath().getParent();
            if (existing != null) {
                FileStore store = Files.getFileStore(existing);
                plugin.getLogger().info("Dysk: wolne " + store.getUsableSpace()/1_073_741_824L
                        + " GiB / " + store.getTotalSpace()/1_073_741_824L
                        + " GiB całej przestrzeni (to NIE jest prognoza rozrostu świata).");
            }
        } catch (IOException | SecurityException error) {
            plugin.getLogger().warning("Nie odczytano informacji o dysku: "
                    + error.getClass().getSimpleName());
        }
        plugin.getLogger().info("Wirtualne TPS i wirtualne limity NIE opisują realnej wydajności.");
        plugin.getLogger().info("Nie da się wiarygodnie wyznaczyć RAM/CPU/dysku dla 30-100 osób "
                + "z testu symulowanych TPS. Wykonaj test z realnymi graczami oraz spark profiler.");
        plugin.getLogger().info("Zalecenie: /spark profiler start --timeout 120 "
                + "(na testowym serwerze podczas rzeczywistej aktywności).");
        plugin.getLogger().info("=================================================");
    }

    public String lastReport() { return lastReport; }

    public String progress() {
        if (!running()) return "Nieaktywna";
        return "Aktywna, krok " + sample + "/" + GovernorSimulationScenario.SAMPLE_COUNT
                + ", od " + Math.max(0,(System.currentTimeMillis()-startedAt)/1000L) + " s";
    }

    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }
}
