package pl.lokos.core.registry;

import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.commands.mod.*;
import pl.lokos.core.commands.admin.*;
import pl.lokos.core.commands.player.*;
import pl.lokos.core.security.CorePermissionAliases;
import pl.lokos.core.database.*;
import pl.lokos.core.manager.*;
import pl.lokos.core.gui.ranks.RankMenuFactory;
import pl.lokos.core.diagnostics.MonitoringService;
import pl.lokos.core.versions.VersionManager;
import pl.lokos.core.diagnostics.ConsoleLogControl;
import pl.lokos.core.performance.RuntimeGovernor;
import pl.lokos.core.performance.PerformanceDiagnosticSimulation;
import pl.lokos.core.config.HotReloadService;
import pl.lokos.core.chat.ChatManager;
import pl.lokos.core.msg.PrivateMessageManager;
import pl.lokos.core.helpers.PermissionCatalog;
import pl.lokos.core.staff.StaffManager;
import pl.lokos.core.staff.InventoryAudit;
import pl.lokos.core.staff.StaffActions;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.gui.items.SpecialItemMenu;
import pl.lokos.core.anticheat.AntiCheatManager;
import pl.lokos.core.events.*;
import pl.lokos.core.border.BorderManager;
import pl.lokos.core.border.BorderMapMenu;
import pl.lokos.core.crates.CrateManager;
import pl.lokos.core.crafting.CraftingManager;

public final class CommandRegistry {
    private final JavaPlugin plugin;
    private CommandCatalog modules;
    private pl.lokos.core.database.PlayerCareerStats career;
    private pl.lokos.core.quests.QuestService quests;
    public CommandRegistry withQuests(pl.lokos.core.quests.QuestService quests){
        this.quests=quests;return this;
    }
    public CommandRegistry withCareer(pl.lokos.core.database.PlayerCareerStats career){
        this.career=career;return this;
    }
    private pl.lokos.core.edition.EditionService editions;
    private pl.lokos.core.edition.EditionMenu editionMenu;
    private pl.lokos.core.edition.BetaProgramRepository betaProgram;
    private pl.lokos.core.edition.EditionScheduleService editionSchedule;
    public CommandRegistry withEdition(pl.lokos.core.edition.EditionService service,
                                        pl.lokos.core.edition.EditionMenu menu,
                                        pl.lokos.core.edition.BetaProgramRepository betaProgram,
                                        pl.lokos.core.edition.EditionScheduleService editionSchedule){
        this.editions=service;this.editionMenu=menu;
        this.betaProgram=betaProgram;this.editionSchedule=editionSchedule;
        return this;
    }

