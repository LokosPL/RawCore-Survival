package pl.lokos.core.diagnostics;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.basic.CorePlugin;
import pl.lokos.core.helpers.Messages;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * /core test: one pass over the systems that have been hardest to check from outside — SQL and migrations, the
 * atlas, the Cartographer board, the Abyss pregeneration, the resource pack, Discord and the error report — plus a
 * 10-second test point on the caller's locator bar. Read-only: nothing is changed, nothing is reset. The result is
 * shown in chat and saved to plugins/Core/autotest.txt. SQL runs off the main thread with a timeout.
 */
public final class SelfTest {
    public enum State { OK, UWAGA, BLAD }
    public record Check(State state,String name,String detail){}
    private SelfTest(){}

    public static void run(CorePlugin core,CommandSender sender){
        List<Check> checks=new ArrayList<>();
        Messages.info(sender,"Autotest Core: sprawdzam systemy (tylko odczyt)…");
        checks.add(new Check(State.OK,"Build",ErrorReport.build()));
        double tps=Bukkit.getTPS()[0];double mspt=Bukkit.getAverageTickTime();
        checks.add(new Check(tps>=19.5&&mspt<45?State.OK:tps>=17?State.UWAGA:State.BLAD,"Wydajność",
                String.format(java.util.Locale.ROOT,"TPS %.1f • MSPT %.1f ms",Math.min(20,tps),mspt)));
        Runtime rt=Runtime.getRuntime();long used=(rt.totalMemory()-rt.freeMemory())>>20,max=rt.maxMemory()>>20;
        checks.add(new Check(used*100<max*85?State.OK:State.UWAGA,"Pamięć",used+" / "+max+" MB"));
        var atlas=core.worldAtlas();
        checks.add(atlas==null?new Check(State.BLAD,"Atlas","moduł nieuruchomiony")
                :atlas.world()==null||atlas.projection()==null?new Check(State.UWAGA,"Atlas","świat Survival lub granica jeszcze się wczytuje")
                :new Check(State.OK,"Atlas","świat "+atlas.world().getName()));
        var npcs=core.npcService();
        if(npcs==null)checks.add(new Check(State.BLAD,"NPC","moduł nieuruchomiony"));
        else{
            long maps=npcs.list().stream().filter(n->n.kind()==pl.lokos.core.npc.NpcKind.MAPA||n.kind()==pl.lokos.core.npc.NpcKind.KARTOGRAF).count();
            checks.add(new Check(maps>0?State.OK:State.UWAGA,"Tablica Kartografa",maps>0?maps+" NPC z mapą":"brak NPC Mapa/Kartograf"));
        }
        var abyss=core.abyssManager();
        if(abyss!=null){
            String pregen=abyss.preparationStatus();
            var failures=java.util.regex.Pattern.compile("błędy: (\\d+)").matcher(pregen);
            boolean failed=failures.find()&&!failures.group(1).equals("0");
            checks.add(new Check(failed?State.BLAD:pregen.startsWith("Gotowe")?State.OK:State.UWAGA,"Pregeneracja Otchłani",pregen));
        }
        checks.add(ErrorReport.discordReady()?new Check(State.OK,"Raport błędów","Discord aktywny • dziś "+ErrorReport.todayTotal()+" zgłoszeń")
                :new Check(State.UWAGA,"Raport błędów","tylko pliki (Discord niepodłączony) • dziś "+ErrorReport.todayTotal()+" zgłoszeń"));
        if(sender instanceof Player player){
            var pack=core.eventResourcePack();
            if(pack!=null)checks.add(new Check(pack.modelsReady(player)?State.OK:State.UWAGA,"Pakiet zasobów (Ty)",pack.modelsReady(player)?"wczytany":"niewczytany lub odrzucony"));
            boolean sent=pl.lokos.core.border.MapLocatorWaypoint.testPoint(player,core);
            checks.add(new Check(sent?State.OK:State.UWAGA,"Pasek lokalizatora (Ty)",sent
                    ?"wysłano testowy punkt 100 bloków na północ na 10 s — sprawdź, czy widzisz złotą kropkę"
                    :"klient starszy niż 1.21.6 albo PacketEvents niedostępne"));
        }
        var database=core.database();
        CompletableFuture<Check> sql=database==null?CompletableFuture.completedFuture(new Check(State.BLAD,"SQL","pula niedostępna")):
                database.query("selftest",c->{
                    long start=System.nanoTime();
                    String version="?";
                    try(var q=c.prepareStatement("SELECT version FROM core_schema_history WHERE success=1 AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1")){
                        q.setQueryTimeout(3);
                        try(var r=q.executeQuery()){if(r.next())version="migracja V"+r.getString(1);}
                    }catch(java.sql.SQLException unknownLayout){version="historia migracji nieczytelna";}
                    for(String table:List.of("core_exploration_progress","core_exploration_milestones","core_discovered_sectors"))
                        try(var q=c.prepareStatement("SELECT COUNT(*) FROM "+table)){q.setQueryTimeout(3);q.executeQuery().close();}
                    long ms=(System.nanoTime()-start)/1_000_000;
                    return new Check(ms<200?State.OK:State.UWAGA,"SQL",ms+" ms • "+version+" • tabele V159–V161 obecne");
                });
        sql.orTimeout(6,TimeUnit.SECONDS).exceptionally(error->new Check(State.BLAD,"SQL",String.valueOf(error.getCause()==null?error:error.getCause())))
                .thenAccept(result->Bukkit.getScheduler().runTask(core,()->{checks.add(result);report(core,sender,checks);}));
    }
    private static void report(CorePlugin core,CommandSender sender,List<Check> checks){
        int bad=0,warn=0;StringBuilder file=new StringBuilder("Autotest Core "+LocalDateTime.now(ErrorReport.ZONE).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"))+"\n\n");
        for(Check c:checks){
            String color=c.state()==State.OK?"&#89E5B0":c.state()==State.UWAGA?"&#FFE47A":"&#FF727F";
            Messages.info(sender,color+c.state()+" &#687A8C• &#FAFAF7"+c.name()+" &#687A8C• &#BBC8D7"+c.detail());
            file.append(c.state()).append(" | ").append(c.name()).append(" | ").append(c.detail()).append('\n');
            if(c.state()==State.BLAD)bad++;else if(c.state()==State.UWAGA)warn++;
        }
        String summary="Wynik: "+(checks.size()-bad-warn)+" OK, "+warn+" uwag, "+bad+" błędów. Zapis: plugins/Core/autotest.txt";
        if(bad>0)Messages.error(sender,summary);else Messages.success(sender,summary);
        String text=file.append('\n').append(summary).append('\n').toString();
        Bukkit.getScheduler().runTaskAsynchronously(core,()->{
            try{Files.writeString(core.getDataFolder().toPath().resolve("autotest.txt"),text,StandardCharsets.UTF_8);}
            catch(java.io.IOException|RuntimeException failure){ErrorReport.report(SelfTest.class,"zapis autotest.txt",failure);}
        });
    }
}
