package pl.lokos.core.commands.admin;

import pl.lokos.core.helpers.Messages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.PlayerRepository;
import pl.lokos.core.helpers.PlayerDataHelper;
import pl.lokos.core.manager.PlayerDataManager;
import pl.lokos.core.diagnostics.MonitoringService;
import pl.lokos.core.versions.VersionManager;
import pl.lokos.core.diagnostics.ConsoleLogControl;
import pl.lokos.core.performance.RuntimeGovernor;
import pl.lokos.core.performance.PerformanceDiagnosticSimulation;
import pl.lokos.core.config.HotReloadService;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import pl.lokos.core.helpers.CommandTexts;
import java.util.concurrent.CompletionException;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

public final class CoreCommand implements BasicCommand {
    private static void raw(CommandSender sender,String text){
        pl.lokos.core.helpers.Messages.info(sender,text);
    }
    private final JavaPlugin plugin;
    private pl.lokos.core.persistence.PersistenceCoordinator.ResetRequest resetRequest;
    private boolean resetPreparing;
    private final pl.lokos.core.edition.EditionService editions;
    private final pl.lokos.core.edition.EditionMenu editionMenu;
    private final pl.lokos.core.edition.BetaProgramRepository betaProgram;
    private final pl.lokos.core.edition.EditionScheduleService editionSchedule;
    private final DatabaseManager database;
    private final PlayerRepository repository;
    private final pl.lokos.core.database.PlayerCareerStats career;
    private final PlayerDataManager playerData;
    private final String permission;
    private final MonitoringService monitoring;
    private final HotReloadService reload;
    private final RankManager ranks;
    private final RuntimeGovernor governor;
    private final PerformanceDiagnosticSimulation simulation;
    private final ConsoleLogControl consoleLog;
    private final VersionManager versionManager;

    public CoreCommand(JavaPlugin plugin, DatabaseManager database, PlayerRepository repository,
                        PlayerDataManager playerData, String permission,
                        MonitoringService monitoring, HotReloadService reload, RankManager ranks,
                        RuntimeGovernor governor, PerformanceDiagnosticSimulation simulation,
                        ConsoleLogControl consoleLog,VersionManager versionManager,
                       pl.lokos.core.edition.EditionService editions,
                       pl.lokos.core.edition.EditionMenu editionMenu,
                       pl.lokos.core.edition.BetaProgramRepository betaProgram,
                       pl.lokos.core.edition.EditionScheduleService editionSchedule,
                       pl.lokos.core.database.PlayerCareerStats career) {
        this.plugin = plugin;
        this.database = database;
        this.repository = repository;
        this.career=career;
        this.playerData = playerData;
        this.permission = permission;
        this.monitoring = monitoring;
        this.reload = reload;
        this.ranks = ranks;
        this.governor=governor;
        this.simulation=simulation;
        this.consoleLog=consoleLog;
        this.versionManager=versionManager;
        this.editions=editions;
        this.editionMenu=editionMenu;
        this.betaProgram=betaProgram;
        this.editionSchedule=editionSchedule;
        if(plugin instanceof pl.lokos.core.basic.CorePlugin core)core.setEditionLauncher(this::automaticNewEdition);
    }

    @Override
    public String permission() {
        return permission;
    }
    /**
     * Paper domyślnie sprawdza sender.hasPermission(permission()), które może
     * zawierać stare false w PermissionAttachment nawet u operatora.
     * Wykonanie, Brigadier i TAB używają jednej polityki CoreAccess.
     */
    @Override public boolean canUse(org.bukkit.command.CommandSender sender) {
        return CoreAccess.admin(sender,ranks,permission) ||
                sender instanceof org.bukkit.entity.Player player
                        &&editions!=null&&editions.owner(player);
    }