    public CommandRegistry withModules(CommandCatalog value){
        modules=value;
        return this;
    }
    private pl.lokos.core.skins.PlayerCosmetics cosmetics;
    private EventRotation eventRotation;
    private RuntimeGovernor governor;
    private PerformanceDiagnosticSimulation simulation;
    private ConsoleLogControl consoleLog;
    private VersionManager versionManager;
    private RankVisualManager sidebarVisuals;
    public CommandRegistry withSidebar(RankVisualManager sidebar){
        this.sidebarVisuals=sidebar;
        return this;
    }
    public CommandRegistry withVersions(VersionManager versions){
        this.versionManager=versions;
        return this;
    }
    public CommandRegistry withDiagnostics(RuntimeGovernor governor, PerformanceDiagnosticSimulation simulation,
                                           ConsoleLogControl consoleLog){
        this.governor=governor;
        this.simulation=simulation;
        this.consoleLog=consoleLog;
        return this;
    }
    public CommandRegistry withRotation(EventRotation rotation){
        eventRotation=rotation;return this;
    }
    public CommandRegistry(JavaPlugin plugin){this.plugin=plugin;}
    public CommandRegistry withCosmetics(pl.lokos.core.skins.PlayerCosmetics prefs){
        this.cosmetics=prefs;return this;
    }
    public void register(CommandCatalog config,DatabaseManager database,PlayerRepository repository,
                         PlayerDataManager playerData,RankManager ranks,RankMenuFactory menus,
                         MonitoringService monitoring, HotReloadService hotReload,ChatManager chats,
                         PrivateMessageManager privateMessages,StaffManager staff,InventoryAudit inventoryAudit,
                         SpecialItemService items,SpecialItemMenu itemMenu,AntiCheatManager anticheat,
                         EventManager events,CrateManager crates,BorderManager border,
                         CraftingManager crafting) {
        if(ranks!=null && config.ranga().enabled()){
            declare(config.ranga().permission(),PermissionDefault.OP);
            registerCommand("ranga",config.ranga().description(),config.ranga().aliases(),
                    new RankCommand(plugin,ranks,config.ranga().permission(),menus));
        }
        if(chats!=null && config.chat().enabled()){
            declare(config.chat().permission(),PermissionDefault.OP);
            registerCommand("chat",config.chat().description(),config.chat().aliases(),
                    new ChatCommand(plugin,chats,ranks,config.chat().permission()));
        }
        if(privateMessages!=null && (config.msg().enabled() || config.reply().enabled())){
            declare("core.msg.use",PermissionDefault.TRUE);
            declare(config.msg().permission(),PermissionDefault.FALSE);
            declare(config.reply().permission(),PermissionDefault.FALSE);
            declare("core.msg.staff",PermissionDefault.FALSE);
            declare("core.msg.protected",PermissionDefault.FALSE);
            declare("core.msg.bypass.cooldown",PermissionDefault.FALSE);
            var adminNodes=new PermissionCatalog(config).administrativeNodes();
            PrivateMessageCommand msg=new PrivateMessageCommand(plugin,privateMessages,
                    chats,ranks,adminNodes,config.chat().permission(),config.msg().permission());
            msg.setCosmetics(cosmetics);
            if(config.msg().enabled())
                registerCommand("msg",config.msg().description(),config.msg().aliases(),msg);
            if(config.reply().enabled()){
                registerCommand("reply",config.reply().description(),
                        config.reply().aliases(),new ReplyCommand(msg,config.reply().permission()));
            }
        }
        if(staff!=null){
            StaffActions actions=new StaffActions(plugin,ranks,staff,inventoryAudit);
            staffCommand("tp",config.tp(),new TeleportCommand(actions,ranks,config.tp().permission()));
            staffCommand("vanish",config.vanish(),new VanishCommand(actions,ranks,config.vanish().permission()));
            staffCommand("helpop",config.helpop(),new HelpopCommand(actions,ranks,config.helpop().permission()));
            staffCommand("gamemode",config.gamemode(),new GamemodeCommand(actions,ranks,config.gamemode().permission()));
            staffCommand("fly",config.fly(),new FlyCommand(actions,ranks,config.fly().permission()));
            staffCommand("broadcast",config.broadcast(),new BroadcastCommand(actions,ranks,config.broadcast().permission()));
            staffCommand("inventoryopen",config.inventoryopen(),
                    new InventoryOpenCommand(actions,ranks,config.inventoryopen().permission()));
            staffCommand("speed",config.speed(),new SpeedCommand(actions,ranks,config.speed().permission()));
        }
        if(items!=null && config.przedmiot().enabled()){
            declare(config.przedmiot().permission(),PermissionDefault.OP);
            registerCommand("przedmiot",config.przedmiot().description(),
                    config.przedmiot().aliases(),
                    new SpecialItemAdminCommand(items,itemMenu,ranks,config.przedmiot().permission()));
        }
        if(anticheat!=null&&config.antycheat().enabled()){
            declare(config.antycheat().permission(),PermissionDefault.OP);
            declare("core.antycheat.alerts",PermissionDefault.OP);
            registerCommand("antycheat",config.antycheat().description(),
                    config.antycheat().aliases(),new AntiCheatCommand(plugin,anticheat,ranks,
                            config.antycheat().permission()));
        }
        if(events!=null){
            declare("core.event.info",PermissionDefault.TRUE);
            if(config.eventy().enabled()){
                declare(config.eventy().permission(),PermissionDefault.TRUE);
                registerCommand("eventy",config.eventy().description(),config.eventy().aliases(),
                        new EventsCommand(events,ranks,config.eventy().permission()));
            }
            if(config.event().enabled()){
                declare(config.event().permission(),PermissionDefault.OP);
                registerCommand("event",config.event().description(),config.event().aliases(),
                        new EventAdminCommand(plugin,events,ranks,config.event().permission())
                                .withRotation(eventRotation));
            }
            registerCommand("zima","Informacje: "+EventType.ZIMA.title(),java.util.List.of(),
                    new WinterEventCommand(events,ranks));
            registerCommand("halloween","Informacje: "+EventType.HALLOWEEN.title(),java.util.List.of(),
                    new HalloweenEventCommand(events,ranks));
            registerCommand("wielkanoc","Informacje: "+EventType.WIELKANOC.title(),java.util.List.of(),
                    new EasterEventCommand(events,ranks));
            registerCommand("lato","Informacje: "+EventType.LATO.title(),java.util.List.of(),
                    new SummerEventCommand(events,ranks));
            registerCommand("zabojstwa","Informacje: "+EventType.ZABOJSTWA.title(),java.util.List.of(),
                    new KillsEventCommand(events,ranks));
            registerCommand("meteory","Informacje: "+EventType.METEORY.title(),java.util.List.of(),
                    new MeteorEventCommand(events,ranks));
            registerCommand("zniwa","Informacje: "+EventType.ZNIWA.title(),java.util.List.of(),
                    new HarvestEventCommand(events,ranks));
            registerCommand("wedkowanie","Informacje: "+EventType.WEDKOWANIE.title(),java.util.List.of(),
                    new FishingEventCommand(events,ranks));
            registerCommand("lowy","Informacje: "+EventType.LOWY.title(),java.util.List.of(),
                    new HuntingEventCommand(events,ranks));
        }
        if(crafting!=null && config.crafting().enabled() && crafting.config().enabled()){
            declare(config.crafting().permission(),PermissionDefault.TRUE);
            registerCommand("crafting",config.crafting().description(),config.crafting().aliases(),
                    new CraftingCommand(crafting,ranks,config.crafting().permission()));
        }
        if(crates!=null){
            if(config.skrzynie().enabled()){
                declare(config.skrzynie().permission(),PermissionDefault.TRUE);
                registerCommand("skrzynie",config.skrzynie().description(),config.skrzynie().aliases(),
                        new CratesCommand(crates,ranks,config.skrzynie().permission(),
                                config.skrzynia().permission()));
            }
            if(config.klucze().enabled()){
                declare(config.klucze().permission(),PermissionDefault.TRUE);
                registerCommand("klucze",config.klucze().description(),config.klucze().aliases(),
                        new KeysCommand(crates,ranks,config.klucze().permission()));
            }
            if(config.skrzynia().enabled()){
                declare(config.skrzynia().permission(),PermissionDefault.OP);
                registerCommand("skrzynia",config.skrzynia().description(),
                        config.skrzynia().aliases(),
                        new CrateAdminCommand(crates,ranks,config.skrzynia().permission()));
            }
        }
        if(border!=null&&config.granica().enabled()){
            declare(config.granica().permission(),PermissionDefault.OP);
            registerCommand("granica",config.granica().description(),config.granica().aliases(),
                    new BorderCommand(plugin,border,ranks,config.granica().permission()));
        }
        if(border!=null){
            BorderMapMenu borderMap=new BorderMapMenu(plugin,border,quests,plugin instanceof pl.lokos.core.basic.CorePlugin core?core.exploration():null);
            pl.lokos.core.border.WorldAtlasService atlas=null;
            if(plugin instanceof pl.lokos.core.basic.CorePlugin core){
                core.setBorderMapMenu(borderMap);atlas=core.worldAtlas();borderMap.setAtlas(atlas);
            }
            plugin.getServer().getPluginManager().registerEvents(borderMap,plugin);
            registerCommand("mapa","Mapa okolicy i sektorów",java.util.List.of("sektory"),
                    new pl.lokos.core.commands.player.MapCommand(borderMap,atlas,
                            plugin instanceof pl.lokos.core.basic.CorePlugin owner?player->{
                                var plots=owner.plots();var plot=plots==null?null:plots.memberPlot(player);
                                return plot==null?java.util.Set.<java.util.UUID>of():plots.memberIds(plot);
                            }:null));
        }
        // Sidebar text cannot be clicked in Minecraft; provide a real
        // Adventure open_url chat message via a public player command.
        registerCommand("strona","Otwórz "+pl.lokos.core.config.GeneralConfig.active().websiteHost()+"",
                java.util.List.of("www"),new WebsiteCommand(plugin));
        if(sidebarVisuals!=null && hotReload!=null) {
            declare("core.sidebar.admin",PermissionDefault.OP);
            if(modules==null||modules.enabled("sidebar")){
                var sidebar=modules==null?null:modules.get("sidebar");
                declare(sidebar==null?"core.commands.sidebar":sidebar.permission(),PermissionDefault.TRUE);
                registerCommand("sidebar","Włącz lub wyłącz swój panel",
                        sidebar==null?java.util.List.of():sidebar.aliases(),new SidebarCommand(sidebarVisuals,ranks,sidebar==null?null:sidebar.permission(),modules==null?"sidebar":modules.name("sidebar")));
            }
            registerCommand("reload","Przeładuj Config.json dla "+pl.lokos.core.config.GeneralConfig.active().serverName(),
                    java.util.List.of(),new SidebarReloadCommand(plugin,hotReload,ranks));
        }
        if(config.core().enabled()){
            declare(config.core().permission(),PermissionDefault.OP);
            registerCommand("core",config.core().description(),config.core().aliases(),
                    new CoreCommand(plugin,database,repository,playerData,config.core().permission(),
                            monitoring,hotReload,ranks,governor,simulation,consoleLog,versionManager,
                            editions,editionMenu,betaProgram,editionSchedule,career));
        }
    }
    private void registerCommand(String id,String description,
                                 java.util.List<String> aliases,
                                 io.papermc.paper.command.brigadier.BasicCommand command){
        if(modules==null)plugin.registerCommand(id,description,aliases,command);
        else modules.register(plugin,id,command);
    }
    private void staffCommand(String name,CommandCatalog.Definition entry,
                              io.papermc.paper.command.brigadier.BasicCommand handler){
        if(!entry.enabled())return;
        declare(entry.permission(),name.equals("helpop")?PermissionDefault.TRUE:PermissionDefault.OP);
        java.util.List<String> aliases=new java.util.ArrayList<>(entry.aliases());
        registerCommand(name,entry.description(),aliases,handler);
    }
    private void declare(String name,PermissionDefault value){
        // Keep Bukkit's registered legacy nodes for external permission plugins.
        // Administrative aliases retain their original OP-only default.
        String canonical=CorePermissionAliases.canonical(name);
        if(plugin.getServer().getPluginManager().getPermission(canonical)==null)
            plugin.getServer().getPluginManager().addPermission(new Permission(canonical,value));
        if(CorePermissionAliases.owned(canonical)){
            String legacy=CorePermissionAliases.legacy(canonical);
            if(!legacy.equals(canonical)
                    &&plugin.getServer().getPluginManager().getPermission(legacy)==null)
                plugin.getServer().getPluginManager().addPermission(new Permission(legacy,value));
        }
    }
}