    @Override
    public void execute(CommandSourceStack source, String[] args) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CommandSender sender = source.getSender();
        if (!canUse(sender)) {
            Messages.unknown(sender);
            return;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("pomoc") || args[0].equalsIgnoreCase("help")) {
            CommandTexts.help(sender,"core");
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "build" -> Messages.info(sender,pl.lokos.core.diagnostics.BuildIdentity.describe(plugin));
            case "test","autotest" -> {
                if(!CoreAccess.admin(sender,ranks,permission)){Messages.unknown(sender);return;}
                if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core)){Messages.error(sender,"Autotest niedostępny.");return;}
                pl.lokos.core.diagnostics.SelfTest.run(core,sender);
            }
            case "bledy","błędy" -> {
                if(!CoreAccess.admin(sender,ranks,permission)){Messages.unknown(sender);return;}
                var today=pl.lokos.core.diagnostics.ErrorReport.today(10);
                Messages.info(sender,"Błędy Core dziś: "+pl.lokos.core.diagnostics.ErrorReport.todayTotal()+" zgłoszeń, "+today.size()+(today.size()==10?"+":"")
                        +" rodzajów • Discord: "+(pl.lokos.core.diagnostics.ErrorReport.discordReady()?"aktywny (kategoria 92・BŁĘDY)":"niepodłączony")
                        +" • pliki: plugins/Core/bledy");
                if(today.isEmpty()){Messages.success(sender,"Brak błędów od północy.");return;}
                for(var incident:today)Messages.info(sender,"x"+incident.count()+" • "+incident.module+" • "+incident.owner+" • "
                        +(incident.message.length()>90?incident.message.substring(0,90)+"…":incident.message));
            }
            case "lobby" -> {
                if(!CoreAccess.admin(sender,ranks,permission)){Messages.unknown(sender);return;}
                Messages.info(sender,"Przejdź na serwer Lobby komendą /lobby i użyj tam poleceń administracyjnych.");
            }
            case "przenies" -> {
                if(!CoreAccess.admin(sender,ranks,permission)){Messages.unknown(sender);return;}
                if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core)||core.transfers()==null){Messages.error(sender,"Przenoszenie niegotowe.");return;}
                if(args.length==2&&args[1].equalsIgnoreCase("status")){Messages.info(sender,core.transfers().status());return;}
                if(args.length!=2||!List.of("testowy","normalny").contains(args[1].toLowerCase(Locale.ROOT))){Messages.usage(sender,"/core przenies <testowy|normalny|status>");return;}
                if(!(sender instanceof org.bukkit.entity.Player player)){Messages.info(sender,"Ta komenda przenosi tylko wykonującego ją gracza. Status: /core przenies status.");return;}
                core.transfers().request(player,args[1].toLowerCase(Locale.ROOT));
            }
            case "motd" -> {
                if(!CoreAccess.admin(sender,ranks,permission)){Messages.unknown(sender);return;}
                if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core)){Messages.error(sender,"MOTD niegotowe.");return;}
                pl.lokos.core.motd.MotdCommand.run(sender,core.temporaryMotd(),"/core motd",java.util.Arrays.copyOfRange(args,1,args.length));
            }
            case "zlecenia" -> {
                if(plugin instanceof pl.lokos.core.basic.CorePlugin core&&core.quests()!=null)core.quests().admin(sender,java.util.Arrays.copyOfRange(args,1,args.length));
                else Messages.error(sender,"Zlecenia są jeszcze przygotowywane.");
            }
            case "ochrona" -> {
                if(plugin instanceof pl.lokos.core.basic.CorePlugin core&&core.protectionCommand()!=null)core.protectionCommand().execute(source,java.util.Arrays.copyOfRange(args,1,args.length));
                else Messages.error(sender,"Ochrona niegotowa.");
            }
            case "konsola" -> {
                if(!(pl.lokos.core.security.ServerConsole.is(sender))) {
                    Messages.error(sender,"Ta opcja jest dostępna tylko w panelu serwera.");
                    return;
                }
                if(consoleLog==null) {
                    raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Nie zainicjalizowano trybów konsoli.");
                    return;
                }
                String option=args.length<2?"status":args[1].toLowerCase(Locale.ROOT);
                switch(option) {
                    case "status" -> raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Tryb komunikatów informacyjnych: "
                            +consoleLog.mode()+". WARN/SEVERE i logi innych systemów bez zmian.");
                    case "wyczysc" -> {
                        if(ConsoleLogControl.clearInteractiveTerminal()) {
                            raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Wyczyszczono obraz terminala, "
                                    +"bez kasowania pliku logów.");
                        } else {
                            raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Panel hostingu nie udostępnia funkcji "
                                    +"czyszczenia ekranu przez API. Użyj przycisku Clear w panelu. "
                                    +"Historia logów pozostaje zachowana.");
                        }
                    }
                    case "tryb" -> {
                        if(args.length<3) {
                            raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Użycie: /core konsola tryb normalny|statystyki|cichy");
                            return;
                        }
                        try {
                            ConsoleLogControl.Mode next=ConsoleLogControl.Mode
                                    .valueOf(args[2].toUpperCase(Locale.ROOT));
                            consoleLog.setMode(next);
                            raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Tryb ustawiony: "+next
                                    +". Ważne błędy, ostrzeżenia i zdarzenia bezpieczeństwa pozostają.");
                        } catch (IllegalArgumentException error) {
                            raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Nieznany tryb. Wybierz normalny, statystyki lub cichy.");
                        }
                    }
                    default -> raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Dostępne: "
                            +"/core konsola status|wyczysc|tryb <normalny|statystyki|cichy>");
                }
            }
            case "pamiec" -> {
                var memory=java.lang.management.ManagementFactory.getMemoryMXBean();
                var heap=memory.getHeapMemoryUsage();var nativeMemory=memory.getNonHeapMemoryUsage();long mb=1024*1024;
                Messages.info(sender,"Pamięć JVM: heap użyty "+heap.getUsed()/mb+" MB, przydzielony "+heap.getCommitted()/mb+" MB, limit "+heap.getMax()/mb+" MB; non-heap "+nativeMemory.getUsed()/mb+" MB.");
                Messages.info(sender,"To pamięć całego serwera Java. RAM procesu w panelu obejmuje także pamięć natywną; nie jest pomiarem samego Core.");
                for(var world:Bukkit.getWorlds())Messages.info(sender,"Świat "+world.getName()+": gracze "+world.getPlayers().size()+", załadowane chunki "+world.getLoadedChunks().length+", tickujące "+world.getSimulationDistance()+", widok "+world.getViewDistance()+".");
                for(var gc:java.lang.management.ManagementFactory.getGarbageCollectorMXBeans())Messages.info(sender,"GC "+gc.getName()+": "+gc.getCollectionCount()+" cykli, "+gc.getCollectionTime()+" ms od startu.");
            }
            case "edycja" -> {
                // Entry, phase, start, breaks and testers are managed only from the Lobby (/lobby survival).
                // The console keeps the technical operations: status, plan, readiness, backup, immediate reset.
                if(!(pl.lokos.core.security.ServerConsole.is(sender))||lobbyManaged(args)){
                    Messages.info(sender,"Wejściem, fazą, startem i przerwami Survivalu zarządzasz w Lobby: /lobby survival");
                    if(pl.lokos.core.security.ServerConsole.is(sender))
                        Messages.info(sender,"W konsoli zostały: /core edycja status | plan | gotowosc | backup | restart | nowa (natychmiastowy reset) | beta podania|akceptuj|odrzuc|bledy");
                    return;
                }
                if(editions==null||!editions.ready()){
                    Messages.error(sender,"Panel edycji przygotowuje się. Spróbuj później.");return;
                }
                if(sender instanceof org.bukkit.entity.Player player
                        &&!player.isOp()&&!editions.owner(player)){
                    Messages.unknown(sender);return;
                }
                if(args.length==1){
                    if(sender instanceof org.bukkit.entity.Player player){
                        if(editionMenu==null)Messages.error(sender,
                                "Panel edycji nie jest teraz dostępny.");
                        else editionMenu.open(player);
                    }else{
                        for(String line:editions.resetPlan())Messages.info(sender,line);
                        Messages.info(sender,"Tryb: "+editions.snapshot().phase().publicLabel()+
                                ", edycja "+editions.snapshot().edition());
                        for(String line:EDITION_HELP)Messages.info(sender,line);
                    }
                    return;
                }
                switch(args[1].toLowerCase(Locale.ROOT)){
                    case "termin" -> {
                        if(editionSchedule==null){Messages.error(sender,"Harmonogram niedostępny.");return;}
                        if(args.length==2){Messages.info(sender,
                                "Premiera: "+editionSchedule.display());return;}
                        if(!(pl.lokos.core.security.ServerConsole.is(sender))){
                            Messages.error(sender,"Datę można zmienić tylko w panelu serwera.");return;
                        }
                        if(args.length==3&&args[2].equalsIgnoreCase("usun")){
                            editionSchedule.set(0,sender.getName()).whenComplete((value,error)->
                                    respond(()->{if(error!=null)Messages.error(sender,
                                            "Nie zapisano terminu.");else Messages.success(sender,
                                            "Termin premiery został wycofany.");}));
                            return;
                        }
                        if(args.length!=4){Messages.usage(sender,
                                "/core edycja termin YYYY-MM-DD HH:mm | usun");return;}
                        try{
                            long when=pl.lokos.core.edition.EditionScheduleService
                                    .parseFlexible(args[2],args[3]);
                            editionSchedule.set(when,sender.getName()).whenComplete((value,error)->
                                    respond(()->{if(error!=null)Messages.error(sender,
                                            "Nie zapisano terminu.");else Messages.success(sender,
                                            "Premiera zaplanowana na "+editionSchedule.display()+
                                                    ". Termin nie uruchamia automatycznie resetu.");}));
                        }catch(RuntimeException wrong){
                            Messages.error(sender,"Nieprawidłowy termin lub zmiana czasu. "+
                                    "Podaj YYYY-MM-DD HH:mm.");
                        }
                    }
                    case "gotowosc" -> {
                        Messages.title(sender,"GOTOWOŚĆ RAWCRAFT");
                        Messages.info(sender,"Zapisywanie postępów: "+(database!=null&&editions.ready()?"działa":"chwilowo niedostępne"));
                        Messages.info(sender,"Rangi: "+(ranks!=null&&ranks.ready()?"gotowe":"niegotowe"));
                        Messages.info(sender,"Tryb: "+editions.snapshot().phase().publicLabel());
                        Messages.info(sender,"Premiera: "+(editionSchedule==null?
                                "nieznana":editionSchedule.display()));
                        Messages.info(sender,"Bezpieczny reset wymaga jeszcze backupu offline "+
                                "i potwierdzenia zachowanych zakupów oraz map.");
                    }
                    case "beta" -> {
                        if(betaProgram==null){Messages.error(sender,"Panel bety niedostępny.");return;}
                        int edition=editions.snapshot().edition();
                        // Short form: /core edycja beta 01.12.2026 17:00 — plans the beta start.
                        if(args.length==4&&pl.lokos.core.edition.EditionScheduleService.isDate(args[2])){
                            long at;
                            try{at=pl.lokos.core.edition.EditionScheduleService.parseFlexible(args[2],args[3]);}
                            catch(RuntimeException wrong){Messages.error(sender,"Podaj przyszły termin: DD.MM.RRRR GG:MM, np. 01.12.2026 17:00.");return;}
                            if(editions.snapshot().phase()!=pl.lokos.core.edition.EditionService.Phase.BUILD){
                                Messages.error(sender,"Start bety można planować w trybie budowy (/core edycja tryb budowa).");return;}
                            betaProgram.plan(edition,at,sender.getName()).whenComplete((ignored,error)->respond(()->{
                                if(error!=null)Messages.error(sender,"Nie udało się zapisać terminu bety.");
                                else Messages.success(sender,"Beta wystartuje "+pl.lokos.core.edition.EditionPlan.format(at)
                                        +": podania zostaną zatwierdzone, a testerzy wpuszczeni. Potem: /core edycja nowa DD.MM.RRRR GG:MM.");
                            }));
                            return;
                        }
                        if(args.length==2||args[2].equalsIgnoreCase("start")){
                            editions.startBeta(betaProgram,sender.getName())
                                    .whenComplete((approved,error)->respond(()->{
                                        if(error!=null){Messages.error(sender,
                                                "Nie udało się uruchomić bety. Sprawdź bazę SQL i tryb edycji.");
                                            return;}
                                        Messages.success(sender,"BETA uruchomiona: zaakceptowano "+
                                                approved.accepted()+" nowych podań; "+
                                                approved.linked()+" powiązanych kont Minecraft ma dostęp.");
                                        Messages.info(sender,"Osoby bez połączonego konta otrzymają dostęp "+
                                                "po połączeniu Minecraft z Discordem.");
                                    }));
                            return;
                        }
                        if(args[2].equalsIgnoreCase("termin")){
                            if(args.length==3){
                                betaProgram.schedule(edition).whenComplete((schedule,error)->
                                        respond(()->{
                                            if(error!=null){Messages.error(sender,"Brak harmonogramu bety.");return;}
                                            Messages.info(sender,schedule.plannedAt()==0?
                                                    "Beta nie ma zaplanowanego startu.":
                                                    "Start beta: "+java.time.Instant.ofEpochMilli(schedule.plannedAt())
                                                    .atZone(java.time.ZoneId.of("Europe/Warsaw"))
                                                    .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm"))+".");
                                        }));
                                return;
                            }
                            long at;
                            if(args.length==4&&args[3].equalsIgnoreCase("usun"))at=0;
                            else if(args.length==5){
                                try{
                                    at=pl.lokos.core.edition.EditionScheduleService.parseFlexible(
                                            args[3],args[4]);
                                }catch(RuntimeException wrong){
                                    Messages.error(sender,"Podaj poprawną przyszłą datę i godzinę.");
                                    return;
                                }
                            }else{
                                Messages.usage(sender,"/core edycja beta termin YYYY-MM-DD HH:mm | usun");
                                return;
                            }
                            if(editions.snapshot().phase()!=
                                    pl.lokos.core.edition.EditionService.Phase.BUILD&&at!=0){
                                Messages.error(sender,"Start beta można planować tylko w trybie budowy.");
                                return;
                            }
                            betaProgram.plan(edition,at,sender.getName())
                                    .whenComplete((ignored,error)->respond(()->{
                                        if(error!=null)Messages.error(sender,
                                                "Nie udało się zapisać terminu bety.");
                                        else Messages.success(sender,at==0?
                                                "Termin startu bety anulowano.":
                                                "Zapisano start bety. W tym terminie podania będą "+
                                                "zatwierdzane, a uprawnieni gracze wpuszczeni.");
                                    }));
                            return;
                        }
                        if(args[2].equalsIgnoreCase("podania")){
                            betaProgram.pending(edition).whenComplete((pending,error)->
                                    respond(()->{
                                        if(error!=null){Messages.error(sender,"Lista zgłoszeń niedostępna.");return;}
                                        Messages.title(sender,"ZGŁOSZENIA BETA • "+pending.size());
                                        if(pending.isEmpty())Messages.info(sender,"Brak oczekujących podań.");
                                        for(var app:pending)Messages.info(sender,
                                                app.discordId()+" • "+
                                                (app.minecraftUuid()==null?"bez konta Minecraft":app.minecraftUuid())+
                                                " • "+app.motivation());
                                    }));
                            return;
                        }
                        String action=args[2].toLowerCase(Locale.ROOT);
                        if(action.equals("bledy")){
                            betaProgram.openBugs(edition).whenComplete((bugs,error)->
                                    respond(()->{
                                        if(error!=null){Messages.error(sender,"Lista błędów niedostępna.");return;}
                                        Messages.title(sender,"ZGŁOSZONE BŁĘDY BETA • "+bugs.size());
                                        for(var bug:bugs)Messages.info(sender,bug.id()+" • "+
                                                bug.status()+" • "+bug.category()+" • "+
                                                bug.description());
                                    }));
                            return;
                        }
                        if((action.equals("akceptuj")||action.equals("odrzuc"))&&args.length==4){
                            String discord=args[3];
                            if(!discord.matches("[0-9]{15,22}")){
                                Messages.error(sender,"Podaj identyfikator konta Discord.");return;
                            }
                            betaProgram.byDiscord(edition,discord).whenComplete((existing,error)->{
                                if(error!=null||existing.isEmpty()){
                                    respond(()->Messages.error(sender,"Nie znaleziono podania."));return;
                                }
                                var app=existing.get();
                                boolean accepted=action.equals("akceptuj");
                                betaProgram.review(edition,discord,accepted,sender.getName())
                                        .whenComplete((ok,fail)->{
                                            if(fail!=null||!Boolean.TRUE.equals(ok)){
                                                respond(()->Messages.error(sender,
                                                        "Podanie już rozpatrzone lub problem bazy."));return;
                                            }
                                            if(!accepted||app.minecraftUuid()==null){
                                                respond(()->Messages.success(sender,accepted?
                                                        "Zatwierdzono Discord. Dostęp do bety pojawi się po "+
                                                        "powiązaniu Minecraft.":"Odrzucono zgłoszenie."));
                                                return;
                                            }
                                            java.util.UUID uuid=java.util.UUID.fromString(app.minecraftUuid());
                                            editions.tester(uuid,true,sender.getName()).whenComplete((granted,problem)->
                                                    respond(()->{
                                                        if(problem!=null)Messages.error(sender,
                                                                "Zgłoszenie zatwierdzone, lecz dostęp beta "+
                                                                "wymaga ponownej synchronizacji.");
                                                        else Messages.success(sender,
                                                                "Tester zatwierdzony i wpuszczony do bety.");
                                                    }));
                                        });
                            });
                            return;
                        }
                        if(action.equals("blad")&&args.length==5){
                            String status=switch(args[4].toLowerCase(Locale.ROOT)){
                                case "potwierdzony" -> "CONFIRMED";
                                case "naprawiony" -> "FIXED";
                                case "zamkniety" -> "CLOSED";
                                default -> null;
                            };
                            if(status==null){Messages.error(sender,"Wybierz status błędu.");return;}
                            try{
                                java.util.UUID report=java.util.UUID.fromString(args[3]);
                                betaProgram.bugStatus(edition,report,status,sender.getName())
                                        .whenComplete((updated,error)->
                                                respond(()->{
                                                    if(error!=null||!Boolean.TRUE.equals(updated))
                                                        Messages.error(sender,"Nie udało się oznaczyć błędu.");
                                                    else Messages.success(sender,"Zapisano nowy status błędu.");
                                                }));
                            }catch(IllegalArgumentException ignored){
                                Messages.error(sender,"Niepoprawny identyfikator błędu.");
                            }
                            return;
                        }
                        Messages.usage(sender,"/core edycja beta [start|termin YYYY-MM-DD HH:mm|"+
                                "termin usun|podania|akceptuj ID|odrzuc ID|bledy|"+
                                "blad UUID potwierdzony|naprawiony|zamkniety]");
                    }
                    case "status" -> Messages.info(sender,"Tryb: "+
                            editions.snapshot().phase().publicLabel()+
                            ", numer edycji: "+editions.snapshot().edition());
                    case "backup" -> {
                        if(!(pl.lokos.core.security.ServerConsole.is(sender))){Messages.error(sender,"Backup edycji uruchom w konsoli.");return;}
                        if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core)||core.persistence()==null){Messages.error(sender,"Kopie niegotowe.");return;}
                        pl.lokos.core.persistence.PersistenceCoordinator.mirror(plugin.getDataFolder().toPath(),database).thenCompose(v->core.persistence().backup()).whenComplete((file,error)->respond(()->{
                            if(error!=null)Messages.error(sender,"Nie potwierdzono kopii poza SQL. Sprawdź log.");else Messages.success(sender,"Zweryfikowana kopia stałych danych: Core/persistent/"+file);
                        }));
                    }
                    case "plan" -> {for(String line:editions.resetPlan())Messages.info(sender,line);}
                    case "nowa" -> {
                        if(resetPreparing){Messages.error(sender,"Przygotowanie resetu i kopii już trwa.");return;}
                        if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core)||core.persistence()==null)return;
                        // Planned launch: "/core edycja nowa 05.12.2026 18:00" (or "anuluj").
                        if(args.length==3&&args[2].equalsIgnoreCase("anuluj")){
                            core.editionPlan().clear();
                            if(editionSchedule!=null)editionSchedule.set(0,sender.getName());
                            Messages.success(sender,"Anulowano zaplanowaną nową edycję.");return;
                        }
                        if(args.length==4&&!args[2].equalsIgnoreCase("potwierdz")){
                            long at;
                            try{at=pl.lokos.core.edition.EditionScheduleService.parseFlexible(args[2],args[3]);}
                            catch(RuntimeException wrong){Messages.error(sender,"Podaj przyszły termin: DD.MM.RRRR GG:MM, np. 05.12.2026 18:00.");return;}
                            try{core.editionPlan().plan(at,sender.getName());}
                            catch(java.io.IOException failure){Messages.error(sender,"Nie zapisano planu: "+failure.getMessage());return;}
                            if(editionSchedule!=null)editionSchedule.set(at,sender.getName());
                            Messages.success(sender,"Nowa edycja zaplanowana na "+pl.lokos.core.edition.EditionPlan.format(at)+".");
                            Messages.info(sender,"O tej godzinie Core sam zrobi kopię, wyczyści postęp (jak /core edycja nowa), Nether i End, uruchomi serwer ponownie i otworzy go dla wszystkich. Ostrzeżenia na czacie: 10, 5 i 1 minuta wcześniej. Anulowanie: /core edycja nowa anuluj");
                            return;
                        }
                        if(!(pl.lokos.core.security.ServerConsole.is(sender))){Messages.error(sender,"Natychmiastowy reset wykonaj w konsoli; z gry zaplanuj go: /core edycja nowa DD.MM.RRRR GG:MM.");return;}
                        if(args.length==2){
                            Messages.info(sender,"Nowa edycja wyczyści postęp, MONEY, ekwipunki, działki, rynek, zadania i nagrody. Portfel, world i spawn zostają.");
                            resetRequest=core.persistence().prepare(editions.snapshot().edition(),editions.snapshot().revision(),sender.getName());
                            resetWorlds=true;
                            Messages.info(sender,"Potwierdź w ciągu 5 minut: /core edycja nowa potwierdz "+resetRequest.id());
                            Messages.info(sender,"Wpisz powyższą komendę w tej konsoli. Gracze zostaną wyrzuceni, MOTD zmieni się, a kopia i zimny restart przygotują edycję. Nie usuwaj ręcznie MySQL ani świata world.");return;
                        }
                        if(!confirmed(args,"nowa",true)){Messages.error(sender,"Błędne potwierdzenie. Przygotuj nowy reset przez /core edycja nowa.");return;}
                        runReset(sender,core,resetRequest,true,null);
                    }
                    case "restart" -> {
                        if(resetPreparing){Messages.error(sender,"Przygotowanie resetu i kopii już trwa.");return;}
                        if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core)||core.persistence()==null)return;
                        if(args.length==2){
                            Messages.title(sender,"RESTART DANYCH SQL");
                            Messages.info(sender,"Zostaje: rangi administracji (pomocnik, pomocnik+, admin, właściciel), portfel i zakupy, bany, konta zweryfikowane na Discordzie.");
                            Messages.info(sender,"Od zera: pieniądze w grze, rangi graczy, postęp, działki, rynek, zadania, nagrody, mapa, wydarzenia. Światy na dysku zostają bez zmian.");
                            Messages.info(sender,"Przed wyczyszczeniem Core zapisze pełną kopię SQL; po restarcie serwer wróci w obecnym trybie ("+editions.snapshot().phase().publicLabel()+").");
                            resetRequest=core.persistence().prepare(editions.snapshot().edition(),editions.snapshot().revision(),sender.getName());
                            resetWorlds=false;
                            Messages.info(sender,"Potwierdź w ciągu 5 minut: /core edycja restart potwierdz "+resetRequest.id());
                            return;
                        }
                        if(!confirmed(args,"restart",false)){Messages.error(sender,"Błędne potwierdzenie. Przygotuj restart ponownie: /core edycja restart.");return;}
                        runReset(sender,core,resetRequest,false,editions.snapshot().phase());
                    }
                    case "przerwa" -> {
                        if(!(plugin instanceof pl.lokos.core.basic.CorePlugin core))return;
                        var window=core.maintenance();
                        if(args.length==2){
                            Messages.info(sender,window.active(System.currentTimeMillis())?"Przerwa techniczna do "+window.untilText()+".":"Brak przerwy technicznej.");
                            Messages.usage(sender,"/core edycja przerwa DD.MM.RRRR GG:MM | GG:MM | koniec");return;
                        }
                        if(args[2].equalsIgnoreCase("koniec")){
                            try{window.clear();}catch(java.io.IOException failure){Messages.error(sender,"Nie zapisano: "+failure.getMessage());return;}
                            Messages.success(sender,"Przerwa techniczna zakończona; serwer jest otwarty.");return;
                        }
                        long until;
                        try{until=args.length>=4?pl.lokos.core.edition.EditionScheduleService.parseFlexible(args[2],args[3])
                                :pl.lokos.core.edition.MaintenanceWindow.today(args[2]);}
                        catch(RuntimeException wrong){Messages.error(sender,"Podaj godzinę końca: GG:MM albo DD.MM.RRRR GG:MM (w przyszłości).");return;}
                        try{window.set(until,sender.getName());}
                        catch(java.io.IOException failure){Messages.error(sender,"Nie zapisano przerwy: "+failure.getMessage());return;}
                        int kicked=core.kickForMaintenance();
                        Messages.success(sender,"Przerwa techniczna do "+window.untilText()+". Wchodzi tylko administracja; rozłączono graczy: "+kicked+". Koniec przed czasem: /core edycja przerwa koniec");
                    }
                    case "tryb" -> {
                        if(args.length!=3){Messages.usage(sender,"/core edycja tryb budowa|beta|live");return;}
                        pl.lokos.core.edition.EditionService.Phase target=switch(args[2].toLowerCase(Locale.ROOT)){
                            case "budowa" -> pl.lokos.core.edition.EditionService.Phase.BUILD;
                            case "beta" -> pl.lokos.core.edition.EditionService.Phase.BETA;
                            case "live" -> pl.lokos.core.edition.EditionService.Phase.LIVE;
                            default -> null;
                        };
                        if(target==null){Messages.error(sender,"Wybierz: budowa, beta lub live.");return;}
                        if(target==pl.lokos.core.edition.EditionService.Phase.LIVE
                                &&!(pl.lokos.core.security.ServerConsole.is(sender))){
                            Messages.error(sender,"Premierę można uruchomić tylko z panelu serwera.");return;
                        }
                        if(target==pl.lokos.core.edition.EditionService.Phase.BETA){
                            if(betaProgram==null){Messages.error(sender,"Beta SQL niedostępne.");return;}
                            editions.startBeta(betaProgram,sender.getName()).whenComplete((approved,error)->
                                    respond(()->{
                                        if(error!=null)Messages.error(sender,
                                                "Nie zmieniono trybu: start BETA lub SQL nieudany.");
                                        else Messages.success(sender,"Beta aktywna; zaakceptowano "+
                                                approved.accepted()+" podań.");
                                    }));
                            return;
                        }
                        editions.changePhase(target,sender.getName()).whenComplete((mode,error)->
                                respond(()->{
                                    if(error!=null)Messages.error(sender,
                                            "Nie udało się zapisać zmiany. Poprzedni tryb pozostaje bez zmian.");
                                    else Messages.success(sender,"Nowy tryb: "+mode.phase().publicLabel()+
                                            ". Światy i dane nie zostały zresetowane.");
                                }));
                    }
                    case "tester" -> {
                        if(args.length!=4||!args[2].equalsIgnoreCase("dodaj")
                                &&!args[2].equalsIgnoreCase("usun")){
                            Messages.usage(sender,"/core edycja tester dodaj|usun <nick|UUID>");return;
                        }
                        boolean grant=args[2].equalsIgnoreCase("dodaj");
                        java.util.UUID direct=null;
                        try{direct=java.util.UUID.fromString(args[3]);}
                        catch(IllegalArgumentException ignored){}
                        if(direct!=null){
                            setTester(sender,direct,grant);
                        }else if(repository!=null&&args[3].matches("[A-Za-z0-9_]{3,16}")){
                            repository.uuidByName(args[3]).whenComplete((uuid,error)->respond(()->{
                                if(error!=null){Messages.error(sender,
                                        "Nie udało się odnaleźć konta gracza.");return;}
                                if(uuid==null){Messages.error(sender,
                                        "Tego gracza nie ma wśród zarejestrowanych kont.");return;}
                                setTester(sender,uuid,grant);
                            }));
                        }else Messages.error(sender,"Podaj nick zarejestrowanego gracza albo UUID.");
                    }
                    default -> Messages.usage(sender,"/core edycja [status|nowa|tryb|tester]");
                }
            }
            case "status" -> {
                String state = database == null ? "Wyłączona" : database.status().displayName();
                Messages.info(sender, "Baza danych: &a" + state
                        + "&7 | Graczy online: &a" + (playerData == null ? 0 : playerData.onlineCount()));
            }
            case "zdrowie" -> {
                MonitoringService.Health h = monitoring.snapshot();
                Messages.title(sender, "STAN SERWERA");
                Messages.info(sender, "TPS (1 min): &a" + String.format(Locale.ROOT, "%.2f", h.tps())
                        + " &8| &7Wątki JVM: &a" + h.threads());
                Messages.info(sender, "Pamięć: &a" + h.usedMb() + " / " + h.maxMb()
                        + " MiB &8(&a" + h.heapPercent() + "%&8)");
                Messages.info(sender, "Baza: &a" + h.databaseStatus()
                        + " &8(&7" + h.backend() + "&8) &8| &7Zadania: &a" + h.pluginTasks());
                Messages.info(sender, "Zapisywanie danych: &a" + h.queries() + " &7zapytań &8| &7Błędów: &c"
                        + h.sqlFailures() + " &8| &7Kolejka: &a" + h.sqlQueued()
                        + " &8| &7Oczekuje: &a" + h.sqlWaiting());
                Messages.info(sender, "Ostatnia operacja: &a" + h.lastSqlMs() + " ms");
                if(database!=null){var timing=database.latency().last();
                    Messages.info(sender,"SQL &f"+timing.operation()+" &7| kolejka &e"+timing.queueMs()+" ms &7| połączenie &e"+timing.connectionMs()+" ms &7| wykonanie &e"+timing.executionMs()+" ms");
                    Messages.info(sender,"Pracownicy SQL: &a"+database.workers()+" &7| tło w kolejce: &e"+database.backgroundQueued());
                    for(var slow:database.latency().slowest())Messages.info(sender,"SQL "+slow.operation()+": n="+slow.count()+", średnio="+slow.meanMs()+" ms, max="+slow.maxMs()+" ms, błędy="+slow.failures());
                }
            }
            case "diagnostyka" -> {
                if(args.length >= 2 && args[1].equalsIgnoreCase("wersje")) {
                    if(versionManager==null) {
                        Messages.error(sender,"Moduł wersji jeszcze nie działa.");
                        return;
                    }
                    Messages.title(sender,"ZGODNOŚĆ WERSJI");
                    Messages.info(sender,versionManager.diagnostics());
                    var counts=versionManager.onlineVersionCounts();
                    if(counts.isEmpty())Messages.info(sender,"Brak aktywnych graczy.");
                    counts.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                            .forEach(e->Messages.info(sender,e.getKey()+": &a"+e.getValue()));
                    Messages.hint(sender,versionManager.translatorReady()
                            ?"Zakres wersji zależy od ViaVersion/ViaBackwards."
                            :"Brak weryfikowanej translacji: "+pl.lokos.core.config.GeneralConfig.active().serverName()+" NIE obsługuje sam starszych klientów.");
                    return;
                }
                if(args.length >= 2 && args[1].equalsIgnoreCase("symulacja")) {
                    if(!(pl.lokos.core.security.ServerConsole.is(sender))) {
                        Messages.error(sender,"Symulacja dostępna tylko z konsoli serwera.");
                        return;
                    }
                    if(simulation==null) {
                        raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Diagnostyka jeszcze się nie uruchomiła.");
                        return;
                    }
                    String option = args.length>=3?args[2].toLowerCase(Locale.ROOT):"status";
                    switch(option) {
                        case "start" -> simulation.start(sender);
                        case "stop" -> simulation.stop(sender);
                        case "status" -> raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Symulacja: "+simulation.progress());
                        case "raport" -> raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Ostatni raport: "+simulation.lastReport());
                        default -> raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Użycie: /core diagnostyka symulacja start|stop|status|raport");
                    }
                    return;
                }
                MonitoringService.Health health = monitoring.snapshot();
                Messages.title(sender, "DIAGNOSTYKA "+pl.lokos.core.config.GeneralConfig.active().serverName());
                if(governor!=null) {
                    RuntimeGovernor.Snapshot state=governor.snapshot();
                    Messages.info(sender,"Tryb ochrony: &a"+state.loadTier()
                            +" &8| &7Nowe wejścia: &a"+state.admissionLimit()
                            +"&7/&a"+state.regularLimit()
                            +" &8| &7MOTD: &a"+state.advertisedCapacity());
                    Messages.info(sender,"Gracze online: &a"+state.realOnline()
                            +" &8| &7TPS: &a"+String.format(Locale.ROOT,"%.2f",state.tps())
                            +" &8| &7Heap: &a"+state.heapPercent()+"%");
                    Messages.info(sender,"Średni czas ticka (MSPT): &a"
                            +String.format(Locale.ROOT,"%.2f",plugin.getServer().getAverageTickTime())
                            +" ms &8| &7JVM CPU logiczne: &a"
                            +Runtime.getRuntime().availableProcessors());
                }
                Messages.info(sender,"Zapisywanie danych: &a"+health.databaseStatus()
                        +" &8| &7Rodzaj bazy: &a"+health.backend()
                        +" &8| &7Oczekujące: &a"+health.sqlWaiting()
                        +" &8| &7Błędy: &c"+health.sqlFailures());
                Messages.title(sender, "CZAS MODUŁÓW");
                if (health.modules().isEmpty()) Messages.info(sender, "Brak zebranych pomiarów.");
                for (MonitoringService.ModuleTiming timing : health.modules().stream().limit(8).toList()) {
                    Messages.info(sender, timing.name() + ": &a"
                            + String.format(Locale.ROOT, "%.3f", timing.meanMs())
                            + " ms średnio &8| &7max: &a" + timing.maxMs()
                            + " ms &8| &7ponad 50 ms: &a" + timing.slowCalls());
                }
                Messages.hint(sender,"Pomiary tylko części zadań "+pl.lokos.core.config.GeneralConfig.active().serverName()+"; szczegółowy profil: /spark profiler start --timeout 120");
                if(pl.lokos.core.security.ServerConsole.is(sender)) {
                    raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Test tylko z konsoli: /core diagnostyka symulacja start");
                    raw(sender,"["+pl.lokos.core.config.GeneralConfig.active().serverName()+"] Kontrola: /core diagnostyka symulacja status|raport|stop");
                }
            }
            case "przeladuj" -> {
                Messages.info(sender, "Wczytuję i sprawdzam konfiguracje w tle...");
                reload.reload().whenComplete((message, error) -> respond(() -> {
                    if (error != null) {
                        Throwable cause = error instanceof CompletionException && error.getCause() != null
                                ? error.getCause() : error;
                        Messages.error(sender, cause.getMessage() == null
                                ? "Nie udało się przeładować konfiguracji." : cause.getMessage());
                    } else {
                        Messages.success(sender, message);
                    }
                }));
            }
            case "ping" -> {
                if (repository == null) {
                    Messages.error(sender, "Zapisywanie danych jest wyłączone w ustawieniach.");
                    return;
                }
                Messages.info(sender, "Sprawdzam połączenie z danymi serwera...");
                repository.ping().whenComplete((delay, error) -> respond(() -> {
                    if (error != null) {
                        Messages.error(sender, "Nie udało się połączyć z danymi. Sprawdź panel serwera.");
                        plugin.getLogger().log(Level.WARNING, "Błąd testu MySQL", error);
                    } else {
                        Messages.success(sender, "Połączenie z bazą działa. Opóźnienie: &a" + delay + " ms");
                    }
                }));
            }
            case "stats" -> {
                if (args.length != 2) {
                    Messages.error(sender, "Brakuje nicku gracza.");
                    Messages.usage(sender, "/core stats <nick>");
                    return;
                }
                if (repository == null) {
                    Messages.error(sender, "Zapisywanie danych jest wyłączone.");
                    return;
                }
                String name = args[1];
                repository.findByName(name).whenComplete((stats, error) -> respond(() -> {
                    if (error != null) {
                        Messages.error(sender, "Nie udało się pobrać statystyk.");
                        plugin.getLogger().log(Level.WARNING, "Błąd statystyk MySQL", error);
                    } else if (stats == null) {
                        Messages.error(sender, "Nie znaleziono gracza &c&n" + name + "&r&c w bazie.");
                    } else {
                        Messages.title(sender, "STATYSTYKI " + stats.name());
                        Messages.info(sender, "Wejścia: &a" + stats.joins());
                        Messages.info(sender, "Czas gry: " + PlayerDataHelper.formatPlaytime(stats.playtimeMs()));
                        Messages.info(sender, "Pierwsze wejście: "+date(stats.firstSeen()));
                        Messages.info(sender, "Ostatnia aktywność: "+date(stats.lastSeen()));
                        org.bukkit.entity.Player online=org.bukkit.Bukkit.getPlayerExact(stats.name());
                        if(online!=null){
                            Messages.info(sender,"Status: &aonline &8• &7Świat: &e"+
                                    online.getWorld().getName());
                            Messages.info(sender,"Życie: &a"+
                                    String.format(java.util.Locale.ROOT,"%.1f",online.getHealth())+
                                    " &8• &7Głód: &a"+online.getFoodLevel()+
                                    " &8• &7Poziom: &a"+online.getLevel());
                            Messages.info(sender,"Ping: "+online.getPing()+" ms"+
                                    " • Tryb: "+online.getGameMode().name().toLowerCase(java.util.Locale.ROOT));
                            Messages.info(sender,"Pozycja: "+
                                    online.getLocation().getBlockX()+", "+
                                    online.getLocation().getBlockY()+", "+
                                    online.getLocation().getBlockZ());
                            Messages.info(sender,"Doświadczenie: poziom "+online.getLevel()+
                                    " • Postęp: "+Math.round(online.getExp()*100)+"%");
                            Messages.info(sender,"Ekwipunek: "+
                                    java.util.Arrays.stream(online.getInventory().getStorageContents())
                                            .filter(item->item!=null && !item.getType().isAir())
                                            .count()+" zajętych miejsc");
                            var rank=ranks==null?null:ranks.snapshot().forPlayer(online.getUniqueId());
                            if(rank!=null)Messages.info(sender,"Ranga: &e"+rank.name());
                        }else Messages.info(sender,"Status: &7offline");
                        if(career!=null)repository.uuidByName(stats.name())
                                .thenCompose(uuid->uuid==null?
                                        java.util.concurrent.CompletableFuture.completedFuture(null):
                                        career.career(uuid))
                                .whenComplete((details,issue)->respond(()->{
                                    if(issue!=null){
                                        Messages.error(sender,"Nie udało się odczytać kariery gracza.");
                                        return;
                                    }
                                    if(details==null)return;
                                    Messages.title(sender,"KARIERA • "+stats.name());
                                    Messages.info(sender,"Zabójstwa graczy: &a"+details.playerKills()+
                                            " &8• &7Pokonane moby: &a"+details.mobKills()+
                                            " &8• &7Śmierci: &a"+details.deaths());
                                    Messages.info(sender,"Otwarte skrzynie: "+details.crates()+
                                            " • Ukończone eventy: "+details.events());
                                    Messages.info(sender,"Czas aktywnej kariery: "+
                                            PlayerDataHelper.formatPlaytime(details.playTicks()*50L));
                                    Messages.info(sender,"Wykopane rudy: &a"+details.ores()+
                                            " &8• &7Dystans: &a"+
                                            String.format(java.util.Locale.ROOT,"%.2f",
                                                    details.distance()/100000.0)+" km");
                                    if(!details.details().isEmpty()){
                                        Messages.title(sender,"WYDOBYTE SUROWCE");
                                        details.details().entrySet().stream()
                                                .sorted(java.util.Map.Entry.<String,Long>comparingByValue()
                                                        .reversed())
                                                .forEach(entry->Messages.info(sender,
                                                        entry.getKey().toLowerCase(java.util.Locale.ROOT)
                                                                .replace('_',' ')+": &a"+entry.getValue()));
                                    }
                                }));
                    }
                }));
            }
            default -> {
                Messages.error(sender, "Nieznana podkomenda: &c&n" + args[0] + "&r&c.");
                Messages.hint(sender, "Użyj &a/core pomoc&7, aby zobaczyć polecenia.");
            }
        }
    }

    private static String date(long epoch){
        if(epoch<=0)return "brak zapisu";
        return java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                .withZone(java.time.ZoneId.of("Europe/Warsaw"))
                .format(java.time.Instant.ofEpochMilli(epoch));
    }

    /** Subcommands that moved to /lobby survival; the console no longer runs them here. */
    static boolean lobbyManaged(String[] args){
        if(args.length<2)return false;
        String sub=args[1].toLowerCase(Locale.ROOT);
        if(List.of("tryb","termin","przerwa","tester").contains(sub))return true;
        // Planning a new edition (date or cancel) is /lobby survival nowa-edycja; the immediate reset stays here.
        if(sub.equals("nowa")&&args.length>=3&&!args[2].equalsIgnoreCase("potwierdz"))return true;
        // Starting or planning the beta is /lobby survival beta; reviewing applications stays here.
        return sub.equals("beta")&&(args.length==2||args[2].equalsIgnoreCase("start")||args[2].equalsIgnoreCase("termin")
                ||pl.lokos.core.edition.EditionScheduleService.isDate(args[2]));
    }

    private void setTester(CommandSender sender,java.util.UUID target,boolean grant){
        editions.tester(target,grant,sender.getName())
                .whenComplete((success,error)->respond(()->{
                    if(error!=null||!Boolean.TRUE.equals(success))
                        Messages.error(sender,"Nie udało się zapisać dostępu testera.");
                    else Messages.success(sender,grant?
                            "Przyznano dostęp do beta-testów.":"Odebrano dostęp do beta-testów.");
                }));
    }

    static final java.util.List<String> EDITION_HELP=java.util.List.of(
            "Wejście, faza (budowa/beta/edycja), otwarcie, nowa edycja, przerwy i testerzy: w Lobby, /lobby survival",
            "/core edycja status | plan | gotowosc — stan i gotowość resetu",
            "/core edycja backup — kopia stałych danych",
            "/core edycja restart — wyczyszczenie danych SQL z potwierdzeniem",
            "/core edycja nowa — natychmiastowy reset nowej edycji z potwierdzeniem",
            "/core edycja beta podania|akceptuj|odrzuc|bledy — zgłoszenia do bety");
    private boolean resetWorlds;
    /** The confirmation must match the prepared request, its kind (with or without worlds) and the edition revision. */
    private boolean confirmed(String[] args,String kind,boolean worlds){
        return args.length==4&&args[2].equalsIgnoreCase("potwierdz")&&resetRequest!=null&&resetWorlds==worlds
                &&System.currentTimeMillis()<=resetRequest.expiresAt()&&resetRequest.id().equals(args[3])
                &&resetRequest.edition()==editions.snapshot().edition()&&resetRequest.revision()==editions.snapshot().revision();
    }
    /** Scheduled launch: called by the edition plan at the planned minute, as the console. */
    public boolean automaticNewEdition(){
        if(resetPreparing||editions==null||!editions.ready()
                ||!(plugin instanceof pl.lokos.core.basic.CorePlugin core)||core.persistence()==null)return false;
        var console=Bukkit.getConsoleSender();
        resetRequest=core.persistence().prepare(editions.snapshot().edition(),editions.snapshot().revision(),"harmonogram");
        resetWorlds=true;
        runReset(console,core,resetRequest,true,pl.lokos.core.edition.EditionService.Phase.LIVE);
        return true;
    }
    /**
     * The one reset pipeline: SQL lock of the edition, kick, verified backups, staged world reset (only with worlds),
     * confirmed request, cold restart. The SQL wipe itself runs at the next start (PersistenceCoordinator).
     * @param afterRestart phase to switch to once the reset has been applied, or null to stay in BUILD
     */
    private void runReset(org.bukkit.command.CommandSender sender,pl.lokos.core.basic.CorePlugin core,
                          pl.lokos.core.persistence.PersistenceCoordinator.ResetRequest confirmed,boolean worlds,
                          pl.lokos.core.edition.EditionService.Phase afterRestart){
        resetPreparing=true;
        editions.prepareNewEdition(sender.getName()).whenComplete((snapshot,phaseFailure)->respond(()->{
            if(phaseFailure!=null){resetPreparing=false;Messages.error(sender,"Nie zablokowano edycji w SQL; reset nie rozpoczął się.");
                core.editionPlan().failed("blokada edycji w SQL: "+phaseFailure.getMessage());return;}
            core.lockForEditionRestart();
            for(var player:new java.util.ArrayList<>(Bukkit.getOnlinePlayers()))player.kick(
                    pl.lokos.core.helpers.Colors.color(pl.lokos.core.helpers.DisconnectStyle.screen(
                    worlds?"NOWA EDYCJA":"RESTART SERWERA",worlds?"Przygotowujemy nową edycję! Informacje znajdziesz na Discordzie.":"Odświeżamy dane serwera. Wróć za kilka minut.",false)));
            var preparing=new pl.lokos.core.persistence.PersistenceCoordinator.ResetRequest(
                    confirmed.id(),snapshot.edition(),snapshot.revision(),confirmed.actor(),confirmed.issuedAt(),confirmed.expiresAt());
            Bukkit.getScheduler().runTaskLater(plugin,()->core.persistence().prepareReset(preparing)
                    .whenComplete((ignored,failure)->respond(()->{
                resetPreparing=false;
                if(failure!=null){plugin.getLogger().log(java.util.logging.Level.WARNING,"Edition reset preflight rejected",failure);
                    core.editionPlan().failed("kopia/kontrola przed resetem: "+failure.getMessage());
                    Messages.error(sender,"Reset nie został potwierdzony. Serwer pozostaje zamknięty; sprawdź kopie i nierozliczone przedmioty, następnie uruchom ponownie.");return;}
                if(!Bukkit.getOnlinePlayers().isEmpty()){Messages.error(sender,"Gracze nadal są połączeni; reset nie został potwierdzony.");
                    core.editionPlan().failed("gracze nadal połączeni");return;}
                try{
                    if(worlds){
                        var paths=core.editionRealmPaths();
                        pl.lokos.core.persistence.WorldEditionReset.stage(plugin.getDataFolder().toPath(),Bukkit.getServer().getLevelDirectory(),preparing.id(),paths);
                    }
                    core.editionPlan().afterRestart(afterRestart,preparing.edition());
                    core.persistence().confirm(preparing);resetRequest=null;
                }catch(java.io.IOException error){Messages.error(sender,"Nie zapisano potwierdzenia. Zachowano dane i blokadę wejścia; sprawdź logi przed restartem.");
                    core.editionPlan().failed("zapis potwierdzenia: "+error.getMessage());return;}
                Messages.success(sender,worlds?"Kopie zweryfikowane. Restart przygotuje nową edycję, zachowując world i spawn."
                        :"Kopie zweryfikowane. Restart wyczyści dane SQL (bez zmian w światach).");
                Bukkit.getScheduler().runTask(plugin,()->Bukkit.spigot().restart());
            })),2L);
        }));
    }
    private void respond(Runnable callback) {
        if (plugin.isEnabled()) plugin.getServer().getScheduler().runTask(plugin, callback);
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!CoreAccess.admin(source.getSender(),ranks,permission)) return List.of();
        if (args.length == 0) return List.of();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return List.of("pomoc", "build", "test", "bledy", "motd", "przenies", "lobby", "edycja", "pamiec", "ochrona", "zlecenia", "status", "ping", "stats", "zdrowie", "diagnostyka", "przeladuj", "konsola").stream()
                    .filter(option -> option.startsWith(prefix)).toList();
        }
        if(args.length==2&&args[0].equalsIgnoreCase("motd"))return List.of("zmien","linia","status","anuluj").stream().filter(v->v.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&args[0].equalsIgnoreCase("motd")&&List.of("linia","anuluj").contains(args[1].toLowerCase(Locale.ROOT)))return List.of("1","2");
        if(args.length==3&&args[0].equalsIgnoreCase("motd")&&args[1].equalsIgnoreCase("zmien"))return List.of("30s","1m","1h","1d");
        if(args.length==4&&args[0].equalsIgnoreCase("motd")&&args[1].equalsIgnoreCase("linia"))return List.of("30s","1m","1h","1d");
        if(args.length==2&&args[0].equalsIgnoreCase("przenies"))return List.of("testowy","normalny","status").stream().filter(v->v.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        if(args.length==2&&args[0].equalsIgnoreCase("edycja"))
            return List.of("beta","nowa","restart","status","plan","backup","gotowosc").stream()
                    .filter(x->x.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("nowa"))
            return List.of(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw")).plusDays(1)
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")),"anuluj").stream()
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("przerwa"))
            return List.of(java.time.LocalTime.now(java.time.ZoneId.of("Europe/Warsaw")).plusHours(1).withMinute(0)
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")),"koniec").stream()
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        if(args.length==4&&args[0].equalsIgnoreCase("edycja")&&List.of("nowa","beta","przerwa").contains(args[1].toLowerCase(Locale.ROOT))
                &&pl.lokos.core.edition.EditionScheduleService.isDate(args[2]))
            return List.of("18:00","17:00","20:00");
        if(args.length==3&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("beta"))
            return java.util.stream.Stream.concat(java.util.stream.Stream.of(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw")).plusDays(1)
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu"))),
                    java.util.stream.Stream.of("start","termin","podania","akceptuj","odrzuc","bledy","blad"))
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("tryb"))
            return List.of("budowa","beta","live").stream()
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        if(args.length==3&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("tester"))
            return List.of("dodaj","usun").stream()
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        if(args.length==2&&args[0].equalsIgnoreCase("konsola")
                &&pl.lokos.core.security.ServerConsole.is(source.getSender())) {
            return List.of("status","wyczysc","tryb").stream()
                    .filter(x->x.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        if(args.length==3&&args[0].equalsIgnoreCase("konsola")
                &&args[1].equalsIgnoreCase("tryb")
                &&pl.lokos.core.security.ServerConsole.is(source.getSender())) {
            return List.of("normalny","statystyki","cichy").stream()
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        }
        if(args.length == 2 && args[0].equalsIgnoreCase("diagnostyka")){
            List<String> options=pl.lokos.core.security.ServerConsole.is(source.getSender())
                    ?List.of("wersje","symulacja"):List.of("wersje");
            return options.stream()
                    .filter(x->x.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        if(args.length == 3 && args[0].equalsIgnoreCase("diagnostyka")
                &&args[1].equalsIgnoreCase("symulacja")
                &&pl.lokos.core.security.ServerConsole.is(source.getSender())) {
            return List.of("start","stop","status","raport").stream()
                    .filter(x->x.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        }
        if(args.length==4&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("tester"))
            return pl.lokos.core.helpers.Suggest.players(source.getSender());
        if(args.length==3&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("termin"))return List.of("usun");
        if(args.length==4&&args[0].equalsIgnoreCase("edycja")&&args[1].equalsIgnoreCase("beta")&&args[2].equalsIgnoreCase("termin"))return List.of("usun");
        if (args.length == 2 && args[0].equalsIgnoreCase("stats")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return plugin.getServer().getOnlinePlayers().stream()
                    .map(player -> player.getName())
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}

