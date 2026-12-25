package pl.lokos.core.basic;

import pl.lokos.core.gui.whitelist.WhitelistMenu;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.config.CoreConfig;
import pl.lokos.core.security.CoreFeatureDefaults;
import pl.lokos.core.config.JsonConfigManager;
import pl.lokos.core.whitelist.*;
import pl.lokos.core.commands.admin.WhitelistCommand;
import pl.lokos.core.listeners.players.WhitelistListener;
import pl.lokos.core.skins.SkinService;
import pl.lokos.core.security.AntiBotGuard;
import pl.lokos.core.security.ConnectionAdmissionGate;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import pl.lokos.core.database.DatabaseManager;
import pl.lokos.core.database.PlayerRepository;
import pl.lokos.core.database.WorldTelemetry;
import pl.lokos.core.gui.regions.RegionMenuFactory;
import pl.lokos.core.gui.ranks.RankMenuFactory;
import pl.lokos.core.gui.ranks.RankMenuListener;
import pl.lokos.core.manager.RegionBorderPreview;
import pl.lokos.core.listeners.commands.CoreCommandVisibilityListener;
import pl.lokos.core.listeners.regions.RegionProtectionListener;
import pl.lokos.core.listeners.players.RegionPlayerListener;
import pl.lokos.core.gui.regions.RegionMenuListener;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.manager.RegionTeleportManager;
import pl.lokos.core.manager.PlayerStatusBar;
import pl.lokos.core.region.RegionSelection;
import pl.lokos.core.registry.RegionCommandRegistry;
import pl.lokos.core.gui.InventoryRegistry;
import pl.lokos.core.listeners.players.PlayerConnectionListener;
import pl.lokos.core.manager.PlayerDataManager;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.network.wallet.SurvivalAdmission;
import pl.lokos.core.network.wallet.SurvivalAdmission.Decision;
import pl.lokos.core.manager.RankVisualManager;
import pl.lokos.core.listeners.players.RankListener;
import pl.lokos.core.registry.CommandRegistry;
import pl.lokos.core.registry.ConfigRegistry;
import pl.lokos.core.registry.ServiceRegistry;
import pl.lokos.core.registry.PluginServiceFactory;
import pl.lokos.core.diagnostics.MonitoringService;
import pl.lokos.core.diagnostics.ConsoleLogControl;
import pl.lokos.core.diagnostics.DiskSafetyMonitor;
import pl.lokos.core.config.HotReloadService;
import pl.lokos.core.chat.ChatManager;
import pl.lokos.core.chat.ChatListener;
import pl.lokos.core.msg.PrivateMessageManager;
import pl.lokos.core.msg.PrivateMessageListener;
import pl.lokos.core.listeners.commands.UnknownCommandListener;
import pl.lokos.core.staff.StaffManager;
import pl.lokos.core.staff.InventoryAudit;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.registry.CommandCatalog;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.commands.player.MoneyCommand;
import pl.lokos.core.anticheat.AntiCheatManager;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.gui.items.SpecialItemMenu;
import pl.lokos.core.manager.BossBarHub;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.events.EventRotation;
import pl.lokos.core.crates.CrateManager;
import pl.lokos.core.crafting.CraftingManager;
import pl.lokos.core.border.BorderManager;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.commands.player.PlotCommand;
import pl.lokos.core.plots.PlotChatListener;
import pl.lokos.core.commands.player.RankingsCommand;
import pl.lokos.core.network.ModeSessionGate;
import pl.lokos.core.commands.admin.NpcCommand;
import pl.lokos.core.commands.player.MarketCommand;
import pl.lokos.core.commands.player.SellCommand;
import pl.lokos.core.market.MarketService;
import pl.lokos.core.market.MarketRepository;
import pl.lokos.core.gui.market.MarketMenu;
import pl.lokos.core.npc.NpcRepository;
import pl.lokos.core.npc.NpcService;
import pl.lokos.core.npc.NpcShop;
import pl.lokos.core.gui.npc.NpcEquipmentMenu;
import pl.lokos.core.gui.catalog.ItemCatalog;
import pl.lokos.core.commands.player.HelpCommand;
import pl.lokos.core.commands.player.ItemCatalogCommand;
import pl.lokos.core.notifications.NotificationService;
import pl.lokos.core.notifications.NotificationRepository;
import pl.lokos.core.notifications.NotificationPreferences;
import pl.lokos.core.commands.player.NotificationCommand;
import pl.lokos.core.commands.player.CrateBattleCommand;
import pl.lokos.core.commands.player.AbyssCommand;
import pl.lokos.core.commands.player.ProfileCommand;
import pl.lokos.core.commands.player.PremiumCommand;
import pl.lokos.core.commands.player.MediaCommand;
import pl.lokos.core.commands.player.ClaimKeysCommand;
import pl.lokos.core.abyss.*;
import pl.lokos.core.motd.ServerListMotd;
import pl.lokos.core.versions.VersionManager;
import pl.lokos.core.motd.MotdPresentation;
import pl.lokos.core.performance.RuntimeGovernor;
import pl.lokos.core.performance.PerformanceDiagnosticSimulation;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

public final class CorePlugin extends JavaPlugin {
    private pl.lokos.core.journey.SurvivalProgressService journey;
    private pl.lokos.core.daily.DailyRewardService dailyRewards;
    private pl.lokos.core.journey.ProgressReport progressReport;
    private pl.lokos.core.raid.RaidService raids;
    private pl.lokos.core.race.GhastRaceService ghastRaces;
    private pl.lokos.core.zone.ZoneService spawnZone;
    private pl.lokos.core.quests.QuestService quests;
    private pl.lokos.core.quests.QuestActivities questActivities;
    private pl.lokos.core.items.ArmorSetService armorSets;
    private pl.lokos.core.items.ToolAbilities toolAbilities;
    private pl.lokos.core.quests.QuestVisuals questVisuals;
    private pl.lokos.core.gui.profile.BadgeLegendMenu badgeLegend;
    public pl.lokos.core.quests.QuestService quests(){return quests;}
    private pl.lokos.core.journey.WorkshopService workshop;
    private pl.lokos.core.journey.CraftingOrdersService craftingOrders;
    private pl.lokos.core.journey.WorldCampaignService worldCampaign;
    private pl.lokos.core.journey.comet.CometService cometFinale;
    private pl.lokos.core.journey.LivingWorldGuide livingWorldGuide;
    private pl.lokos.core.journey.ExpeditionService expeditions;
    private pl.lokos.core.journey.SettlementService settlements;
    private pl.lokos.core.journey.events.SettlementEventService settlementEvents;
    private pl.lokos.core.items.EventWorkshopListener eventWorkshopItems;
    private pl.lokos.core.persistence.PersistenceCoordinator persistence;
    private final pl.lokos.core.persistence.PermanentBackupCadence permanentBackupCadence = new pl.lokos.core.persistence.PermanentBackupCadence();
    public pl.lokos.core.persistence.PersistenceCoordinator persistence(){return persistence;}
    private pl.lokos.core.network.wallet.NetworkWalletClient networkWalletClient;
    private pl.lokos.core.network.wallet.NetworkStaffSync networkStaffSync;
    private pl.lokos.core.network.wallet.NetworkWalletMirror networkWalletMirror;
    private SurvivalAdmission.Server survivalAdmission;
    private pl.lokos.core.network.wallet.ModeSessions networkModeSessions;
    private pl.lokos.core.network.wallet.WalletTopupAnnouncements walletAnnouncements;
    private pl.lokos.core.network.wallet.WalletDeposits walletDeposits;
    /** Paid a moment ago: they hear about a thank-you reward as soon as the payment is in the local database. */
    private final java.util.Set<java.util.UUID> freshPayers=java.util.concurrent.ConcurrentHashMap.newKeySet();

    public boolean sendNetworkWebsiteCode(org.bukkit.entity.Player player){
        if(sessionGate==null)return false;
        java.util.UUID id=player.getUniqueId();
        if(!sessionGate.authenticated(id)){
            return true;
        }else if(networkModeSessions==null){
            pl.lokos.core.helpers.Messages.error(player,"Logowanie WWW jest chwilowo niedostępne.");
        }else{
            networkModeSessions.websiteCode(player).whenComplete((code,error)->{
                if(!isEnabled())return;
                getServer().getScheduler().runTask(this,()->{
                    if(getServer().getPlayer(id)!=player||!sessionGate.authenticated(id))return;
                    if(error!=null){
                        pl.lokos.core.helpers.Messages.error(player,"Nie wydano kodu. Poczekaj 30 sekund i spróbuj ponownie.");
                    }else if(code==null){
                        pl.lokos.core.helpers.Messages.error(player,"Nie udało się potwierdzić Twojej sesji sieci.");
                    }else{
                        pl.lokos.core.web.WebLoginCard.lines(code.url(),code.code()).forEach(player::sendMessage);
                    }
                });
            });
        }
        return true;
    }

    private boolean lobbyTravelBlocked(java.util.UUID id){
        return combat!=null&&combat.tagged(id,System.currentTimeMillis())||staffChecks!=null&&staffChecks.restricted(id);
    }

    private pl.lokos.core.network.wallet.RawCoinsTracker rawCoins;
    /** 10 s of protection after entering Survival (actionbar with the pack's shield). */
    private pl.lokos.core.protection.EntryProtection entryProtection;

    private void registerNetworkBalance(){
        if(networkWalletClient!=null){
            commandModules.register(this,"portfel",new pl.lokos.core.commands.player.NetworkBalanceCommand(
                    this,sessionGate::authenticated,networkWalletClient::balance).withRawCoins(networkWalletClient::rawCoins));
        }
    }

    /** Every 30 s: the event plan to the Lobby, which shows it on the website (bottom of the home page). */
    private void publishEventFeed() {
        var network=networkWalletClient;
        if(network==null||!network.mode().equals("survival")||!persistentModulesReady||events==null||rotation==null)return;
        com.google.gson.JsonObject feed;
        try{feed=pl.lokos.core.events.EventFeedSnapshot.read(events,rotation,seasonEvents,System.currentTimeMillis());}
        catch(RuntimeException unavailable){return;}
        if(feed==null)return;
        long now=System.currentTimeMillis();
        feed=pl.lokos.core.events.EventFeedSnapshot.withExtras(feed,activityPlan(now),now);
        network.publishEventFeed(feed).exceptionally(error->false);
        postDailyPlan(feed,now);
    }

    /** Otchłań openings and the weekly rhythm (skup rotation, zone war, summary) next to the calendar events. */
    private java.util.List<pl.lokos.core.events.EventFeedSnapshot.Extra> activityPlan(long now){
        var out=new java.util.ArrayList<pl.lokos.core.events.EventFeedSnapshot.Extra>();
        var nether=netherAdmission;
        if(nether!=null){
            try{
                var clock=nether.view(java.time.Instant.ofEpochMilli(now)).clock();
                if(clock.open()&&clock.closesAt()!=null){
                    long end=clock.closesAt().toEpochMilli();
                    out.add(new pl.lokos.core.events.EventFeedSnapshot.Extra("otchlan:"+end,"otchlan","Otchłań otwarta",
                            "Portal do autorskiego Netheru działa: wyprawy, Smok Otchłani i nagrody. Wejście przez portal albo /otchlan.",now-60_000L,end,true));
                }else if(clock.nextOpensAt()!=null){
                    long start=clock.nextOpensAt().toEpochMilli();
                    var later=nether.view(clock.nextOpensAt().plusSeconds(60)).clock();
                    long end=later.open()&&later.closesAt()!=null?later.closesAt().toEpochMilli():start+3*3_600_000L;
                    out.add(new pl.lokos.core.events.EventFeedSnapshot.Extra("otchlan:"+start,"otchlan","Otwarcie Otchłani",
                            "Rusza autorski Nether: wyprawy, Smok Otchłani i rzadkie nagrody. Przygotuj ekwipunek!",start,end,false));
                }
            }catch(RuntimeException unavailable){/* schedule not loaded yet */}
        }
        for(var beat:pl.lokos.core.events.WeeklyCycle.Beat.values()){
            long length=switch(beat){
                case WAR->java.time.Duration.between(pl.lokos.core.events.WeeklyCycle.WAR_FROM,pl.lokos.core.events.WeeklyCycle.WAR_TO).toMillis();
                default->3_600_000L;
            };
            long start=beat.at(now).toInstant().toEpochMilli();
            if(start+length<=now)start=beat.at(now+7L*86_400_000L).toInstant().toEpochMilli();
            String type=switch(beat){case ORDERS->"skup";case WAR->"strefa";case SUMMARY->"podsumowanie";};
            String about=switch(beat){
                case ORDERS->"Nowe zamówienia tygodnia: lepsze ceny skupu drewna, budulca i plonów. Sprawdź u skupującego.";
                case WAR->"Wojna o Strefę: przez cały wieczór punkty strefy liczą się podwójnie (×2).";
                case SUMMARY->"Podsumowanie tygodnia: topki, najlepszy napad i rekordy — wyniki na Discordzie.";
            };
            out.add(new pl.lokos.core.events.EventFeedSnapshot.Extra("tydzien:"+beat.name().toLowerCase(java.util.Locale.ROOT)+":"+start,
                    type,beat.title,about,start,start+length,now>=start&&now<start+length));
        }
        long horizon=now+7L*86_400_000L;
        // Nights of contracts: one patron pays more for a few hours (the multiplier is fixed when a contract is taken).
        var questService=quests;
        if(questService!=null)for(var night:questService.nights()){
            if(night.ends()<=now||night.starts()>horizon||night.patron()==null)continue;
            String bonus=String.format(java.util.Locale.ROOT,"%.2f",night.multiplier()/100.0).replaceAll("0+$","").replaceAll("\\.$","").replace('.',',');
            out.add(new pl.lokos.core.events.EventFeedSnapshot.Extra("noc:"+night.id(),"noc","Noc zleceń: "+night.patron().title()+" ×"+bonus,
                    "Zlecenia u NPC "+night.patron().title()+" płacą ×"+bonus+". Przyjęte w tym czasie zachowują mnożnik do rozliczenia.",
                    night.starts(),night.ends(),now>=night.starts()&&now<night.ends()));
        }
        // Item for item at NPC Wymiana: the rotation that goes on and the next ones.
        out.addAll(pl.lokos.core.vouchers.ExchangeNotices.plan(now,horizon));
        // Buy-back rotations (every 2-3 days new demand) and their one-hour boosts.
        var period=pl.lokos.core.market.DemandRotation.period(now);
        for(int i=0;i<5&&period.start()<horizon;i++){
            if(period.start()>now)out.add(new pl.lokos.core.events.EventFeedSnapshot.Extra("rotacja:"+period.key(),"rotacja","Nowa rotacja skupu",
                    "Skupujący zmienia listę surowców i ceny. Sprawdź, co teraz opłaca się sprzedać.",period.start(),period.start()+3_600_000L,false));
            try{
                var boost=pl.lokos.core.market.DemandRotation.boostFor(period);
                if(boost!=null&&boost.end()>now&&boost.start()<horizon)
                    out.add(new pl.lokos.core.events.EventFeedSnapshot.Extra("boost:"+period.key(),"boost",
                            "Boost skupu: "+pl.lokos.core.market.MarketMaterialNames.name(boost.material())+" +"+boost.percent()+"%",
                            "Przez godzinę skupujący płaci więcej za ten surowiec (wspólna pula dla wszystkich graczy).",
                            boost.start(),boost.end(),boost.active(now)));
            }catch(RuntimeException unavailable){/* no boost in this rotation */}
            period=pl.lokos.core.market.DemandRotation.period(period.end()+1);
        }
        return out;
    }

    /** Once a day from 10:00: today's plan on Discord (the same list as the website). */
    private void postDailyPlan(com.google.gson.JsonObject feed,long now){
        var zone=pl.lokos.core.events.WeeklyCycle.ZONE;
        var local=java.time.Instant.ofEpochMilli(now).atZone(zone);
        if(local.getHour()<10)return;
        String day=local.toLocalDate().toString();
        var marker=getDataFolder().toPath().resolve("storage").resolve("discord-plan-day.txt");
        try{if(java.nio.file.Files.isRegularFile(marker)&&java.nio.file.Files.readString(marker).strip().equals(day))return;}
        catch(java.io.IOException unreadable){return;}
        var hours=java.time.format.DateTimeFormatter.ofPattern("HH:mm");
        var lines=new StringBuilder();
        for(var element:feed.getAsJsonArray("items")){
            var item=element.getAsJsonObject();
            long start=item.get("startsAt").getAsLong(),end=item.get("endsAt").getAsLong();
            boolean active=item.get("active").getAsBoolean();
            var startDay=java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate();
            if(!active&&!startDay.equals(local.toLocalDate()))continue;
            lines.append(active?"🟢 ":"• ").append(active?"trwa do "+pl.lokos.core.helpers.WarsawTime.at(end,now).replace(" o "," ")
                    :java.time.Instant.ofEpochMilli(start).atZone(zone).format(hours)+"–"+java.time.Instant.ofEpochMilli(end).atZone(zone).format(hours))
                    .append(" **").append(item.get("title").getAsString()).append("**\n");
            if(lines.length()>1800)break;
        }
        try{
            java.nio.file.Files.createDirectories(marker.getParent());
            java.nio.file.Files.writeString(marker,day);
        }catch(java.io.IOException unwritable){return;}
        if(lines.isEmpty())return;
        String title="📅 Plan dnia na Survivalu — "+local.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM",java.util.Locale.forLanguageTag("pl-PL")));
        publishDiscordGameEvent(title,lines+"\nPełny plan: www.rawcraft.pl · w grze /wydarzenia",0xFFB366);
    }

    private void publishDiscordGameEvent(String title, String description, int color) {
        var network = networkWalletClient;
        if (network == null) return;
        try {
            network.publishDiscordEvent(new pl.lokos.core.network.wallet.NetworkDiscordEvent(title, description, color))
                    .whenComplete((queued, failure) -> {
                        if (failure != null || !Boolean.TRUE.equals(queued)) {
                            getLogger().warning("Lobby nie przyjęło ogłoszenia wydarzenia Discord.");
                        }
                    });
        } catch (IllegalArgumentException invalid) {
            getLogger().warning("Nie wysłano niepoprawnego ogłoszenia wydarzenia Discord.");
        }
    }
    public io.papermc.paper.command.brigadier.BasicCommand protectionCommand(){return machineProtection==null?null:machineProtection.command();}
    private DatabaseManager database;
    private pl.lokos.core.votes.VoteRewards voteRewards;
    private ConnectionAdmissionGate admissionGate;
    private volatile boolean persistentModulesReady;
    private final pl.lokos.core.security.StartupReadiness startupReadiness=new pl.lokos.core.security.StartupReadiness();
    private boolean admissionAnnounced;
    private volatile boolean motdAcceptingPlayers;
    private pl.lokos.core.motd.ServerIconService serverIcon;
    private volatile String motdEventTitle="";
    private PlayerDataManager playerData;
    private pl.lokos.core.manager.IdleNotice idleNotice;
    private pl.lokos.core.quests.QuestTrophyService questTrophies;
    private PlayerRepository repository;
    private RankManager rankManager;
    private pl.lokos.core.premium.RankExpiryBar rankExpiryBar;
    private RankVisualManager rankVisuals;
    private pl.lokos.core.anticheat.DupeGuard dupeGuard;
    private RegionManager regionManager;
    private RegionTeleportManager regionTeleports;
    private pl.lokos.core.teleport.PlayerTeleportRequests teleportRequests;
    private PlayerStatusBar statusBar;
    private RegionBorderPreview borderPreview;
    private InventoryRegistry inventories;
    private BukkitTask autosaveTask;
    private ConfigRegistry configurations;
    private CoreConfig config;
    private pl.lokos.core.config.GeneralConfig generalConfig;
    private pl.lokos.core.lostfound.LostFoundService lostFound;
    private pl.lokos.core.events.contracts.EventContractService eventContracts;
    private ServiceRegistry services;
    private MonitoringService monitoring;
    private ConsoleLogControl consoleLogControl;
    private DiskSafetyMonitor diskSafetyMonitor;
    private pl.lokos.core.events.ResourcePackGuard resourcePackGuard;
    private pl.lokos.core.edition.EditionPlan editionPlan;
    private pl.lokos.core.edition.MaintenanceWindow maintenanceWindow;
    /** Planned beta start (BUILD phase only), polled from SQL; 0 when none. */
    private volatile long betaPlannedAt;
    private volatile pl.lokos.core.moderation.ModerationService lobbyModeration;
    private java.util.function.BooleanSupplier editionLauncher=()->false;
    private long editionWarned=Long.MAX_VALUE;
    public pl.lokos.core.edition.EditionPlan editionPlan(){return editionPlan;}
    public pl.lokos.core.edition.MaintenanceWindow maintenance(){return maintenanceWindow;}
    public void setEditionLauncher(java.util.function.BooleanSupplier launcher){editionLauncher=java.util.Objects.requireNonNull(launcher);}
    /**
     * A new edition closes the door with the whitelist (mode "Nowa edycja") before anybody is sent to the Lobby, and the
     * opening that follows the reset takes it off again. Only that one mode is ever switched off here: a whitelist an
     * administrator set for another reason is left alone.
     */
    public void editionWhitelist(boolean on){
        var service=whitelistService;
        if(service==null)return;
        var state=service.state();
        boolean ours=state.enabled()&&pl.lokos.core.whitelist.WhitelistMode.NOWA_EDYCJA.name().equals(state.mode());
        if(on==ours)return;
        if(!on&&!ours)return;
        (on?service.enable(pl.lokos.core.whitelist.WhitelistMode.NOWA_EDYCJA):service.disable()).whenComplete((done,error)->{
            if(error!=null)getLogger().warning("Edycja: whitelista ("+(on?"włączenie":"wyłączenie")+") nie zapisała się: "+error.getMessage());
            else getLogger().info("Edycja: whitelista "+(on?"włączona (Nowa edycja) — gracze wracają do Lobby.":"wyłączona — Survival otwarty."));
        });
    }
    /** Staff from pomocnik up (and operators) may enter during a technical break. */
    public boolean maintenanceStaff(org.bukkit.entity.Player player){
        return maintenanceStaff(player.getUniqueId(),player.isOp());
    }
    private boolean maintenanceStaff(java.util.UUID id,boolean operator){
        if(operator)return true;
        // Administration vouched for by the Lobby (owner, admin, OP there) a moment ago.
        var admission=survivalAdmission;
        if(admission!=null&&admission.vouchedStaff(id))return true;
        if(rankManager==null||!rankManager.ready())return false;
        var grant=rankManager.snapshot().grants().get(id);
        if(grant!=null&&grant.active(System.currentTimeMillis())
                &&java.util.Set.of("pomocnik","pomocnikplus").contains(grant.rank().strip().toLowerCase(java.util.Locale.ROOT)))return true;
        return pl.lokos.core.rankings.RankingEligibility.aboveHelper(rankManager.snapshot(),id,System.currentTimeMillis());
    }
    private net.kyori.adventure.text.Component maintenanceKick(){
        long now=System.currentTimeMillis();
        return new pl.lokos.core.edition.EditionAnnouncement(pl.lokos.core.edition.EditionAnnouncement.Kind.MAINTENANCE,0,
                maintenanceWindow==null?0:maintenanceWindow.until(),now).kick();
    }
    /** Planned start of the edition being prepared: the new-edition plan, the premiere date, then the beta date. */
    private long plannedEditionStart(long now,boolean build){
        var plan=editionPlan==null?null:editionPlan.state();
        if(plan!=null&&plan.stage()==pl.lokos.core.edition.EditionPlan.Stage.PLANNED&&plan.at()>now)return plan.at();
        var schedule=editionSchedule==null?null:editionSchedule.snapshot();
        if(schedule!=null&&schedule.openingAt()>now)return schedule.openingAt();
        return build&&betaPlannedAt>now?betaPlannedAt:0;
    }
    /** What the server list, the disconnect screen and the lobby say while the server is not simply open. */
    public pl.lokos.core.edition.EditionAnnouncement editionAnnouncement(){
        long now=System.currentTimeMillis();
        if(maintenanceWindow!=null&&maintenanceWindow.active(now))
            return new pl.lokos.core.edition.EditionAnnouncement(pl.lokos.core.edition.EditionAnnouncement.Kind.MAINTENANCE,0,maintenanceWindow.until(),now);
        var editions=editionService;
        if(editions==null)return null;
        if(editions.preparingNewEdition())
            return new pl.lokos.core.edition.EditionAnnouncement(pl.lokos.core.edition.EditionAnnouncement.Kind.PREPARING,0,plannedEditionStart(now,true),now);
        if(!editions.ready())return null;
        var snapshot=editions.snapshot();
        if(snapshot.phase()==pl.lokos.core.edition.EditionService.Phase.LIVE)return null;
        boolean beta=snapshot.phase()==pl.lokos.core.edition.EditionService.Phase.BETA;
        return new pl.lokos.core.edition.EditionAnnouncement(beta?pl.lokos.core.edition.EditionAnnouncement.Kind.BETA
                :pl.lokos.core.edition.EditionAnnouncement.Kind.PREPARING,snapshot.edition(),plannedEditionStart(now,!beta),now);
    }
    /** Admin / owner: no pass or mastery badges are shown for them. */
    private boolean topStaff(java.util.UUID id){
        if(rankManager==null||!rankManager.ready())return false;
        var rank=rankManager.snapshot().forPlayer(id);
        return rank!=null&&java.util.Set.of("wlasciciel","właściciel","owner","admin").contains(rank.name().toLowerCase(java.util.Locale.ROOT));
    }
    /** Disconnects everyone except staff; returns how many players left. */
    public int kickForMaintenance(){
        int count=0;
        for(var player:new java.util.ArrayList<>(Bukkit.getOnlinePlayers())){
            if(maintenanceStaff(player))continue;
            player.kick(maintenanceKick());
            count++;
        }
        return count;
    }
    private long autoOpened;
    /** Every 20 s: planned launch warnings and start, and the phase switch after an automatic reset. */
    private void editionAutomation(){
        long now=System.currentTimeMillis();
        // Planned opening (/lobby survival otwarcie): at that minute the server opens for everyone, no reset.
        var opening=editionSchedule==null?null:editionSchedule.snapshot();
        if(opening!=null&&opening.openingAt()>0&&now>=opening.openingAt()&&now-opening.openingAt()<5*60_000
                &&autoOpened!=opening.openingAt()&&editionService!=null&&editionService.ready()
                &&editionService.snapshot().phase()!=pl.lokos.core.edition.EditionService.Phase.LIVE
                &&(editionPlan==null||editionPlan.state()==null)){
            autoOpened=opening.openingAt();
            editionService.changePhase(pl.lokos.core.edition.EditionService.Phase.LIVE,"harmonogram").whenComplete((snapshot,error)->{
                if(error!=null)getLogger().severe("Edycja: nie otwarto Survivalu w zaplanowanym terminie: "+error.getMessage());
                else getLogger().info("Edycja: zaplanowane otwarcie — Survival jest otwarty dla wszystkich.");
            });
        }
        if(editionPlan==null)return;
        if(editionService!=null&&editionService.ready()&&editionPlan.applied(editionService.snapshot().edition())){
            var phase=editionPlan.pendingPhase();
            editionPlan.clear();
            if(phase!=null&&phase!=pl.lokos.core.edition.EditionService.Phase.BUILD)
                editionService.changePhase(phase,"harmonogram").whenComplete((snapshot,error)->{
                    if(error!=null)getLogger().severe("Edycja: reset wykonany, ale nie przełączono trybu na "+phase+": "+error.getMessage()+". Ustaw w Lobby: /lobby survival otworz");
                    else{
                        getLogger().info("Edycja: reset wykonany, tryb "+snapshot.phase().publicLabel()+".");
                        if(phase==pl.lokos.core.edition.EditionService.Phase.LIVE)editionWhitelist(false);
                    }
                });
            return;
        }
        long left=editionPlan.minutesLeft(now);
        if(left>0){
            // One warning per mark (10, 5, 1 min), with the real time left.
            for(long mark:new long[]{1,5,10})if(left<=mark){
                if(editionWarned>mark){
                    editionWarned=mark;
                    pl.lokos.core.helpers.ChatCard.everyone(player->true,player->pl.lokos.core.helpers.ChatCard.titled("Nowa edycja").icon(player,"[start]")
                            .line("Start za "+pl.lokos.core.helpers.ChatCard.VALUE+left+" min"+pl.lokos.core.helpers.ChatCard.TEXT+".")
                            .line("Serwer zrobi kopię, wyczyści postęp i uruchomi się ponownie."));
                }
                break;
            }
        }
        if(editionPlan.due(now)){
            editionWarned=Long.MAX_VALUE;
            getLogger().warning("Edycja: zaplanowany start nowej edycji ("+pl.lokos.core.edition.EditionPlan.format(editionPlan.state().at())+") — uruchamiam reset.");
            if(!editionLauncher.getAsBoolean()){
                editionPlan.failed("Core nie był gotowy do resetu (SQL/edycja)");
                getLogger().severe("Edycja: zaplanowany reset nie wystartował (SQL lub edycja niegotowe). Zaplanuj ponownie w Lobby: /lobby survival nowa-edycja DD.MM.RRRR GG:MM");
            }
        }
    }
    private RuntimeGovernor runtimeGovernor;
    private VersionManager versionManager;
    private pl.lokos.core.performance.MachineProtection machineProtection;
    private PerformanceDiagnosticSimulation performanceDiagnosticSimulation;
    private HotReloadService reloadService;
    private RankListener rankListener;
    private RankMenuFactory rankMenus;
    private volatile WhitelistService whitelistService;
    private CompletableFuture<Void> whitelistSqlReady=CompletableFuture.completedFuture(null);
    private ChatManager chatManager;
    private PrivateMessageManager privateMessages;
    private pl.lokos.core.teleport.TeleportRequestSwitch teleportSwitch;
    private StaffManager staffManager;
    private pl.lokos.core.rankings.TopAreaService topAreas;
    private InventoryAudit inventoryAudit;
    private SpecialItemService specialItems;
    private SpecialItemMenu specialItemMenu;
    private AntiCheatManager antiCheat;
    private pl.lokos.core.anticheat.FairPlayGuard fairPlay;
    private pl.lokos.core.anticheat.packet.PacketFlyEngine packetFlyEngine;
    private boolean packetBackendFailed;
    private CombatManager combat;
    private pl.lokos.core.moderation.StaffCheckService staffChecks;
    private BossBarHub bossBars;
    private pl.lokos.core.manager.EventCalendarHud calendarHud;
    private pl.lokos.core.notifications.SupportSpotlight supportSpotlight;
    private EventManager events;
    private pl.lokos.core.chat.ChatMentionListener mentionListener;
    private EventRotation rotation;
    private EventManager seasonEvents;
    private CrateManager crates;
    private pl.lokos.core.crates.CrateBattles crateBattles;
    private CraftingManager crafting;
    private BorderManager border;
    private pl.lokos.core.combat.GlideDamageGuard glideDamage;
    private PlotsManager plots;
    private EconomyManager economy;
    private pl.lokos.core.pass.BattlePassService battlePass;
    /** Shared SQL key ledger for events, Premium and the /odbierz GUI. */
    private pl.lokos.core.rewards.KeyInbox inbox;
    private AbyssManager abyss;
    private NetherAdmissionController netherAdmission;
    private AbyssHologramService abyssHolograms;
    private pl.lokos.core.backup.DeathRemainsService deathRemains;
    /** Items dropped at a death lie in the head; any player can take them one by one. */
    private pl.lokos.core.backup.DeathLootService deathLoot;
    /** Items of a death without a head, collected by their owner at spawn. */
    private pl.lokos.core.backup.DeathPickupService deathPickups;
    private AbyssReactorManager abyssReactors;
    private AbyssGui abyssGui;
    private AbyssGuideGui abyssGuideGui;
    private pl.lokos.core.manager.SidebarPanel.Settings sidebarConfig;
    private CommandCatalog commandModules;
    private pl.lokos.core.build.BuildTools buildTools;
    private pl.lokos.core.edition.EditionService editionService;
    private pl.lokos.core.edition.BetaProgramRepository betaProgram;
    private pl.lokos.core.edition.EditionScheduleService editionSchedule;
    private ModeSessionGate sessionGate;
    private pl.lokos.core.events.EventResourcePack eventResourcePack;
    private WorldTelemetry worldTelemetry;
    private pl.lokos.core.border.ExplorationService exploration;
    private pl.lokos.core.border.WorldAtlasService worldAtlas;
    private pl.lokos.core.border.BorderMapMenu borderMapMenu;
    private pl.lokos.core.border.NpcMapBoard npcMapBoard;
    private pl.lokos.core.gui.CoreGuiOpenAnimation guiOpenAnimation;
    private pl.lokos.core.region.CushionSeats cushionSeats;
    public pl.lokos.core.border.ExplorationService exploration(){return exploration;}
    public PlotsManager plots(){return plots;}
    public NpcService npcService(){return npcService;}
    public AbyssManager abyssManager(){return abyss;}
    public pl.lokos.core.events.EventResourcePack eventResourcePack(){return eventResourcePack;}
    public DatabaseManager database(){return database;}
    public pl.lokos.core.border.WorldAtlasService worldAtlas(){return worldAtlas;}
    public void setBorderMapMenu(pl.lokos.core.border.BorderMapMenu menu){borderMapMenu=menu;}
    private pl.lokos.core.database.PlayerCareerStats playerCareer;
    private pl.lokos.core.skins.PlayerCosmetics cosmetics;
    private CompletableFuture<Void> cosmeticsReady=CompletableFuture.completedFuture(null);
    private NpcService npcService;
    private pl.lokos.core.ghast.GhastService ghasts;
    private pl.lokos.core.gui.plots.PlotReactorMenu plotReactorMenu;
    private MarketService marketService;
    private pl.lokos.core.market.MarketOrdersService marketOrders;
    private pl.lokos.core.gui.market.MarketOrdersMenu marketOrdersMenu;
    private pl.lokos.core.market.BuildingShopService buildingShop;
    private pl.lokos.core.gui.market.BuildingShopMenu buildingShopMenu;
    private pl.lokos.core.events.WeeklyCycleService weeklyCycle;
    private pl.lokos.core.events.EventsHubMenu eventHubMenu;
    private pl.lokos.core.gui.guide.HelpMenu helpMenu;
    private pl.lokos.core.rtp.RtpTransferService rtpTransferService;
    private pl.lokos.core.production.SpawnerService spawnerService;
    private pl.lokos.core.production.RawStoneService rawStoneService;
    private pl.lokos.core.production.DeviceModels deviceModels;
    private pl.lokos.core.production.IndustryService industryService;
    private pl.lokos.core.crates.KeyRain keyRain;
    private pl.lokos.core.onboarding.StarterKitService starterKits;
    private pl.lokos.core.market.CoinflipService coinflipService;
    private pl.lokos.core.market.BankSafeService bankSafe;
    private NpcShop npcShop;
    private pl.lokos.core.homes.HomeService homes;
    private NotificationService notifications;
    private pl.lokos.core.mailbox.MailboxService mailbox;
    private pl.lokos.core.mailbox.MailboxMenu mailboxMenu;
    private pl.lokos.core.pass.InboxReminders mailboxReminders;
    private pl.lokos.core.auth.DiscordRewardNoticeService discordRewardNotices;
    private volatile boolean craftingRecipesReady;
    private SkinService skinService;
    private pl.lokos.core.security.ClientPacketGuard packetGuard;
    private WhitelistCommand pendingWhitelistCommand;
    private WhitelistMenu pendingWhitelistMenu;

    /** Install protected sites only after the dedicated world has been created.
     * SQL region writes finish BEFORE admitting players, including upgrades
     * from the previous all-Nether Pieklo region.
     */
    /** Known Abyss-only region identity mismatch, never a generic SQL outage. */
    private static final class AbyssRegionConflictException extends IllegalStateException {
        private AbyssRegionConflictException(String message){super(message);}
    }
    private CompletableFuture<Void> installAbyssRegions(){
        if(abyss==null||!abyss.enabled())return CompletableFuture.completedFuture(null);
        org.bukkit.Location altar=abyss.altarLocation();
        if(altar==null)return CompletableFuture.failedFuture(
                new IllegalStateException("Nie wyznaczono położenia ołtarza."));
        var definitions=AbyssRegions.create(altar.getWorld().getUID(),
                abyss.config().netherBorder(),abyss.config().netherSeed(),altar.getBlockY());
        org.bukkit.World abyssWorld=altar.getWorld();
        java.util.Set<String> recovered=new java.util.HashSet<>();
        return regionManager.start().thenCompose(ready->{
            // The Abyss Nether was generated again (its folder was lost): regions still pointing to the old world,
            // which no longer exists, move to the new world with their flags (RegionManager.rebindWorld).
            java.util.Set<java.util.UUID> lost=new java.util.LinkedHashSet<>();
            for(var definition:definitions){
                var existing=regionManager.index().byName(definition.name());
                if(existing!=null&&!existing.world().equals(definition.world())&&Bukkit.getWorld(existing.world())==null){
                    lost.add(existing.world());recovered.add(definition.name());
                }
            }
            CompletableFuture<Void> moved=CompletableFuture.completedFuture(null);
            for(java.util.UUID old:lost)moved=moved.thenCompose(v->regionManager.rebindWorld(old,abyssWorld,"Core: nowy świat Otchłani")
                    .thenRun(()->getLogger().info("Otchłań: regiony starego świata "+old+" przeniesiono do "+abyssWorld.getName()+".")));
            // Their bounds follow the new world's layout too.
            for(var definition:definitions){
                moved=moved.thenCompose(v->{
                    var existing=regionManager.index().byName(definition.name());
                    if(existing==null||!recovered.contains(definition.name())&&!(existing.parent()!=null&&recovered.contains(existing.parent())))
                        return CompletableFuture.completedFuture(null);
                    if(existing.minX()==definition.minX()&&existing.maxX()==definition.maxX()&&existing.minZ()==definition.minZ()
                            &&existing.maxZ()==definition.maxZ()&&java.util.Objects.equals(existing.parent(),definition.parent()))
                        return CompletableFuture.completedFuture(null);
                    return regionManager.reshape(definition);
                });
            }
            return moved;
        }).thenCompose(ready->{
            // Full preflight BEFORE any region write. The previous fallback
            // removed an unexpected parent region, cascading to its children.
            // Preserve all existing definitions; never auto-rebind UUIDs here.
            for(var definition:definitions){
                var existing=regionManager.index().byName(definition.name());
                if(existing==null)continue;
                if(!existing.world().equals(definition.world())
                        ||existing.minX()!=definition.minX()
                        ||existing.maxX()!=definition.maxX()
                        ||existing.minZ()!=definition.minZ()
                        ||existing.maxZ()!=definition.maxZ()
                        ||!java.util.Objects.equals(existing.parent(),definition.parent())){
                    return CompletableFuture.failedFuture(new AbyssRegionConflictException(
                            "Region "+definition.name()+" nie pasuje do świata "
                            +definition.world()+" lub geometrii aktualnej Otchłani. "
                            +"Zachowano jego UUID, granice, flagi i wszystkie regiony podrzędne. "
                            +"Wymagany audyt i ręczna migracja po backupie."));
                }
            }
            CompletableFuture<Void> created=CompletableFuture.completedFuture(null);
            for(var definition:definitions){
                created=created.thenCompose(done->{
                    // Staff-customized flags and existing region definitions
                    // remain untouched, including historical mining restrictions.
                    if(regionManager.index().byName(definition.name())!=null)
                        return CompletableFuture.completedFuture(null);
                    return regionManager.create(definition);
                });
            }
            return created;
        });
    }

    private Decision survivalAdmissionFor(java.util.UUID id,String name,boolean listed){
        if(!isEnabled())return Decision.UNAVAILABLE;
        try{
            return getServer().getScheduler().callSyncMethod(this,()->{
                if(admissionGate==null||!admissionGate.admitting()||whitelistService==null
                        ||editionService==null||!editionService.ready())return Decision.UNAVAILABLE;
                var offline=getServer().getOfflinePlayer(id);
                boolean operator=offline.isOp();
                if(maintenanceWindow!=null&&maintenanceWindow.active(System.currentTimeMillis())&&!maintenanceStaff(id,operator))
                    return Decision.MAINTENANCE;
                if(!listed&&!whitelistService.allowed(name,id)||getServer().hasWhitelist()&&!operator&&!offline.isWhitelisted())
                    return Decision.WHITELIST;
                // "listed" comes from the Lobby: the player is on the list or is administration (owner, admin, OP).
                return listed||editionService.canJoin(id,operator,name)?Decision.ALLOWED:Decision.EDITION;
            }).get(1,java.util.concurrent.TimeUnit.SECONDS);
        }catch(InterruptedException stopped){
            Thread.currentThread().interrupt();
        }catch(java.util.concurrent.ExecutionException|java.util.concurrent.TimeoutException|org.bukkit.plugin.IllegalPluginAccessException unavailable){
            return Decision.UNAVAILABLE;
        }
        return Decision.UNAVAILABLE;
    }

    /** Phase, edition and plans, the same for the Lobby (/wl survival) and for /wl here. */
    private SurvivalAdmission.Timeline survivalTimeline(){
        var phase=editionService.snapshot();
        var plannedEdition=editionPlan==null?null:editionPlan.state();
        long resetAt=plannedEdition!=null&&plannedEdition.stage()==pl.lokos.core.edition.EditionPlan.Stage.PLANNED?plannedEdition.at():0;
        return new SurvivalAdmission.Timeline(editionSchedule.snapshot().openingAt(),
                maintenanceWindow==null?0:maintenanceWindow.until(),phase.phase().name(),phase.edition(),resetAt);
    }

    /** /wl budowa, beta, otworz, otwarcie, nowa-edycja, przerwa, tester: the very handlers the Lobby reaches. */
    private pl.lokos.core.network.ModeControl.Backend localModeBackend(){
        if(editionService==null||!editionService.ready()||editionSchedule==null)return null;
        return pl.lokos.core.network.ModeControl.local(this::survivalTimeline,()->{
                    var status=lobbyModeStatus;
                    return status.state()==Decision.UNAVAILABLE&&admissionGate!=null&&admissionGate.admitting()
                            ?new SurvivalAdmission.Status(Decision.ALLOWED,getServer().getOnlinePlayers().size()):status;
                },
                request->editionService.changePhase(pl.lokos.core.edition.EditionService.Phase.valueOf(request.phase()),request.actor()),
                request->editionSchedule.set(request.at(),request.actor()),
                this::lobbyControl);
    }

    /**
     * Management sent from the Lobby (/lobby survival): plan or cancel a new edition, start or end a technical
     * break, grant or take beta access. Runs on the server thread; the answer is shown to the admin in the Lobby.
     */
    private java.util.concurrent.CompletableFuture<SurvivalAdmission.Outcome> lobbyControl(SurvivalAdmission.Control request){
        var result=new java.util.concurrent.CompletableFuture<SurvivalAdmission.Outcome>();
        if(!isEnabled()){result.complete(new SurvivalAdmission.Outcome(false,"Survival się wyłącza."));return result;}
        getServer().getScheduler().runTask(this,()->{
            long now=System.currentTimeMillis();
            try{
                switch(request.action()){
                    case PLAN_EDITION -> {
                        if(editionPlan==null){result.complete(new SurvivalAdmission.Outcome(false,"Planowanie edycji nie jest gotowe."));return;}
                        if(request.at()==0){
                            editionPlan.clear();
                            if(editionSchedule!=null)editionSchedule.set(0,request.actor());
                            getLogger().info("Edycja: "+request.actor()+" anulował zaplanowaną nową edycję (Lobby).");
                            result.complete(new SurvivalAdmission.Outcome(true,"Anulowano zaplanowaną nową edycję."));
                            return;
                        }
                        if(request.at()<now+60_000){
                            result.complete(new SurvivalAdmission.Outcome(false,"Termin musi być co najmniej minutę w przyszłości."));return;
                        }
                        editionPlan.plan(request.at(),request.actor());
                        if(editionSchedule!=null)editionSchedule.set(request.at(),request.actor());
                        editionWarned=Long.MAX_VALUE;
                        getLogger().warning("Edycja: "+request.actor()+" zaplanował nową edycję na "
                                +pl.lokos.core.edition.EditionPlan.format(request.at())+" (Lobby).");
                        result.complete(new SurvivalAdmission.Outcome(true,"Nowa edycja zaplanowana na "
                                +pl.lokos.core.edition.EditionPlan.format(request.at())
                                +". O tej godzinie Survival zrobi kopię, wyczyści postęp, uruchomi się ponownie i otworzy dla wszystkich."));
                    }
                    case MAINTENANCE -> {
                        if(maintenanceWindow==null){result.complete(new SurvivalAdmission.Outcome(false,"Przerwy techniczne nie są gotowe."));return;}
                        if(request.at()==0){
                            maintenanceWindow.clear();
                            result.complete(new SurvivalAdmission.Outcome(true,"Przerwa techniczna zakończona. Survival przyjmuje graczy."));
                            return;
                        }
                        if(request.at()<=now){result.complete(new SurvivalAdmission.Outcome(false,"Koniec przerwy musi być w przyszłości."));return;}
                        maintenanceWindow.set(request.at(),request.actor());
                        int kicked=kickForMaintenance();
                        result.complete(new SurvivalAdmission.Outcome(true,"Przerwa techniczna do "+maintenanceWindow.untilText()
                                +". Wchodzi tylko administracja; przeniesiono graczy do Lobby: "+kicked+"."));
                    }
                    case TESTER_ADD, TESTER_REMOVE -> {
                        boolean grant=request.action()==SurvivalAdmission.Action.TESTER_ADD;
                        if(editionService==null||!editionService.ready()){
                            result.complete(new SurvivalAdmission.Outcome(false,"Edycja nie jest gotowa."));return;
                        }
                        java.util.concurrent.CompletableFuture<java.util.UUID> target;
                        try{target=java.util.concurrent.CompletableFuture.completedFuture(java.util.UUID.fromString(request.player()));}
                        catch(IllegalArgumentException nick){
                            target=repository==null?java.util.concurrent.CompletableFuture.completedFuture(null):repository.uuidByName(request.player());
                        }
                        target.thenCompose(uuid->uuid==null
                                        ?java.util.concurrent.CompletableFuture.completedFuture(new SurvivalAdmission.Outcome(false,
                                                "Gracz "+request.player()+" nie był jeszcze na Survivalu. Niech wejdzie raz albo podaj UUID."))
                                        :editionService.tester(uuid,grant,request.actor()).thenApply(saved->Boolean.TRUE.equals(saved)
                                                ?new SurvivalAdmission.Outcome(true,(grant?"Przyznano":"Odebrano")+" dostęp do beta-testów: "+request.player()+".")
                                                :new SurvivalAdmission.Outcome(false,"Nie zapisano dostępu testera.")))
                                .whenComplete((outcome,error)->result.complete(error==null?outcome
                                        :new SurvivalAdmission.Outcome(false,"Nie zapisano dostępu testera.")));
                    }
                }
            }catch(java.io.IOException failure){
                result.complete(new SurvivalAdmission.Outcome(false,"Nie zapisano: "+failure.getMessage()));
            }catch(RuntimeException failure){
                result.complete(new SurvivalAdmission.Outcome(false,"Survival odrzucił polecenie: "+failure.getMessage()));
            }
        });
        return result;
    }

    private volatile SurvivalAdmission.Status lobbyModeStatus=SurvivalAdmission.Status.OFFLINE;

    private void refreshLobbyModeStatus(){
        if(admissionGate==null||!admissionGate.admitting()||editionService==null
                ||!editionService.ready()||whitelistService==null){
            lobbyModeStatus=SurvivalAdmission.Status.OFFLINE;
            return;
        }
        Decision state=maintenanceWindow!=null&&maintenanceWindow.active(System.currentTimeMillis())?Decision.MAINTENANCE
                :whitelistService.state().enabled()||getServer().hasWhitelist()?Decision.WHITELIST
                :editionService.snapshot().phase()!=pl.lokos.core.edition.EditionService.Phase.LIVE?Decision.EDITION
                :Decision.ALLOWED;
        lobbyModeStatus=new SurvivalAdmission.Status(state,getServer().getOnlinePlayers().size());
    }

    private void phase(int number,String message){
        getLogger().info(String.format(java.util.Locale.ROOT,"[START %02d/07] %s",number,message));
    }

    private void configureStartupGuard(){
        phase(1,"Włączanie zabezpieczenia wejścia i kontroli środowiska");
        // Always register this first. A broken Core startup must NOT allow players to log in.
        admissionGate = new ConnectionAdmissionGate(
                () -> persistentModulesReady && craftingRecipesReady
                        && rankManager!=null&&rankManager.ready()
                        && (regionManager==null||regionManager.ready())
                        && border!=null&&(!border.config().enabled()||border.ready()),
                () -> sessionGate != null && sessionGate.ready(), getLogger());
        getServer().getPluginManager().registerEvents(admissionGate, this);
        pl.lokos.core.security.CoreStartupJarAudit.warn(
                getDataFolder().toPath().getParent(),getLogger());
        for(org.bukkit.World world:Bukkit.getWorlds())
            world.setGameRule(org.bukkit.GameRules.LOCATOR_BAR,false);
        pl.lokos.core.crafting.CraftingHealth.check(this);
        pl.lokos.core.crafting.CraftingHealth.watch(this);
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener(){
            @org.bukkit.event.EventHandler
            public void world(org.bukkit.event.world.WorldLoadEvent event){
                event.getWorld().setGameRule(org.bukkit.GameRules.LOCATOR_BAR,false);
                pl.lokos.core.crafting.CraftingHealth.fix(CorePlugin.this,event.getWorld());
            }
        },this);
        for(var player:Bukkit.getOnlinePlayers())
            player.kickPlayer(ConnectionAdmissionGate.refusal());
    }

    private java.util.List<String> startupReport(){
        var lines=new java.util.ArrayList<String>();
        lines.add("Core "+getPluginMeta().getVersion()+" | "+startupReadiness.seconds()+" s | "+admissionGate.blockedReason());
        var pending=startupReadiness.pending();lines.add("Oczekujące etapy: "+(pending.isEmpty()?"brak":String.join("; ",pending)));
        lines.add("Dane="+persistentModulesReady+", receptury="+craftingRecipesReady
                +", rangi="+(rankManager!=null&&rankManager.ready())+", regiony="+(regionManager!=null&&regionManager.ready())
                +", granica="+(border!=null&&(!border.config().enabled()||border.ready())));
        if(abyss!=null)lines.add("Nether: "+abyss.preparationStatus());
        return java.util.List.copyOf(lines);
    }

    private void importLegacyDataFolder(Path target) throws IOException {
        Path legacy=target.resolveSibling("RawCore");
        if(!Files.isDirectory(legacy,LinkOption.NOFOLLOW_LINKS)
                ||Files.isSymbolicLink(legacy))return;
        Files.createDirectories(target);

        copyLegacyIfMissing(legacy,target,"DataBase.json","DataBase.json");
        copyLegacyIfMissing(legacy,target,"MySql.json","DataBase.json");
        copyLegacyIfMissing(legacy,target,"Config.json","Config.json");
    }

    private static void copyLegacyIfMissing(Path sourceRoot,Path targetRoot,
                                            String sourceName,String targetName)throws IOException{
        Path target=targetRoot.resolve(targetName);
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))return;
        Path source=sourceRoot.resolve(sourceName);
        if(Files.notExists(source,LinkOption.NOFOLLOW_LINKS))return;
        if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(source))
            throw new IOException("Niebezpieczny stary plik konfiguracji: "+source);
        Path tmp=Files.createTempFile(targetRoot,".core-import-",".tmp");
        try{
            Files.copy(source,tmp,StandardCopyOption.REPLACE_EXISTING);
            try{Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException unavailable){Files.move(tmp,target);}
        }finally{Files.deleteIfExists(tmp);}
    }

    private boolean loadBootstrapConfiguration(){
        phase(2,"Wczytywanie minimalnej konfiguracji Core");
        try{
            Path dataRoot=getDataFolder().toPath();
            importLegacyDataFolder(dataRoot);
            pl.lokos.core.config.BootstrapConfigFiles.promote(
                    dataRoot,"MySql.json","DataBase.json");
            pl.lokos.core.config.BootstrapConfigFiles.promote(
                    dataRoot,"DiscordAuth.json","Discord.json");
            JsonConfigManager rootConfig=new JsonConfigManager(dataRoot);
            generalConfig=rootConfig.load("Config.json",pl.lokos.core.config.GeneralConfig.class,
                    pl.lokos.core.config.GeneralConfig::new,
                    pl.lokos.core.config.GeneralConfig::validate,
                     json -> pl.lokos.core.config.LegacyYamlConfigMigration.apply(dataRoot,json));
            pl.lokos.core.config.GeneralConfig.install(generalConfig);

            // Paleta, MOTD, sidebar i teksty komend są od tej wersji stałymi kodu.
            configurations=new ConfigRegistry(dataRoot);
            configurations.loadAll();
            commandModules=configurations.commands();
            // Run before the asynchronous SQL/Flyway bootstrap: a missing
            // command must fail cleanly without tearing down live DB workers.
            commandModules.requireKnown("mailbox","tpa", "akceptuje", "zlecenie", "discord", "nagroda", "itemshop", "pieniadze", "powiadomienia", "walka", "premium", "odbierz", "karnet", "karnetadmin", "afk", "dzialka", "buduj", "pomocnik", "przyznaje", "backup", "rtp", "otchlan", "topki", "market", "wystaw", "coinflip", "skarbonka", "bank", "mapa", "kod", "przedmioty", "pomoc", "profil", "npc", "whitelist", "napad", "wyscig", "strefa");
            sidebarConfig=new pl.lokos.core.manager.SidebarPanel.Settings();
            config=configurations.core();
            return true;
        }catch(IOException|RuntimeException error){
            getLogger().severe("Nie można załadować konfiguracji Core: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
    }

    private pl.lokos.core.network.TransferService transfers;
    public pl.lokos.core.network.TransferService transfers(){return transfers;}
    private pl.lokos.core.holograms.HologramService holograms;
    private pl.lokos.core.vouchers.VoucherRepository voucherRepository;
    private pl.lokos.core.vouchers.VoucherService voucherService;
    private pl.lokos.core.pass.RewardsInboxMenu rewardsInboxMenu;
    private pl.lokos.core.cosmetics.CosmeticService cosmeticService;
    private pl.lokos.core.cosmetics.CosmeticPreview cosmeticPreview;
    private final pl.lokos.core.motd.TemporaryMotd temporaryMotd=new pl.lokos.core.motd.TemporaryMotd();
    public pl.lokos.core.motd.TemporaryMotd temporaryMotd(){return temporaryMotd;}
    private void startRuntimePresentation(){
        serverIcon=new pl.lokos.core.motd.ServerIconService(this);
        serverIcon.start();
        consoleLogControl=new ConsoleLogControl(this);
        runtimeGovernor=new RuntimeGovernor(this);
        runtimeGovernor.setConsoleLog(consoleLogControl);
        runtimeGovernor.start();
        versionManager=new VersionManager(this);
        getServer().getPluginManager().registerEvents(
                new pl.lokos.core.security.VisualKickListener(),this);
        diskSafetyMonitor=new DiskSafetyMonitor(this);
        diskSafetyMonitor.start();
        try{
            editionPlan=new pl.lokos.core.edition.EditionPlan(pl.lokos.core.config.CoreFileLayout.internal(getDataFolder().toPath(),"edition-plan.json"));
            maintenanceWindow=new pl.lokos.core.edition.MaintenanceWindow(pl.lokos.core.config.CoreFileLayout.internal(getDataFolder().toPath(),"maintenance-window.json"));
        }catch(java.io.IOException failure){
            getLogger().severe("Plan edycji i przerwy technicznej niedostępne: "+failure.getMessage());
        }
        if(editionPlan!=null){
            var plan=editionPlan.state();
            if(plan!=null&&plan.stage()==pl.lokos.core.edition.EditionPlan.Stage.FAILED)
                getLogger().severe("Edycja: automatyczny reset z "+pl.lokos.core.edition.EditionPlan.format(plan.at())+" nie został wykonany ("+plan.reason()+"). Dane są bez zmian; zaplanuj ponownie w Lobby: /lobby survival nowa-edycja DD.MM.RRRR GG:MM");
            getServer().getScheduler().runTaskTimer(this,this::editionAutomation,400L,400L);
        }
        try{
            var worldAudit=new pl.lokos.core.diagnostics.WorldIdentityAudit(this);
            getServer().getPluginManager().registerEvents(worldAudit,this);
            worldAudit.start();
        }catch(java.io.IOException|RuntimeException failure){
            getLogger().warning("Audyt światów niedostępny: "+failure.getMessage());
        }
        var antiXray=pl.lokos.core.diagnostics.AntiXrayCheck.read(java.nio.file.Path.of("").toAbsolutePath());
        if(antiXray.enabled()&&antiXray.engineMode()>=2)getLogger().info(pl.lokos.core.diagnostics.AntiXrayCheck.advice(antiXray));
        else getLogger().warning(pl.lokos.core.diagnostics.AntiXrayCheck.advice(antiXray));
        performanceDiagnosticSimulation=new PerformanceDiagnosticSimulation(
                this,runtimeGovernor,consoleLogControl);
        ServerListMotd motdListener=new ServerListMotd(this,()->motdAcceptingPlayers,
                ()->whitelistService!=null&&whitelistService.state().enabled()
                        ||maintenanceWindow!=null&&maintenanceWindow.active(System.currentTimeMillis()),
                runtimeGovernor::snapshot,versionManager::motdVersionLabel);
        motdListener.setTemporaryMotd(temporaryMotd);
        motdListener.setServerIcon(serverIcon::icon);
        motdListener.setEditionPreparing(()->editionService!=null&&editionService.preparingNewEdition());
        pl.lokos.core.edition.EditionAnnouncement.setSource(this::editionAnnouncement);
        motdListener.setEventTitle(()->{
            var phase=editionService==null||!editionService.ready()?null:
                    editionService.snapshot().phase();
            return phase!=null&&phase!=pl.lokos.core.edition.EditionService.Phase.LIVE?
                    phase.publicLabel():motdEventTitle;
        });
        motdListener.setVerifiedMaximumProtocol(versionManager::verifiedMaximumProtocol);
        motdListener.setSeasonType(()->seasonEvents==null?null:seasonEvents.active());
        getServer().getPluginManager().registerEvents(motdListener,this);
        getServer().getScheduler().runTaskTimer(this,()->{
            if(events==null){motdEventTitle="";return;}
            var active=events.state().active(System.currentTimeMillis());
            var seasonal=seasonEvents==null?null:seasonEvents.active();
            motdEventTitle=seasonal!=null?seasonal.title()+(active==null?"":" • "+active.title()):active==null?"":active.title();
        },20L,40L);
        getServer().getScheduler().runTaskTimer(this,()->{
            motdAcceptingPlayers=admissionGate.admitting();
            if(motdAcceptingPlayers){
                if(!admissionAnnounced){admissionAnnounced=true;getLogger().info("[CORE READY] SQL, Discord, regiony, receptury i granica gotowe. Wejście OTWARTE.");}
            }else{
                admissionAnnounced=false;
                // Discord role sync usually needs 20-40 s after a restart; report only a start that is really stuck.
                if(startupReadiness.seconds()>=60&&startupReadiness.seconds()%30<2)
                    for(String line:startupReport())getLogger().warning("[START BLOCK] "+line);
            }
        },20L,40L);
    }

    private boolean initializeCoreServices(){
        phase(3,"Łączenie z SQL, inicjalizacja Flyway i serwisów");
        inventories=new InventoryRegistry();
        services=new ServiceRegistry();
        try{
            PluginServiceFactory.Core core=PluginServiceFactory.create(
                    this,configurations,config,services,commandModules);
            database=core.database();
            repository=core.players();
            playerData=core.playerData();
            rankManager=core.ranks();
            // Rank names in menus come from the same prefixes as the nick and chat.
            {var ranksForNames=rankManager;pl.lokos.core.premium.PremiumTier.prefixes(name->{
                var snap=ranksForNames==null?null:ranksForNames.snapshot();var rank=snap==null||snap.ranks()==null?null:snap.ranks().get(name);
                return rank==null?null:rank.prefix();});}
            commandModules.attachRanks(rankManager);
            rankVisuals=core.tab();
            regionManager=core.regions();
            regionTeleports=core.teleports();
        }catch(RuntimeException error){
            getLogger().severe("Nie udało się utworzyć serwisów: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        if(database==null){
            getLogger().severe("Core wymaga SQL: Paper pozostaje włączony, lecz gracze nie dołączą.");
            admissionGate.failStartup();
            return false;
        }
        admissionGate.attach(database);
        editionService=new pl.lokos.core.edition.EditionService(this,database,rankManager);
        editionService.setWhitelist(name->whitelistService!=null
                &&whitelistService.state().players().contains(name.toLowerCase(java.util.Locale.ROOT)));
        betaProgram=new pl.lokos.core.edition.BetaProgramRepository(database);
        // The technical break and the new-edition plan are saved in MySQL too (the files stay for the start-up).
        if(maintenanceWindow!=null)maintenanceWindow.attachSql(database,text->getLogger().warning(text));
        if(editionPlan!=null)editionPlan.attachSql(database,text->getLogger().warning(text));
        editionSchedule=new pl.lokos.core.edition.EditionScheduleService(database);
        editionSchedule.load().exceptionally(error->{
            getLogger().warning("Nie pobrano harmonogramu edycji — komunikat premiery pominięty.");
            return null;
        });
        getServer().getPluginManager().registerEvents(editionService,this);
        try{persistence=new pl.lokos.core.persistence.PersistenceCoordinator(getDataFolder().toPath(),database);}
        catch(IOException error){getLogger().severe("Nie można otworzyć kopii: "+error.getMessage());admissionGate.failStartup();return false;}
        // Only consult Bukkit's online-player collection on the primary thread.
        // Disk mirroring and snapshots remain fully asynchronous; closing Core still forces a final backup.
        getServer().getScheduler().runTaskTimer(this,()->{
            if(!persistentModulesReady || persistence==null)return;
            long now=System.currentTimeMillis();
            if(!permanentBackupCadence.begin(now,!getServer().getOnlinePlayers().isEmpty()))return;
            pl.lokos.core.persistence.PersistenceCoordinator.mirror(getDataFolder().toPath(),database)
                .thenCompose(v->persistence.backup())
                .whenComplete((name,error)->{
                    permanentBackupCadence.complete(System.currentTimeMillis(),error==null);
                    if(error!=null)getLogger().log(java.util.logging.Level.SEVERE,"Nie zapisano kopii poza SQL.",error);
                });
        },1200L,6000L);
        editionService.start();
        // Restart-safe scheduled beta transition: SQL decisions and tester grants
        // are committed before switching admission from BUILD to BETA.
        java.util.concurrent.atomic.AtomicBoolean betaLaunchRunning=
                new java.util.concurrent.atomic.AtomicBoolean();
        getServer().getScheduler().runTaskTimer(this,()->{
            if(editionService!=null&&editionService.ready()&&editionService.snapshot().phase()!=
                    pl.lokos.core.edition.EditionService.Phase.BUILD)betaPlannedAt=0;
            if(editionService==null||!editionService.ready()||betaProgram==null
                    ||editionService.snapshot().phase()!=
                    pl.lokos.core.edition.EditionService.Phase.BUILD
                    ||!betaLaunchRunning.compareAndSet(false,true))return;
            int edition=editionService.snapshot().edition();
            betaProgram.schedule(edition).thenCompose(schedule->{
                betaPlannedAt=schedule.appliedAt()==0?schedule.plannedAt():0;
                if(schedule.plannedAt()<=0||schedule.appliedAt()!=0||
                        System.currentTimeMillis()<schedule.plannedAt())
                    return java.util.concurrent.CompletableFuture
                            .<pl.lokos.core.edition.BetaProgramRepository.Approval>completedFuture(null);
                return editionService.startBeta(betaProgram,"HARMONOGRAM BETA")
                        .thenCompose(approval->betaProgram.markStarted(edition,schedule.plannedAt())
                                .thenApply(ignored->approval));
            }).whenComplete((approved,error)->{
                betaLaunchRunning.set(false);
                if(error!=null)getLogger().log(java.util.logging.Level.WARNING,
                        "Nie uruchomiono zaplanowanych beta-testów, nastąpi ponowna próba.",error);
                else if(approved!=null)getLogger().info("Beta uruchomiona z harmonogramu: "+
                        approved.accepted()+" nowych zgłoszeń, "+
                        approved.linked()+" połączonych kont.");
            });
        },100L,1200L);
        whitelistService.setBetaPass(uuid->editionService!=null && editionService.isTester(uuid));
        getServer().getScheduler().runTaskTimer(this,admissionGate::probeDatabase,1L,100L);
        try{
            whitelistSqlReady=whitelistService.attachSql(database);
        }catch(IOException failure){
            getLogger().severe("Nie można przenieść whitelisty do SQL: "+failure.getMessage());
            admissionGate.failStartup();
            return false;
        }
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener(){
            @org.bukkit.event.EventHandler(priority=org.bukkit.event.EventPriority.LOWEST)
            public void login(io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent event){
                if(!persistentModulesReady)
                    event.kickMessage(
                            pl.lokos.core.motd.ServerListMotd.kick("starting",java.util.Map.of()));
            }
        },this);
        for(var player:Bukkit.getOnlinePlayers())
            player.kick(pl.lokos.core.motd.ServerListMotd.kick("starting",java.util.Map.of()));

        cosmetics=new pl.lokos.core.skins.PlayerCosmetics(this,database,rankManager);
        cosmeticsReady=cosmetics.warmUp();
        getServer().getPluginManager().registerEvents(cosmetics,this);
        if(rankVisuals!=null)rankVisuals.setCosmetics(cosmetics);
        if(rankListener!=null)rankListener.setCosmetics(cosmetics);
        packetGuard=new pl.lokos.core.security.ClientPacketGuard(this);
        getServer().getPluginManager().registerEvents(packetGuard,this);
        packetGuard.attachOnline();
        skinService=new SkinService(this,CoreFeatureDefaults.premiumSkinsEnabled(),database);
        skinService.setPremiumSelected(cosmetics::premium);
        skinService.setSelectedMode(id->cosmetics.look(id).skinMode());
        cosmetics.onUpdate(player->{
            if(rankVisuals!=null)rankVisuals.refresh();
            if(mentionListener!=null)mentionListener.refresh();
            if(skinService!=null)skinService.refreshMode(player);
            if(topAreas!=null)topAreas.invalidate();
        });
        getServer().getPluginManager().registerEvents(skinService,this);
        return true;
    }

    private boolean initializePlayerServices(){
        phase(4,"Uruchamianie sesji sieciowych i usług graczy");
        try{
                var network=pl.lokos.core.network.wallet.NetworkWalletConfig.loadMode(getDataFolder().toPath());
                if(!network.enabled()||!network.lobbyAuthentication()||!"survival".equals(network.mode()))
                    throw new IOException("Survival wymaga NetworkWallet.json z autoryzacją przez Lobby i trybem survival.");
                networkWalletClient=new pl.lokos.core.network.wallet.NetworkWalletClient(network.port(),network.mode(),network.token());
                getServer().getScheduler().runTaskTimer(this,this::publishEventFeed,200L,600L);
                networkModeSessions=new pl.lokos.core.network.wallet.ModeSessions(this,networkWalletClient,new PlayerRepository(database));
                sessionGate=services.register(ModeSessionGate.class,new ModeSessionGate(this,networkModeSessions));
                networkModeSessions.setExpiryHandler(sessionGate::returnToLobby);
                getServer().getMessenger().registerOutgoingPluginChannel(this,pl.lokos.core.network.NetworkRoute.CHANNEL);
                if(eventResourcePack!=null)eventResourcePack.enableVelocityHandoff();
                try{
                    survivalAdmission=new SurvivalAdmission.Server(SurvivalAdmission.configuredPort(),network.token(),
                            this::survivalAdmissionFor,()->lobbyModeStatus,id->rankManager.repository().findGrant(id)
                            .thenApply(grant->"premium".equals(pl.lokos.core.auth.DiscordRankDecision.activeRank(grant,System.currentTimeMillis()))));
                    // Velocity preloads the Survival pack in the Lobby from this list, so it is always the file sent here.
                    if(eventResourcePack!=null){var packs=eventResourcePack;survivalAdmission.publishPacks(()->packs.transferCatalog("survival"));}
                    // Discord shows "Premium / Premium Plus / Premium Pro • Survival" from the active grant.
                    survivalAdmission.paidRanks(id->rankManager.repository().findGrant(id).thenApply(grant->{
                        var tier=pl.lokos.core.network.PremiumTier.of(
                                pl.lokos.core.auth.DiscordRankDecision.activeRank(grant,System.currentTimeMillis()));
                        return pl.lokos.core.network.PremiumTier.NONE.equals(tier)
                                ?pl.lokos.core.network.PremiumTier.Grant.EMPTY
                                :new pl.lokos.core.network.PremiumTier.Grant(tier,grant.expiresAt());
                    }));
                    survivalAdmission.controls(new pl.lokos.core.moderation.NetworkUnbans(database),id->{
                        var moderation=lobbyModeration;
                        if(moderation!=null)moderation.paidUnbanCommitted(id);
                    },this::survivalTimeline,request->editionSchedule.set(request.at(),request.actor()),
                            request->editionService.changePhase(pl.lokos.core.edition.EditionService.Phase.valueOf(request.phase()),request.actor()));
                    survivalAdmission.control(this::lobbyControl);
                    getServer().getScheduler().runTaskTimer(this,this::refreshLobbyModeStatus,1L,40L);
                }catch(IOException unavailable){
                    getLogger().log(java.util.logging.Level.SEVERE,"Nie uruchomiono lokalnego sprawdzania wejścia na Survival.",unavailable);
                }
                if(rankVisuals!=null){
                    new pl.lokos.core.auth.PremiumBadge(sessionGate::premiumBadge,sessionGate::discordBadge,
                            player->eventResourcePack!=null&&eventResourcePack.modelsReady(player)).bind(rankVisuals);
                    if(networkModeSessions!=null)networkModeSessions.setAccountsChanged(rankVisuals::refresh);
                }
                editionService.setLinked(sessionGate::authenticated);
                eventResourcePack.setAuthenticated(sessionGate::authenticated);
                sessionGate.onAdmitted(player -> {
                    if(networkWalletMirror!=null)networkWalletMirror.joined(player);
                    if(whitelistService!=null&&!whitelistService.allowed(player.getName(),player.getUniqueId())){
                        player.kick(whitelistService.refusalScreen());
                        return;
                    }
                    boolean lobbyListed=networkModeSessions!=null&&networkModeSessions.listed(player.getUniqueId());
                    if(editionService!=null&&!lobbyListed&&!editionService.canJoin(
                            player.getUniqueId(),player.isOp(),player.getName())){
                        player.kick(pl.lokos.core.helpers.Colors.color(
                                pl.lokos.core.helpers.DisconnectStyle.screen(
                                        "TRWAJĄ PRACE NAD EDYCJĄ",
                                        "Teraz grają tylko zaproszeni testerzy. "+
                                        "Start ogłosimy na Discordzie!",
                                        false)));
                        return;
                    }
                    if(entryProtection!=null)entryProtection.grant(player);
                    if(rankManager!=null)rankManager.syncJoin(player);
                    if(crateBattles!=null)crateBattles.afterAuthenticated(player);
                    if(playerData!=null)playerData.playerAuthenticated(player);
                    if(economy!=null)economy.join(player);
                    if(dailyRewards!=null)dailyRewards.authenticated(player);
                    if(discordRewardNotices!=null)discordRewardNotices.afterAuthenticated(player);
                    // Required packs already loaded in the lobby; optional packs can start after login.
                    if(eventResourcePack!=null)eventResourcePack.afterAuthenticated(player);
                    if(events!=null)events.owner(pl.lokos.core.events.EventType.WIELKANOC).autoActivateEasterBasket(player);
                    if(rawCoins!=null)rawCoins.admitted(player);
                    if(starterKits!=null)starterKits.admitted(player);
                });
                starterKits=new pl.lokos.core.onboarding.StarterKitService(this,database,()->editionService,sessionGate::authenticated);
                // RawCoins: +10 for the day's first entry, +5 per 15 minutes of play; kept in the Lobby's MySQL.
                rawCoins=new pl.lokos.core.network.wallet.RawCoinsTracker(this,()->networkWalletClient,"Survival",sessionGate::authenticated);
                rawCoins.start();
                if(rankVisuals!=null)rankVisuals.setRawCoins(rawCoins::balance);
                if(rankVisuals!=null)rankVisuals.setLoginBlocked(sessionGate::locked);
                getServer().getPluginManager().registerEvents(sessionGate,this);
                transfers=services.register(pl.lokos.core.network.TransferService.class,new pl.lokos.core.network.TransferService(this,database,sessionGate::authenticated,()->persistentModulesReady));
                {
                    discordRewardNotices=new pl.lokos.core.auth.DiscordRewardNoticeService(this,database,sessionGate::authenticated);
                    new pl.lokos.core.network.wallet.ModeRewardDelivery(this,networkWalletClient,
                            new pl.lokos.core.network.wallet.NetworkRewards(database),()->persistentModulesReady&&networkModeSessions.ready(),reward->{
                        discordRewardNotices.afterClaim(reward.player());
                        if(reward.choice()==pl.lokos.core.auth.DiscordStatusRewards.Choice.PREMIUM_3D)rankManager.refresh().thenRun(()->{
                            if(isEnabled())getServer().getScheduler().runTask(this,()->{
                                var player=getServer().getPlayer(reward.player());
                                if(player!=null)rankManager.apply(player);
                            });
                        });
                    });
                    // /nagroda: the reward centre, same menu as in the Lobby; /discord: the current invitation from the Lobby's bot.
                    // Votes and rewards are kept by the Lobby; Survival reads and spends them over the network link.
                    if(networkWalletClient!=null){
                        // Survival has no Discord bot: its errors go to the Lobby's staff error folder.
                        pl.lokos.core.diagnostics.ErrorReport.attachDiscord(new pl.lokos.core.diagnostics.RemoteErrors(networkWalletClient));
                        voteRewards=pl.lokos.core.votes.VoteRewards.startRemote(this,
                                pl.lokos.core.votes.VoteWire.remote(networkWalletClient),"survival",sessionGate::authenticated);
                        voteRewards.setAccountLinks(pl.lokos.core.votes.VoteWire.remoteLinks(networkWalletClient));
                        commandModules.register(this,"nagroda",voteRewards.command());
                        commandModules.register(this,"discord",voteRewards.inviteCommand());
                    }
                }
                sessionGate.clearPreexistingConnections();
            }catch(IOException|IllegalArgumentException error){
                getLogger().log(java.util.logging.Level.SEVERE,
                        "Nie uruchomiono obsługi sesji sieci. Wejście pozostaje wstrzymane.",error);
                admissionGate.failStartup();
                return false;
            }
        try{
            economy=services.register(EconomyManager.class,
                    new EconomyManager(this,getDataFolder().toPath(),database));
            // One wallet (zł) for the network: the Lobby keeps it, Survival mirrors it and sends its changes back.
            if(networkWalletClient!=null&&sessionGate!=null){
                networkWalletMirror=new pl.lokos.core.network.wallet.NetworkWalletMirror(this,economy,database,
                        ()->networkWalletClient,sessionGate::authenticated);
                networkWalletMirror.start();
            }

            // No EconomyListener on PlayerJoinEvent: unregistered clients
            // must NOT acquire a persisted balance before Discord approval.
            // Handle already-approved players after controlled plugin startup.
            for(Player online:Bukkit.getOnlinePlayers()) {
                if(sessionGate!=null&&sessionGate.authenticated(online.getUniqueId()))
                    economy.join(online);
            }
            if(getServer().getPluginManager().getPermission("core.itemshop.admin")==null)
                getServer().getPluginManager().addPermission(
                        new Permission("core.itemshop.admin",PermissionDefault.OP));
            if(getServer().getPluginManager().getPermission("core.money.admin")==null)
                getServer().getPluginManager().addPermission(
                        new Permission("core.money.admin",PermissionDefault.OP));
            {
                // /itemshop opens the shop window; the balance itself is /portfel (saldo).
                commandModules.register(this,"itemshop",(source,args)->{
                    if(args.length==0&&source.getSender() instanceof Player buyer){
                        if(npcShop!=null)npcShop.open(buyer);else buyer.performCommand("portfel");
                    }
                    else pl.lokos.core.helpers.Messages.info(source.getSender(),"Zarządzanie portfelem jest w Lobby. Sklep otworzysz przez /strona.");
                });
            }
            {
                registerNetworkBalance();
                // Team ranks (media ... właściciel) live only in the Lobby database; Survival reads them from there.
                if(networkWalletClient!=null&&rankManager!=null){
                    networkStaffSync=new pl.lokos.core.network.wallet.NetworkStaffSync(this,()->networkWalletClient,rankManager);
                    networkStaffSync.start();
                }
            }
            MoneyCommand moneyCommand=new MoneyCommand(this,economy,rankManager,"core.money.admin",
                    player->eventResourcePack!=null&&eventResourcePack.dualHudReady(player));
            // /pieniadze (money, monety, waluta...) is the money of this mode everywhere; the network wallet is /portfel (saldo).
            commandModules.register(this,"pieniadze",moneyCommand);
        }catch(IOException error){
            getLogger().severe("Nie można uruchomić EconomyState.json: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        this.monitoring = services.register(MonitoringService.class,
                new MonitoringService(this, database));
        this.monitoring.configure(17.0, 85);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("monitoring", monitoring::check), 200L, 200L);
        if (rankManager != null) {
            this.rankListener = new RankListener(rankManager, rankVisuals, config.ranks());
            // Cosmetics are initialized earlier; inject them into the newly
            // constructed chat renderer, not only into the TAB visual manager.
            if(cosmetics!=null)rankListener.setCosmetics(cosmetics);
            if(sessionGate!=null)rankListener.setLoginBlocked(sessionGate::locked);
        }
        this.reloadService = services.register(HotReloadService.class,
                new HotReloadService(this));
        getServer().getPluginManager().registerEvents(new WhitelistListener(
                this,whitelistService,pendingWhitelistMenu,pendingWhitelistCommand,reloadService,()->rankManager),this);

        rankMenus=null;
        if(rankManager!=null) {
            rankMenus=new RankMenuFactory(new NamespacedKey("core","rank_menu"),rankManager,configurations.commands(),commandModules);
            getServer().getPluginManager().registerEvents(new RankMenuListener(
                    this,rankManager,rankMenus,configurations.commands().ranga().permission()),this);
        }
        if(database!=null){
            notifications=new NotificationService(this,new NotificationRepository(database));
            if(sessionGate!=null)notifications.setAuthBlocked(sessionGate::locked);
            getServer().getPluginManager().registerEvents(notifications,this);
            getServer().getPluginManager().registerEvents(notifications.menu(),this);
            commandModules.register(this,"powiadomienia",new NotificationCommand(this,notifications));
            // /mailbox: website news (through the Lobby), daily rewards, market sales and things waiting in /odbierz.
            mailbox=new pl.lokos.core.mailbox.MailboxService(this,new pl.lokos.core.mailbox.MailboxRepository(database),
                    p->sessionGate!=null&&sessionGate.authenticated(p.getUniqueId()));
            mailboxMenu=new pl.lokos.core.mailbox.MailboxMenu(this,mailbox.repository());
            // Permanent hints for every player (kind NEWS: "wyczyść przeczytane" leaves them alone, so they do not come back).
            {
                var tips=new java.util.ArrayList<pl.lokos.core.mailbox.MailboxEntry.Draft>();
                tips.add(new pl.lokos.core.mailbox.MailboxEntry.Draft(pl.lokos.core.mailbox.MailboxEntry.Kind.NEWS,"info:ghasty",
                        "Ghasty — własny latający przyjaciel",
                        "Mistrz Oswajania Ghastów czeka na spawnie (/spawn). U niego wykluwasz Ghastusia w inkubatorze, a potem chowasz go w sakiewce. "
                        +"Dbaj o jedzenie i wodę, wybierz poduszkę i zdobywaj poziomy. Róg Przyzwania sprowadza Ghasta z daleka. "
                        +"Przedmioty z inkubatora i zwroty zawsze czekają w /odbierz.",null));
                tips.add(new pl.lokos.core.mailbox.MailboxEntry.Draft(pl.lokos.core.mailbox.MailboxEntry.Kind.NEWS,"info:msg-offline-2",
                        "Wiadomość do gracza offline",
                        "Napisz /msg <nick> <wiadomość> do kogoś, kogo nie ma na serwerze — wiadomość trafi do jego /mailbox. "
                        +"Jeden gracz może zostawić Ci najwyżej tyle nieprzeczytanych wiadomości naraz, ile pozwala jego ranga: "
                        +"Gracz "+pl.lokos.core.premium.PremiumTier.NONE.mailboxMessages()
                        +", Premium "+pl.lokos.core.premium.PremiumTier.PREMIUM.mailboxMessages()
                        +", Premium Plus "+pl.lokos.core.premium.PremiumTier.PLUS.mailboxMessages()
                        +", Premium Pro "+pl.lokos.core.premium.PremiumTier.PRO.mailboxMessages()+". Wiadomość wygasa po 30 dniach.",null));
                tips.add(new pl.lokos.core.mailbox.MailboxEntry.Draft(pl.lokos.core.mailbox.MailboxEntry.Kind.NEWS,"info:zaginione-skarby",
                        "Zaginione Skarby na spawnie",
                        "Przedmioty, których nikt nie odebrał z głowy po śmierci, trafiają do wspólnej skrzyni Zaginionych Skarbów na spawnie. Zajrzeć może każdy — kto pierwszy, ten lepszy. "
                        +"Każdy przedmiot znika po "+pl.lokos.core.lostfound.LostFoundService.EXPIRY_HOURS+" godzinach.",null));
                mailbox.setBulletins("survival-info",tips);
            }
            mailboxMenu.onChange(mailbox::changed);
            if(networkWalletClient!=null)mailbox.shared(networkWalletClient.mailboxShared());
            getServer().getPluginManager().registerEvents(mailbox,this);
            getServer().getPluginManager().registerEvents(mailboxMenu,this);
            commandModules.register(this,"mailbox",new pl.lokos.core.mailbox.MailboxCommand(mailboxMenu,
                    p->sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())));
            getServer().getScheduler().runTaskTimerAsynchronously(this,()->{
                var hub=networkWalletClient;
                if(hub!=null)hub.mailboxNews().thenAccept(mailbox::setNews).exceptionally(unavailable->null);
            },600L,6000L);
            getServer().getScheduler().runTaskTimer(this,()->{
                if(mailboxReminders!=null)mailboxReminders.sweep();
            },2400L,36000L);
            for(var online:Bukkit.getOnlinePlayers())notifications.load(online.getUniqueId());
        }
        try {
            chatManager = services.register(ChatManager.class,
                    new ChatManager(this,rankManager,getDataFolder().toPath(),database));
            if(sessionGate!=null)chatManager.setLoginBlocked(sessionGate::locked);
            if(notifications!=null)chatManager.setAutoAnnouncementAudience(
                    id->notifications.allows(id,NotificationPreferences.Category.AUTOMATYCZNE)
                            // Reading the introduction has priority over rotating chat tips.
                            &&(helpMenu==null||!helpMenu.showing(id)));
            // Automatyczne ogłoszenia czatu pozostają wyłącznie w Minecraft.
            // Discord receives exclusively explicit staff /broadcast commands.
        } catch(IOException error) {
            getLogger().severe("Nie można uruchomić modułu czatu: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        try {
            privateMessages=services.register(PrivateMessageManager.class,
                    new PrivateMessageManager(this,getDataFolder().toPath(),database));
            if(sessionGate!=null)privateMessages.setLoginBlocked(sessionGate::locked);
            teleportSwitch=services.register(pl.lokos.core.teleport.TeleportRequestSwitch.class,
                    new pl.lokos.core.teleport.TeleportRequestSwitch(getDataFolder().toPath(),database,getLogger()));
        } catch(IOException error){
            getLogger().severe("Nie można uruchomić prywatnych wiadomości i próśb /tpa: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        getServer().getPluginManager().registerEvents(new PrivateMessageListener(privateMessages),this);
        chatManager.refreshOperators();
        if(rankListener!=null){rankListener.setOperatorChatAccess(chatManager::isOperator);rankListener.setLinkAccess(chatManager::canPostLinks);}
        chatManager.setPlaytime(id->playerData==null?0:playerData.playtimeMillis(id));
        var chatHosts=new java.util.HashSet<String>();chatHosts.add("rawcraft.pl");
        String ownAddress=getServer().getIp();if(ownAddress!=null&&!ownAddress.isBlank()&&!ownAddress.equals("0.0.0.0"))chatHosts.add(ownAddress);
        chatManager.setOwnHosts(chatHosts);
        var contentWatch=new pl.lokos.core.chat.ContentWatch(this,chatManager,player->staffManager!=null&&staffManager.helpopStaff(player));
        chatManager.setWatch(contentWatch);
        getServer().getPluginManager().registerEvents(new ChatListener(this,chatManager),this);
        getServer().getPluginManager().registerEvents(new pl.lokos.core.chat.WrittenContentListener(chatManager,contentWatch),this);
        // Every player death in chat with the skull icon (pack glyph or ☠).
        getServer().getPluginManager().registerEvents(new pl.lokos.core.chat.DeathMessageIcons(),this);
        // Other plugins from Modrinth (plugins/update, swapped by Paper at restart) and the ViaVersion version block.
        new pl.lokos.core.maintenance.PluginUpdater(this).start();
        // No recipe / advancement toasts for players.
        getServer().getPluginManager().registerEvents(new pl.lokos.core.listeners.players.NoToastListener(this),this);
        getServer().getPluginManager().registerEvents(new UnknownCommandListener(),this);
        // Lobby chat (parkour, menus, tips) disappears the moment the player arrives here.
        getServer().getPluginManager().registerEvents(new pl.lokos.core.chat.JoinChatClear(),this);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("chat.wiadomosci",chatManager::tick),20L,20L);
        bossBars=new BossBarHub();
        if(sessionGate!=null)bossBars.setLoginBlocked(sessionGate::locked);
        supportSpotlight=new pl.lokos.core.notifications.SupportSpotlight(this,bossBars,notifications,
                player->regionManager!=null&&regionManager.mainSpawn()!=null
                        &&regionManager.mainSpawn().contains(player.getWorld().getUID(),
                                player.getLocation().getBlockX(),player.getLocation().getBlockZ()));
        // The ranking "Wsparcie serwera" and the goal above the ItemShop NPC count money really paid on the website.
        walletDeposits=new pl.lokos.core.network.wallet.WalletDeposits(this,database,networkWalletClient!=null?networkWalletClient::deposits
                :pl.lokos.core.network.wallet.WalletDeposits.own(database),()->{
                    pl.lokos.core.rankings.TopRankingsCache.shared(this,database).soon();
                    if(npcService!=null)npcService.shopPurchaseCommitted();
                    for(var payer:java.util.List.copyOf(freshPayers))if(freshPayers.remove(payer)&&npcShop!=null)npcShop.remindSupport(payer);
                });
        if(networkWalletClient!=null&&notifications!=null){
            walletAnnouncements=new pl.lokos.core.network.wallet.WalletTopupAnnouncements(this,networkWalletClient.mode(),
                    new pl.lokos.core.network.wallet.WalletTopupFeed(database),networkWalletClient::topups,notifications,supportSpotlight,
                    notice->{freshPayers.add(notice.player());if(walletDeposits!=null)walletDeposits.refresh();});
        }
        try{
            staffManager=services.register(StaffManager.class,
                    new StaffManager(this,rankManager,getDataFolder().toPath(),bossBars,database));
        }catch(IOException error){
            getLogger().severe("Nie udało się uruchomić komend administracyjnych: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        if(sessionGate!=null)staffManager.setLoginBlocked(sessionGate::locked);
        // /helpop reaches the administration of every mode (through Velocity) and says it came from Survival.
        if(sessionGate!=null){
            var helpopStaff=staffManager;
            var relay=pl.lokos.core.network.HelpOpRelay.install(this,"Survival",helpopStaff::helpopStaff);
            // The team's Discord channel gets every report too (through the Lobby), for staff outside the game.
            relay.onReport((player,text)->{
                var wallet=networkWalletClient;
                if(wallet!=null)wallet.publishHelpop(player,text);
            });
            staffManager.setNetworkHelpop(relay);
        }
        inventoryAudit=new InventoryAudit(this,rankManager);
        getServer().getPluginManager().registerEvents(inventoryAudit,this);
        getServer().getPluginManager().registerEvents(staffManager,this);
        getServer().getPluginManager().registerEvents(staffManager.vanishRules(),this);
        if(rankVisuals!=null){
            rankVisuals.setVanish(staffManager::vanishLabel,staffManager::secret);
            staffManager.setNames(rankVisuals::refresh);
        }
        // Only moves the few heads of spectators; does nothing when nobody is in spectator mode.
        getServer().getScheduler().runTaskTimer(this,staffManager::follow,1L,1L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("staff.vanish-bossbar",staffManager::tick),4L,4L);
        try{
            specialItems=new SpecialItemService(this,getDataFolder().toPath(),database);
        }catch(IOException problem){
            getLogger().severe("Nie zainicjalizowano przedmiotów specjalnych: "+problem.getMessage());
            admissionGate.failStartup();
            return false;
        }
        if(sessionGate!=null)specialItems.setAuthBlocked(sessionGate::locked);
        getServer().getPluginManager().registerEvents(specialItems,this);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("items.efekty",specialItems::tick),20L,20L);
        specialItemMenu=new SpecialItemMenu(this,specialItems,rankManager,
                configurations.commands().przedmiot().permission());
        getServer().getPluginManager().registerEvents(specialItemMenu,this);
        try{
            antiCheat=services.register(AntiCheatManager.class,
                    new AntiCheatManager(this,rankManager,getDataFolder().toPath(),database));
            antiCheat.setAlertAudience(id->sessionGate!=null&&sessionGate.authenticated(id));
            combat=services.register(CombatManager.class,
                    new CombatManager(this,regionManager,staffManager,getDataFolder().toPath(),bossBars));
        }catch(IOException error){
            getLogger().severe("Nie można włączyć zabezpieczeń: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        if(sessionGate!=null)combat.setAuthBlocked(sessionGate::locked);
        combat.setPvpAllowed((attacker,victim)->(staffChecks==null||!staffChecks.restricted(attacker.getUniqueId())&&!staffChecks.restricted(victim.getUniqueId()))
                &&(entryProtection==null||!entryProtection.active(attacker)&&!entryProtection.active(victim))
                &&(abyss==null||!abyss.sanctuary(attacker.getLocation())&&!abyss.sanctuary(victim.getLocation())));
        staffManager.prepareMaintenanceWith(combat::prepareShutdown);
        getServer().getPluginManager().registerEvents(antiCheat,this);
        // Sampling is essential for AntiKB when a modified client sends no move packets.
        // Also drives the existing cache cleanup and scheduled SQL statistics broadcast.
        getServer().getScheduler().runTaskTimer(this,antiCheat::tick,2L,2L);
        getServer().getScheduler().runTaskTimer(this,antiCheat::cleanup,20L,20L);
        var antiCheatMenu=new pl.lokos.core.anticheat.AntiCheatReviewMenu(
                this,antiCheat,rankManager,configurations.commands().antycheat().permission());
        antiCheat.setReviewMenu(antiCheatMenu);
        getServer().getPluginManager().registerEvents(antiCheatMenu,this);
        fairPlay=new pl.lokos.core.anticheat.FairPlayGuard(this,antiCheat,id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id));
        getServer().getPluginManager().registerEvents(fairPlay,this);
        machineProtection=services.register(pl.lokos.core.performance.MachineProtection.class,
                new pl.lokos.core.performance.MachineProtection(this,rankManager,()->runtimeGovernor.snapshot().loadTier(),
                        id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id)));
        getServer().getPluginManager().registerEvents(machineProtection,this);

        getServer().getScheduler().runTaskTimer(this,machineProtection::tick,1L,1L);
        var integrity=new pl.lokos.core.anticheat.InventoryIntegrityListener(this,specialItems,antiCheat);
        getServer().getPluginManager().registerEvents(integrity,this);integrity.start();
        getServer().getPluginManager().registerEvents(new pl.lokos.core.items.SpecialItemGuard(),this);
        dupeGuard=new pl.lokos.core.anticheat.DupeGuard(this,specialItems,antiCheat)
                .staff(player->pl.lokos.core.security.CoreAccess.allowed(player,rankManager,"core.admin",true));
        getServer().getPluginManager().registerEvents(dupeGuard,this);
        dupeGuard.start();
        getServer().getPluginManager().registerEvents(combat,this);
        rankVisuals.setCombatState(combat);
        commandModules.setCombatState(id->combat!=null
                &&combat.tagged(id,System.currentTimeMillis()));
        // Retired CombatPointsManager: BattlePass is the only mob/PvP points system.
        // Historical V23 SQL migration remains intact for Flyway compatibility.
        var aggroGuard=new pl.lokos.core.listeners.players.SurvivalMobAggroGuard(this,regionManager);
        aggroGuard.setAuthenticated(id->sessionGate!=null&&sessionGate.authenticated(id));
        aggroGuard.setProtectedByCore(player->entryProtection!=null&&entryProtection.active(player)
                ||staffManager!=null&&staffManager.vanished(player));
        getServer().getPluginManager().registerEvents(aggroGuard,this);
        // React promptly after Discord login; no expensive global mob scan.
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("moby.agro",aggroGuard),20L,40L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("combat.bossbar",combat::tick),20L,20L);
        // AntiCheat cleanup already has a shared scheduler; do not duplicate it.
        return true;
    }

    private boolean initializeGameplayServices(){
        phase(5,"Ładowanie przedmiotów, skrzyń, wydarzeń i świata Otchłani");
        try{
            pl.lokos.core.chat.AutoAnnouncementCatalog.setEventActive(
                    ()->events!=null&&(events.active()!=null||seasonEvents!=null&&seasonEvents.active()!=null));
            events=services.register(EventManager.class,
                    new EventManager(this,getDataFolder().toPath(),specialItems,bossBars,regionManager,database));
            seasonEvents=new EventManager(this,getDataFolder().toPath(),specialItems,bossBars,regionManager,database,"Season");
            events.setSeasonEvents(seasonEvents);
            rotation=services.register(EventRotation.class,new EventRotation(
                    this,getDataFolder().toPath(),database,events));
            events.setRotationStatus(rotation::status);
            events.setCalendarControls(rotation,player->
                    pl.lokos.core.security.CoreAccess.admin(
                            player,rankManager,"core.event.admin"));
            crates=services.register(CrateManager.class,
                    new CrateManager(this,rankManager,regionManager,specialItems,
                            events,bossBars,getDataFolder().toPath(),database));
            crates.setAfkEconomy(economy);
            if(versionManager!=null)crates.setMusicProtocol(versionManager::clientProtocol);
            if(specialItemMenu!=null)specialItemMenu.setCrates(crates);
            events.setCrates(crates);
            seasonEvents.setCrates(crates);
            inbox=new pl.lokos.core.rewards.KeyInbox(
                    this,database,crates,rankManager,events);
            events.setKeyInbox(inbox);
            seasonEvents.setKeyInbox(inbox);
            crates.setKeyInbox(inbox);
            keyRain=new pl.lokos.core.crates.KeyRain(this,crates,regionManager,bossBars,
                    p->(sessionGate==null||sessionGate.authenticated(p.getUniqueId()))&&(staffChecks==null||!staffChecks.restricted(p.getUniqueId())));
            crates.setKeyRain((sender,start)->{if(start)keyRain.start(sender);else keyRain.stop(sender);},keyRain::running);
            crateBattles=services.register(pl.lokos.core.crates.CrateBattles.class,
                    new pl.lokos.core.crates.CrateBattles(this,crates,database,getDataFolder().toPath()));
            crates.setBattles(crateBattles);
            if(notifications!=null)crateBattles.setPublicAudience(id->
                    notifications.allows(id,NotificationPreferences.Category.WALKI));
            if(cosmetics!=null)crateBattles.setPublicName(id->
                    cosmetics.incognito(id)?cosmetics.look(id).alias():
                            java.util.Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName())
                                    .orElse("Gracz"));
            getServer().getPluginManager().registerEvents(inbox,this);
            commandModules.register(this,"walka",new CrateBattleCommand(crateBattles));
            crates.setMonitoring(monitoring);
            inbox.setMonitoring(monitoring);
            var premiumMenu=new pl.lokos.core.premium.PremiumMenu(this,rankManager,inbox,p->persistentModulesReady&&p.isOnline()&&!p.isDead()&&(sessionGate==null||!sessionGate.locked(p.getUniqueId()))&&(staffChecks==null||!staffChecks.restricted(p.getUniqueId()))&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            getServer().getPluginManager().registerEvents(premiumMenu,this);commandModules.register(this,"premium",new PremiumCommand(inbox).withMenu(premiumMenu));
            // NpcShop starts later; the lambda reads the field when a player clicks a rank in /premium.
            premiumMenu.setShop((player,tier)->{if(npcShop!=null)npcShop.openRank(player,tier,1);else player.performCommand("itemshop");});
            // /odbierz is registered after BattlePass initialization to display both SQL inboxes.
            playerCareer=new pl.lokos.core.database.PlayerCareerStats(this,database);
            playerCareer.setAuthenticated(id->sessionGate!=null&&sessionGate.authenticated(id));
            events.setCareerStats(playerCareer);
            seasonEvents.setCareerStats(playerCareer);
            crates.setCareerStats(playerCareer);
            crates.setCosmetics(cosmetics);
            getServer().getPluginManager().registerEvents(playerCareer,this);
            getServer().getScheduler().runTaskTimer(this,()->{
                if(!persistentModulesReady)return;
                playerCareer.capture().exceptionally(error->{
                    getLogger().warning("Nie zapisano statystyk kariery: "+error);
                    return null;
                });
            },1200L,2400L);
            if(sessionGate!=null){events.setLoginBlocked(sessionGate::locked);seasonEvents.setLoginBlocked(sessionGate::locked);}
            if(notifications!=null){
                seasonEvents.setNotificationAudience(id->notifications.allows(id,NotificationPreferences.Category.EVENTY));
                events.setNotificationAudience(id->notifications.allows(
                        id,NotificationPreferences.Category.EVENTY));
                crates.setRareDropAudience(id->notifications.allows(
                        id,NotificationPreferences.Category.DROPY));
                crates.setNotifications(notifications);
            }
            crafting=new CraftingManager(this,events,rankManager,specialItems,
                    configurations.commands().crafting().permission(),getDataFolder().toPath());
            events.setTrackerOwned(crafting::ownsTracker);seasonEvents.setTrackerOwned(crafting::ownsTracker);
            // SQL runs on dedicated workers. Never synchronously create signed
            // recipe outputs on Paper startup while the signing key is still loading.
            specialItems.ready().whenComplete((ignored,error)->{
                if(error!=null){
                    admissionGate.failStartup();
                    getLogger().log(java.util.logging.Level.SEVERE,
                            "Nie odczytano klucza podpisów; logowanie pozostaje zamknięte.",error);
                    return;
                }
                if(!isEnabled())return;
                try{
                    Bukkit.getScheduler().runTask(this,()->{
                        if(!isEnabled())return;
                        try{
                            crafting.activateRecipes();
                            craftingRecipesReady=true;
                            getLogger().info("Receptury wczytane po zatwierdzeniu klucza SQL.");
                        }catch(RuntimeException failure){
                            admissionGate.failStartup();
                            getLogger().log(java.util.logging.Level.SEVERE,
                                    "Nie zarejestrowano receptur; logowanie pozostaje zamknięte.",failure);
                        }
                    });
                }catch(org.bukkit.plugin.IllegalPluginAccessException shuttingDown){
                    // Plugin was disabled while the SQL key was loading.
                }
            });
            border=services.register(BorderManager.class,
                    new BorderManager(this,regionManager,bossBars,getDataFolder().toPath(),database));
            plots=services.register(PlotsManager.class,
                    new PlotsManager(this,regionManager,border,specialItems,combat,getDataFolder().toPath(),database));
            plots.setCosmetics(cosmetics);
            plots.setEconomy(economy);
            plots.setUnseen(player->staffManager!=null&&staffManager.vanished(player));
            var plotNotices=new pl.lokos.core.plots.PlotNotices(this,plots,new pl.lokos.core.plots.PlotLosses(database),
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId()),
                    (id,draft)->{if(mailbox!=null)mailbox.store(id,draft);});
            getServer().getPluginManager().registerEvents(plotNotices,this);plots.setNotices(plotNotices);
            if(events!=null)events.setPlotProtection(location->plots.at(location)!=null);
            seasonEvents.setPlotProtection(location->plots.at(location)!=null);
            abyss=services.register(AbyssManager.class,new AbyssManager(this,getDataFolder().toPath(),
                    database,economy,plots,regionManager,combat,bossBars));
            netherAdmission=services.register(NetherAdmissionController.class,
                    new NetherAdmissionController(this,getDataFolder().toPath(),
                            database,abyss,regionManager));
            abyss.setNetherAdmission(netherAdmission);
            getServer().getPluginManager().registerEvents(services.register(AbyssEggs.class,new AbyssEggs(this,abyss,plots,regionManager)),this);
            getServer().getPluginManager().registerEvents(services.register(AbyssTrophy.class,new AbyssTrophy(this,abyss,plots,regionManager)),this);
            abyssHolograms=services.register(AbyssHologramService.class,
                    new AbyssHologramService(this,getDataFolder().toPath(),database,netherAdmission));
            crafting.setAbyssItems(abyss.items());
            if(specialItemMenu!=null)specialItemMenu.setAbyssItems(abyss.items());
            if(sessionGate!=null)abyss.setAuthBlocked(sessionGate::locked);
            abyssReactors=services.register(AbyssReactorManager.class,
                    new AbyssReactorManager(this,getDataFolder().toPath(),database,plots,abyss.items(),abyss));
            abyssGui=new AbyssGui(this,abyss,abyssReactors,plots);
            abyssGuideGui=new AbyssGuideGui(this,abyss);
            abyssGui.setGuide(abyssGuideGui);
            battlePass=services.register(pl.lokos.core.pass.BattlePassService.class,
                    new pl.lokos.core.pass.BattlePassService(this,database,economy,specialItems,events,regionManager));
            battlePass.guards(id->sessionGate!=null&&sessionGate.authenticated(id),()->persistentModulesReady&&!editionResetInProgress());
            battlePass.setNotifications(notifications);
            lostFound=new pl.lokos.core.lostfound.LostFoundService(this,database,generalConfig.lostFound(),regionManager,rankManager,battlePass,
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())
                            &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId()))
                            &&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()),()->persistentModulesReady);
            getServer().getPluginManager().registerEvents(lostFound,this);
            commandModules.register(this,"smieci",lostFound.command());
            dailyRewards=new pl.lokos.core.daily.DailyRewardService(this,
                    new pl.lokos.core.daily.DailyRewardRepository(database),economy,
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())
                            &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId())));
            dailyRewards.setMailbox(mailbox);
            getServer().getPluginManager().registerEvents(dailyRewards,this);
            commandModules.register(this,"codzienne",new io.papermc.paper.command.brigadier.BasicCommand(){
                @Override public void execute(io.papermc.paper.command.brigadier.CommandSourceStack source,String[] args){
                    if(source.getSender() instanceof Player p)dailyRewards.open(p);
                    else source.getSender().sendMessage("Kalendarz codziennych nagród otwiera gracz.");
                }
            });
            raids=new pl.lokos.core.raid.RaidService(this,database,plots,economy,specialItems,
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())
                            &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId())));
            raids.setDiscordFeed(this::publishDiscordGameEvent);
            pl.lokos.core.raid.RaidMenu raidMenu=new pl.lokos.core.raid.RaidMenu(this,raids);
            plots.setRaidUpgrades(new pl.lokos.core.raid.RaidUpgradesPanel(raids));
            getServer().getPluginManager().registerEvents(raids,this);
            getServer().getPluginManager().registerEvents(raidMenu,this);
            commandModules.register(this,"napad",new pl.lokos.core.raid.RaidCommand(raidMenu,raids));
            ghastRaces=new pl.lokos.core.race.GhastRaceService(this,database,
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())
                            &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId())));
            getServer().getPluginManager().registerEvents(ghastRaces,this);
            commandModules.register(this,"wyscig",new pl.lokos.core.race.GhastRaceCommand(ghastRaces,rankManager));
            spawnZone=new pl.lokos.core.zone.ZoneService(this,database,plots,regionManager,economy,
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())
                            &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId())));
            commandModules.register(this,"strefa",new pl.lokos.core.zone.ZoneCommand(spawnZone));
            battlePass.setTitleRefresh(()->{if(rankVisuals!=null)rankVisuals.refresh();});
            if(rankVisuals!=null)rankVisuals.setBattlePassTitles(battlePass::shortTitle);
            events.elites().setPassKills((id,source)->battlePass.awardExpedition(id,source,2500));
            abyss.setPassSinks((id,source)->battlePass.awardExpedition(id,source,20000),
                    (id,source)->battlePass.awardExpedition(id,source,2000));
            if(rankListener!=null){
                rankListener.setPassHover(battlePass::hover);
                rankListener.setPassSuffix(battlePass::shortTitle);
            }
            // Existing /topki remains the sole plot ranking entrypoint.
            plots.setAbyssHistory(()->abyss.state().plotLegacies());
            events.setAbyssHub(abyssGui::open,
                    ()->netherAdmission.status()+" | "
                            +(abyss.enabled()?abyss.status():"Rytuał wstrzymany"));
            // /wydarzenia and holograms use the SAME admission controller and
            // committed SQL schedule. No new EventRotation daily event/slot.
            events.setNetherScheduleLore(day->
                    netherAdmission.eventLore(day,java.time.Instant.now()));
            journey=services.register(pl.lokos.core.journey.SurvivalProgressService.class,
                    new pl.lokos.core.journey.SurvivalProgressService(this,database,plots,
                            id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            quests=services.register(pl.lokos.core.quests.QuestService.class,new pl.lokos.core.quests.QuestService(this,database,economy,regionManager,plots,combat,
                    id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            if(rankManager!=null)quests.setRankTier(id->pl.lokos.core.premium.PremiumBenefits.tier(id,rankManager));
            questActivities=new pl.lokos.core.quests.QuestActivities(this,quests,regionManager,plots);
            armorSets=new pl.lokos.core.items.ArmorSetService(this,specialItems,quests,regionManager,inbox);
            toolAbilities=new pl.lokos.core.items.ToolAbilities(this,specialItems,quests,plots);
            var album=new pl.lokos.core.quests.AnglerAlbum(this);
            commandModules.register(this,"klaster",album);
            getServer().getPluginManager().registerEvents(album,this);
            questVisuals=new pl.lokos.core.quests.QuestVisuals(this,quests);
            {
                var questsForBadges=quests;
                // Admin and owner show no pass (⚡) or mastery (★) badges anywhere: chat, TAB, nameplates, lobby.
                java.util.function.Function<java.util.UUID,pl.lokos.core.chat.PlayerBadges.Set> badgeSource=id->topStaff(id)
                        ?pl.lokos.core.chat.PlayerBadges.Set.EMPTY:new pl.lokos.core.chat.PlayerBadges.Set(
                        battlePass==null?0:battlePass.tier(id),battlePass==null?0:battlePass.shownLevel(id),questsForBadges.shownMasteries(id));
                questVisuals.setBadges(badgeSource,()->{if(rankVisuals!=null)rankVisuals.refresh();});
                if(rankVisuals!=null)rankVisuals.setBadges(badgeSource);
                if(rankListener!=null)rankListener.setBadges(id->topStaff(id)?pl.lokos.core.chat.PlayerBadges.Set.EMPTY
                        :new pl.lokos.core.chat.PlayerBadges.Set(battlePass==null?0:battlePass.tier(id),battlePass==null?0:battlePass.shownLevel(id),questsForBadges.chatMastery(id)));
                var legend=new pl.lokos.core.gui.profile.BadgeLegendMenu(this,badgeSource,
                        id->battlePass==null?0:battlePass.shownLevel(id),id->questsForBadges.appearance(id).unlocked(),
                        id->rankVisuals==null?"":rankVisuals.accountIcons(id),this::topStaff,questsForBadges::openCosmetics);
                getServer().getPluginManager().registerEvents(legend,this);
                commandModules.register(this,"ikony",legend);
                badgeLegend=legend;
            }
            if(rankListener!=null){
                var questHover=quests;
                rankListener.setQuestHover(id->topStaff(id)?net.kyori.adventure.text.Component.empty():questHover.hover(id));
                rankListener.setQuestPrefix(id->topStaff(id)?net.kyori.adventure.text.Component.empty():questHover.prefix(id));
                quests.setPlayerHover(rankListener::hover);
            }
            events.setQuestNights(quests::nightSchedule);
            workshop=services.register(pl.lokos.core.journey.WorkshopService.class,
                    new pl.lokos.core.journey.WorkshopService(this,database,journey,specialItems,abyss.items(),abyssReactors,plots,regionManager,economy,combat,
                            id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            craftingOrders=services.register(pl.lokos.core.journey.CraftingOrdersService.class,
                    new pl.lokos.core.journey.CraftingOrdersService(this,database,economy,journey,combat,
                            id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            worldCampaign=services.register(pl.lokos.core.journey.WorldCampaignService.class,
                    new pl.lokos.core.journey.WorldCampaignService(this,database,economy,journey,combat,
                            id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            expeditions=services.register(pl.lokos.core.journey.ExpeditionService.class,
                    new pl.lokos.core.journey.ExpeditionService(this,database,economy,journey,abyss,combat,
                            id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            journey.section(41,"&#B58AFFWyprawy Otchłani",org.bukkit.Material.ECHO_SHARD,java.util.List.of("&#BBC8D7Przejdź trasę w 20 minut i wróć po nagrodę.","&#E8EEF6Wejście: &#FFE47A100 $&#E8EEF6, nagroda: &#89E5B0500 $ i Esencja","&#70D6E8Kliknij, aby zobaczyć warunki"),expeditions::open);
            settlements=services.register(pl.lokos.core.journey.SettlementService.class,
                    new pl.lokos.core.journey.SettlementService(this,database,economy,journey,plots,combat,
                            id->sessionGate!=null&&sessionGate.locked(id)||staffChecks!=null&&staffChecks.restricted(id),()->persistentModulesReady));
            journey.section(42,"&#70D6E8Osada i dostawy",org.bukkit.Material.BELL,java.util.List.of("&#BBC8D7Zbierajcie punkty, rozwijajcie osadę","&#BBC8D7i zarabiajcie na dostawach.","&#70D6E8Kliknij, aby otworzyć"),settlements::open);
            workshop.energyQuote((plot,base)->worldCampaign.energy(settlements.energy(plot,base)));
            journey.section(40,"&#FFE47AKampania świata",org.bukkit.Material.NETHER_STAR,java.util.List.of("&#BBC8D7Cały serwer pracuje na wspólny cel.","&#89E5B0Za 30 punktów wkładu dostaniesz 500 $ po rozdziale.","&#70D6E8Kliknij, aby zobaczyć cel"),worldCampaign::open);
            journey.section(39,"&#89E5B0Zamówienia rzemieślnicze",org.bukkit.Material.WRITABLE_BOOK,java.util.List.of("&#BBC8D7Zamów wyrób z warsztatu u innego gracza","&#BBC8D7albo zrób go i odbierz zapłatę.","&#70D6E8Kliknij, aby otworzyć"),craftingOrders::open);
            plots.setDevelopmentOpener(journey::open);
            var plotPoints=new pl.lokos.core.gui.plots.PlotPointsMenu(this,plots);
            getServer().getPluginManager().registerEvents(plotPoints,this);plots.setPointsOpener(plotPoints::open);
            plotReactorMenu=new pl.lokos.core.gui.plots.PlotReactorMenu(this,plots,abyssReactors,journey,
                    p->persistentModulesReady&&(sessionGate==null||!sessionGate.locked(p.getUniqueId()))&&(staffChecks==null||!staffChecks.restricted(p.getUniqueId()))&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            journey.setReactorOpener(plotReactorMenu::open);
            journey.setPath((p,plot)->{
                var reactor=abyssReactors.state().get(plot.id());var profile=journey.profile(p.getUniqueId());
                return new pl.lokos.core.journey.DevelopmentPath.State(plot,rawStoneService==null?0:rawStoneService.generators(plot.id()).size(),
                        plots.state().meta(plot.id()).industry().seller().placed(),settlements.settlement(plot.id()),reactor==null?0:reactor.level(),profile==null?0:profile.count("workshop"));
            },(p,step)->{
                var plot=plots.memberPlot(p);if(plot==null)return;
                switch(step){
                    case GENERATOR->{if(rawStoneService!=null&&!rawStoneService.generators(plot.id()).isEmpty()&&industryService!=null)industryService.centre(p,plot.id());else crafting.openRecipe(p,"rawstone");}
                    case SELLER->{if(plots.state().meta(plot.id()).industry().seller().placed()&&industryService!=null)industryService.centre(p,plot.id());else crafting.openRecipe(p,"autosprzedawca");}
                    case FARMER->plots.show(p,plot.id(),"farmer");
                    case SETTLEMENT,DELIVERIES->settlements.open(p);
                    case REACTOR->plotReactorMenu.open(p);
                    case WORKSHOP->{var reactor=abyssReactors.state().get(plot.id());if(reactor==null)plotReactorMenu.open(p);else workshop.open(p,false);}
                }
            });
            getServer().getPluginManager().registerEvents(plotReactorMenu,this);
            journey.section(37,"&#FFE47AWarsztat działki",org.bukkit.Material.ANVIL,java.util.List.of("&#BBC8D7Kompasy, toniki i narzędzia specjalne.","&#BBC8D7Wymaga reaktora z energią.","&#70D6E8Kliknij, aby zobaczyć receptury"),p->workshop.open(p,false));
            journey.section(38,"&#FFB366Relikty Komety",org.bukkit.Material.NETHERITE_SWORD,java.util.List.of("&#BBC8D7Jeden miecz, który rozwijasz etapami.","&#BBC8D7Zaczynasz od Odłamka Komety z meteorytu.","&#70D6E8Kliknij, aby zobaczyć etapy"),p->workshop.open(p,true));
            var eventBridge=services.register(pl.lokos.core.events.integration.EventProgressBridge.class,
                    new pl.lokos.core.events.integration.EventProgressBridge(database,generalConfig.eventIntegration(),generalConfig.eventContracts(),generalConfig.eventDevelopment()));
            settlementEvents=new pl.lokos.core.journey.events.SettlementEventService(this,database,generalConfig.eventDevelopment(),plots,settlements,workshop,events,
                    p->persistentModulesReady&&quests.canAct(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            getServer().getPluginManager().registerEvents(settlementEvents,this);
            settlements.setEventProjects(settlementEvents::open);workshop.setEventProjects(settlementEvents::open);
            events.setSettlementProjects(settlementEvents::open);seasonEvents.setSettlementProjects(settlementEvents::open);
            eventWorkshopItems=new pl.lokos.core.items.EventWorkshopListener(specialItems,events,
                    p->persistentModulesReady&&quests.canAct(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            getServer().getPluginManager().registerEvents(eventWorkshopItems,this);
            eventContracts=new pl.lokos.core.events.contracts.EventContractService(this,database,generalConfig.eventContracts(),quests,events,
                    p->persistentModulesReady&&quests.canAct(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            getServer().getPluginManager().registerEvents(eventContracts,this);
            quests.setEventContracts(eventContracts::open);
            events.setEventContracts(eventContracts::open);
            seasonEvents.setEventContracts(eventContracts::open);
            events.setProgressBridge(eventBridge);
            seasonEvents.setProgressBridge(eventBridge);
            cometFinale=new pl.lokos.core.journey.comet.CometService(this,database,generalConfig.cometFinale(),regionManager,plots,events,bossBars,notifications,specialItems,
                    p->quests.canAct(p),()->persistentModulesReady);
            getServer().getPluginManager().registerEvents(cometFinale,this);
            cometFinale.setMenuAccess(p->!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            worldCampaign.setNotificationAudience(id->notifications!=null&&notifications.allows(id,NotificationPreferences.Category.EVENTY));
            events.setComet(cometFinale::open,cometFinale::occupies);seasonEvents.setComet(cometFinale::open,cometFinale::occupies);worldCampaign.setFinale(cometFinale::open);
            livingWorldGuide=new pl.lokos.core.journey.LivingWorldGuide(this,events,p->persistentModulesReady&&quests.canAct(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
            livingWorldGuide.section(28,org.bukkit.Material.NETHER_STAR,"Kampania świata","Aktualny rozdział, wkład i dotychczasowe rozliczenia.",worldCampaign::open);
            livingWorldGuide.section(29,org.bukkit.Material.WRITABLE_BOOK,"Kontrakty NPC","Przyjęcie i odbiór u patrona; postęp tylko z poprawnych działań.",eventContracts::open);
            livingWorldGuide.section(30,org.bukkit.Material.CAMPFIRE,"Projekty osad","Wspólne cele aktualnych członków, receptury i dostawy.",settlementEvents::open);
            livingWorldGuide.section(31,org.bukkit.Material.ANVIL,"Warsztat","Materiały, opłata i energia; gotowy wyrób w /odbierz.",p->workshop.open(p,false));
            livingWorldGuide.section(32,org.bukkit.Material.AMETHYST_SHARD,"Przebudzenie Komety","Status finału, warunki udziału oraz zdobyte odznaki.",cometFinale::open);
            livingWorldGuide.section(33,org.bukkit.Material.BELL,"Powiadomienia","Ustaw własne ogłoszenia eventów i innych mechanik.",p->{if(notifications!=null)notifications.open(p);});
            events.setWorldGuide(livingWorldGuide::open);seasonEvents.setWorldGuide(livingWorldGuide::open);getServer().getPluginManager().registerEvents(livingWorldGuide,this);
            events.elites().setPassKills((id,source)->{battlePass.awardExpedition(id,source,2500);if(!eventBridge.enabled())journey.verified(id,"titan",source);});
            abyss.setPassSinks((id,source)->{battlePass.awardExpedition(id,source,20000);journey.verified(id,"abyss",source);{var member=getServer().getPlayer(id);if(member!=null)settlements.worked(member,"abyss",1);}if(source.startsWith("dragon:"))journey.verified(id,"dragon",source);expeditions.verified(id,source);},
                    (id,source)->{battlePass.awardExpedition(id,source,2000);journey.verified(id,"abyss",source);{var member=getServer().getPlayer(id);if(member!=null)settlements.worked(member,"abyss",1);}expeditions.verified(id,source);});
            abyss.setSpecialItems(id->specialItems.signaturesReady()?specialItems.create(id):null);
            abyss.setDragonKeys((id,place)->{if(inbox!=null)inbox.award(id,place<3?pl.lokos.core.crates.CrateType.PREMIUM:pl.lokos.core.crates.CrateType.ZWYKLA,1)
                    .whenComplete((done,error)->{if(error!=null)getLogger().log(java.util.logging.Level.WARNING,"Nie zapisano klucza za Smoka dla "+id,error);});});
            abyss.setLairSink((player,lair,stronghold,source)->{
                java.util.UUID id=player.getUniqueId();if(!lair.end())armorSets.lair(player);battlePass.awardExpedition(id,source,stronghold?8000:5000);
                journey.verified(id,"abyss",source);settlements.worked(player,"abyss",1);expeditions.verified(id,source);
            });
            events.setSurvivalMeteor((id,source)->{if(!eventBridge.enabled())journey.verified(id,"meteor",source);});
            progressReport=services.register(pl.lokos.core.journey.ProgressReport.class,new pl.lokos.core.journey.ProgressReport(this,plots,battlePass,quests,
                    p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())&&(staffChecks==null||!staffChecks.restricted(p.getUniqueId()))));
            getServer().getPluginManager().registerEvents(progressReport,this);
        }catch(IOException error){
            getLogger().severe("Nie można uruchomić eventów, skrzyń lub granicy: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
        return true;
    }

    /**
     * Contain a failure of the OPTIONAL Abyss world only while its SQL state
     * is known to be IDLE. Active encounters and unreadable SQL remain fatal
     * to admission. No world, UUID or region is rewritten on this fallback.
     *
     * World initialization is invoked on the primary Paper thread; async
     * pregeneration completion may report failure from a worker.
     */
    private CompletableFuture<Void> startAbyssWithIdleFallback(){
        final CompletableFuture<Void> started;
        try{
            started=abyss.start();
        }catch(RuntimeException startupFailure){
            if(abyss.suspendIdle("Nie uruchomiono świata Otchłani: "
                    +startupFailure.getClass().getSimpleName())){
                getLogger().log(java.util.logging.Level.WARNING,
                        "Opcjonalna Otchłań w stanie IDLE wyłączona; "
                        +"zwykłe logowanie Survival pozostaje dostępne.",
                        startupFailure);
                return CompletableFuture.completedFuture(null);
            }
            return CompletableFuture.failedFuture(startupFailure);
        }
        return started.handle((ignored,error)->{
            if(error==null)return null;
            if(abyss.suspendIdle("Awaria pregeneracji Netheru Otchłani w IDLE")){
                getLogger().log(java.util.logging.Level.WARNING,
                        "Pregeneracja nieaktywnej Otchłani przerwana. "
                        +"Zwykłe logowanie Survival pozostaje dostępne.",error);
                return null;
            }
            throw new java.util.concurrent.CompletionException(error);
        });
    }

    private void awaitCriticalReadiness(){
        java.util.function.Predicate<java.util.UUID> ranked=id->rankManager.ready()&&!pl.lokos.core.rankings.RankingEligibility.aboveHelper(rankManager.snapshot(),id,System.currentTimeMillis());
        if(plots!=null){plots.setRankingEligible(ranked);rankManager.addChangeListener(snapshot->plots.refreshTopCache());}
        if(events!=null)events.setRankingEligible(ranked);
        if(seasonEvents!=null)seasonEvents.setRankingEligible(ranked);
        // Staff normally stay out of events, but a staff member who also holds a paid Premium rank on this server may play.
        java.util.function.Predicate<java.util.UUID> eventRanked=id->{
            if(ranked.test(id))return true;
            if(!rankManager.ready())return false;
            var grant=rankManager.snapshot().visibleGrant(id,System.currentTimeMillis());
            return grant!=null&&!pl.lokos.core.network.PremiumTier.NONE.equals(pl.lokos.core.network.PremiumTier.of(grant.rank()));
        };
        if(abyss!=null)abyss.setEventEligible(eventRanked);
        if(crateBattles!=null)crateBattles.setSpawn(player->regionManager!=null&&regionManager.mainSpawn()!=null
                &&regionManager.mainSpawn().contains(player.getWorld().getUID(),player.getLocation().getBlockX(),player.getLocation().getBlockZ()));
        if(border!=null){rankManager.addChangeListener(snapshot->border.enforceGrowthPause());border.setActivityEligible(ranked);border.setGrowthBlocked(()->!rankManager.ready());}
        if(database!=null){
            // Optional Nether timetable/holograms are not authentication data.
            // Their failure must NEVER soft-lock ordinary Survival admission.
            // Both services already fail closed until their SQL StateFiles
            // become authoritative; no portal or admin command bypasses this.
            netherAdmission.ready().whenComplete((ignored,error)->{
                if(error!=null)getLogger().log(java.util.logging.Level.SEVERE,
                        "Harmonogram Netheru niedostępny; dostęp do Netheru zamknięty. "
                        +"Zwykłe logowanie do Survivalu pozostaje niezależne.",error);
            });
            abyssHolograms.ready().whenComplete((ignored,error)->{
                if(error!=null)getLogger().log(java.util.logging.Level.WARNING,
                        "Hologramy Otchłani niedostępne; pominięto wyświetlanie. "
                        +"Nie blokuję logowania graczy.",error);
            });
            pl.lokos.core.security.StartupReadiness.failFast(java.util.List.of(
                    startupReadiness.track("whitelistSqlReady",whitelistSqlReady),
                    startupReadiness.track("antiCheat",antiCheat.ready()),
                    startupReadiness.track("economy",economy.ready()),
                    startupReadiness.track("topAreas",topAreas==null?java.util.concurrent.CompletableFuture.completedFuture(null):topAreas.ready()),
                    startupReadiness.track("events",events.ready()),
                    startupReadiness.track("seasons",seasonEvents.ready()),
                    startupReadiness.track("crates",crates.ready()),
                    startupReadiness.track("crateBattles",crateBattles.ready()),
                    startupReadiness.track("plots",plots.ready()),
                    startupReadiness.track("border",border.sqlReady()),
                    startupReadiness.track("chatManager",chatManager.ready()),
                    startupReadiness.track("privateMessages",privateMessages.ready()),
                    startupReadiness.track("staffManager",staffManager.ready()),
                    startupReadiness.track("specialItems",specialItems.ready()),
                    startupReadiness.track("skinService",skinService.ready()),
                    startupReadiness.track("cosmeticsReady",cosmeticsReady),
                    startupReadiness.track("configurations.definitions()",configurations.definitions().ready()),
                    startupReadiness.track("rotation",rotation.ready()),
                    startupReadiness.track("abyss",abyss.ready()),
                    startupReadiness.track("abyssReactors",abyssReactors.ready()),
                    startupReadiness.track("battlePass",battlePass.ready()),
                    startupReadiness.track("dailyRewards",dailyRewards.ready()),
                    startupReadiness.track("raids",raids.ready()),
                    startupReadiness.track("ghastRaces",ghastRaces.ready()),
                    startupReadiness.track("spawnZone",spawnZone.ready()),
                    startupReadiness.track("lostFound",lostFound.ready()),
                    startupReadiness.track("eventContracts",eventContracts.ready()),
                    startupReadiness.track("settlementEvents",settlementEvents.ready()),
                    startupReadiness.track("journey",journey.ready()),
                    startupReadiness.track("eventProgressBridge",services.require(pl.lokos.core.events.integration.EventProgressBridge.class).ready()),
                    startupReadiness.track("workshop",workshop.ready()),
                    startupReadiness.track("quests",quests.ready()),
                    startupReadiness.track("craftingOrders",craftingOrders.ready()),
                    startupReadiness.track("worldCampaign",worldCampaign.ready()),
                    startupReadiness.track("cometFinale",cometFinale.ready()),
                    startupReadiness.track("expeditions",expeditions.ready()),
                    startupReadiness.track("settlements",settlements.ready())))
                    .whenComplete((ok,error)->{
                        if(error!=null){
                            admissionGate.failStartup();
                            getLogger().log(java.util.logging.Level.SEVERE,
                                    "Krytyczne dane SQL nie zostały odtworzone; wszystkie nowe wejścia są blokowane.",error);
                            return;
                        }
                        getServer().getScheduler().runTask(this,()->{
                            // Do not open admission until both SQL and Nether pregeneration
                            // have finished. Chunk futures are non-blocking: Bukkit ticks
                            // continue while login remains denied.
                            try{
                                // Admission depends ONLY on critical SQL and world generation.
                                // A cosmetic/informational NPC may NEVER soft-lock the server.
                                startupReadiness.track("świat Otchłani",startAbyssWithIdleFallback()).whenComplete((generated,failure)->{
                                    if(failure!=null){
                                        getLogger().log(java.util.logging.Level.SEVERE,
                                                "Nie przygotowano Netheru; login pozostaje zablokowany.",failure);
                                        admissionGate.failStartup();return;
                                    }
                                    if(!isEnabled())return;
                                    getServer().getScheduler().runTask(this,()->{
                                        if(!isEnabled())return;
                                        CompletableFuture<Void> regionReadiness=installAbyssRegions().<Void>handle((ignored,problem)->{
                                            if(problem==null)return null;
                                            Throwable root=problem;
                                            while(root instanceof java.util.concurrent.CompletionException
                                                    ||root instanceof java.util.concurrent.ExecutionException){
                                                if(root.getCause()==null)break;
                                                root=root.getCause();
                                            }
                                            if(root instanceof AbyssRegionConflictException
                                                    &&abyss.suspendIdle(
                                                            "Konflikt regionów Piekło: "
                                                            +(root.getMessage()==null?"brak szczegółów":root.getMessage())
                                                            +". Wymagana ręczna weryfikacja SQL i świata.")){
                                                getLogger().log(java.util.logging.Level.WARNING,
                                                        "Nieaktywna Otchłań wyłączona z powodu konfliktu regionów; "
                                                        +"logowanie do Survivalu pozostaje dostępne. "
                                                        +"Nie zmieniono UUID ani definicji SQL.",problem);
                                                return null;
                                            }
                                            throw new java.util.concurrent.CompletionException(problem);
                                        });
                                        startupReadiness.track("regiony Otchłani",regionReadiness).whenComplete((unused,regionError)->{
                                            if(regionError!=null){
                                                getLogger().log(java.util.logging.Level.SEVERE,
                                                        "Nie potwierdzono ochrony Piekła podczas aktywnego eventu "
                                                        +"lub wystąpiła awaria SQL. Logowanie zablokowane.",
                                                        regionError);
                                                admissionGate.failStartup();return;
                                            }
                                            if(!isEnabled())return;
                                            getServer().getScheduler().runTask(this,()->{
                                        if(!isEnabled())return;
                                        // Register Nether/End recipes after their world is live,
                                        // and BEFORE player admission. A failed registration
                                        // must not expose an incomplete crafting catalog.
                                        if(abyss.enabled()){
                                            try{
                                                crafting.activateAbyssRecipes();
                                            }catch(RuntimeException recipeFailure){
                                                if(abyss.suspendIdle("Nie zarejestrowano receptur Otchłani")){
                                                    getLogger().log(java.util.logging.Level.WARNING,
                                                            "Receptury opcjonalnej Otchłani w stanie IDLE "
                                                            +"niedostępne; Survival działa bez Otchłani.",
                                                            recipeFailure);
                                                }else{
                                                    getLogger().log(java.util.logging.Level.SEVERE,
                                                            "Receptury aktywnej Otchłani nie zostały zarejestrowane.",
                                                            recipeFailure);
                                                    admissionGate.failStartup();
                                                    return;
                                                }
                                            }
                                        }
                                        plots.refreshTopCache();
                                        events.markServerReady();
                                        seasonEvents.markServerReady();
                                        persistentModulesReady=true;
                                        try{
                                            int archivedState=pl.lokos.core.config.CoreFileLayout
                                                    .archiveLegacySettings(getDataFolder().toPath());
                                            archivedState+=pl.lokos.core.config.CoreFileLayout
                                                    .archiveSqlState(getDataFolder().toPath());
                                            archivedState+=pl.lokos.core.config.CoreFileLayout
                                                    .archiveInternalState(getDataFolder().toPath());
                                             archivedState+=pl.lokos.core.config.CoreFileLayout
                                                     .archiveAdditionalRootFiles(getDataFolder().toPath());
                                            if(archivedState>0)getLogger().info("Core: przeniesiono "
                                                    +archivedState+" starych plików stanu poza plugins/Core.");
                                        }catch(IOException cleanupError){
                                            getLogger().log(java.util.logging.Level.WARNING,
                                                    "Nie udało się przenieść starego stanu Core; "
                                                    +"dane SQL pozostają aktywne.",cleanupError);
                                        }
                                        phase(6,"Dane SQL, regiony i światy zatwierdzone; rejestracja gotowa");
                                        // NPC placement belongs to /npc; startup only restores SQL definitions.
                                        phase(7,"Moduły gotowe; oczekiwanie na końcową kontrolę SQL, Discord i granicy");
                                        getLogger().info("========================================================");
                                        getLogger().info(" "+pl.lokos.core.config.GeneralConfig.active().serverName()+" | MODUŁY WCZYTANE | sprawdzam warunki wejścia");
                                        getLogger().info("========================================================");
                                            });
                                        });
                                    });
                                });
                            }catch(RuntimeException abyssFailure){
                                getLogger().log(java.util.logging.Level.SEVERE,
                                        "Nie uruchomiono świata Otchłani.",abyssFailure);
                                admissionGate.failStartup();
                            }
                        });
                    });
        }
    }

    private pl.lokos.core.voice.VoiceService voice;
    /** Voice chat: the plugin Simple Voice Chat has to be asked before the first tick, so this runs while the server starts. */
    private void startVoice(){
        voice=new pl.lokos.core.voice.VoiceService(this,networkWalletClient==null?"survival":networkWalletClient.mode(),database)
                .playing(player->persistentModulesReady&&(sessionGate==null||sessionGate.authenticated(player.getUniqueId())))
                .hidden(player->staffManager!=null&&staffManager.vanished(player)||cosmetics!=null&&cosmetics.incognito(player.getUniqueId()))
                .staff(player->pl.lokos.core.security.CoreAccess.admin(player,rankManager,"core.admin"))
                .silenced(id->{
                    var mute=chatManager==null?null:chatManager.mute(id);
                    return mute!=null&&mute.active(System.currentTimeMillis())||staffChecks!=null&&staffChecks.restricted(id);
                })
                .team(player->{
                    var plot=plots==null?null:plots.memberPlot(player);
                    if(plot==null)return java.util.Set.of();
                    var people=new java.util.HashSet<java.util.UUID>();
                    for(String id:plot.members().keySet())try{people.add(java.util.UUID.fromString(id));}catch(IllegalArgumentException damaged){/* one unreadable member */}
                    try{people.add(java.util.UUID.fromString(plot.owner()));}catch(IllegalArgumentException damaged){/* owner without an account */}
                    people.remove(player.getUniqueId());
                    return people;
                })
                .iconLift(id->cosmeticService==null?0:cosmeticService.nameplateClearance(id))
                .gift("1 Klucz Premium i 1 Klucz Kosmetyczny",player->{
                    if(inbox==null)return;
                    for(var key:java.util.List.of(pl.lokos.core.crates.CrateType.PREMIUM,pl.lokos.core.crates.CrateType.KOSMETYCZNA))
                        inbox.award(player.getUniqueId(),key,1).exceptionally(failure->{getLogger().log(java.util.logging.Level.WARNING,"Nie wydano klucza za moda czatu głosowego",failure);return null;});
                });
        voice.start();
        java.util.function.Predicate<Player> known=player->sessionGate==null||sessionGate.authenticated(player.getUniqueId());
        commandModules.register(this,"glosowy",pl.lokos.core.voice.VoiceCommand.settings(()->voice,known));
        commandModules.register(this,"krotkofalowka",pl.lokos.core.voice.VoiceCommand.radio(()->voice,known));
    }
    private boolean registerRuntimeComponents(){
        getServer().getPluginManager().registerEvents(new pl.lokos.core.listeners.players.BedSpawnListener(regionManager,p->sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())&&(staffChecks==null||!staffChecks.restricted(p.getUniqueId()))),this);
        java.util.function.Predicate<org.bukkit.entity.Player> canTravel = player -> persistentModulesReady
                && sessionGate != null && sessionGate.authenticated(player.getUniqueId())
                && (staffChecks == null || !staffChecks.restricted(player.getUniqueId()))
                && pl.lokos.core.security.GameplayAccess.allModes(player)
                && !combat.tagged(player.getUniqueId(),System.currentTimeMillis());
        regionTeleports.setGameplayAllowed(canTravel);
        getServer().getPluginManager().registerEvents(regionTeleports,this);
        teleportRequests = new pl.lokos.core.teleport.PlayerTeleportRequests(regionTeleports,regionManager,rankManager,canTravel,
                player->teleportSwitch.state().refusal(player.getUniqueId(),maintenanceStaff(player)));
        getServer().getPluginManager().registerEvents(teleportRequests,this);
        commandModules.register(this,"tpa",new pl.lokos.core.commands.player.TeleportRequestCommand(teleportRequests,false));
        commandModules.register(this,"akceptuje",new pl.lokos.core.commands.player.TeleportRequestCommand(teleportRequests,true));
        quests.setBossBars(bossBars);quests.setBattlePass(battlePass);
        questTrophies=new pl.lokos.core.quests.QuestTrophyService(this,database,plots,regionManager,quests,()->persistentModulesReady);
        quests.setLocalPatrons(questTrophies::nearby);
        getServer().getPluginManager().registerEvents(questTrophies,this);
        combat.setAssistSink(battlePass::assist);
        homes=new pl.lokos.core.homes.HomeService(this,database,rankManager,regionManager,plots,combat,p->persistentModulesReady&&quests.canAct(p));
        homes.configureTravel(config.regions(),border::homeAllowed);
        startVoice();
        calendarHud=new pl.lokos.core.manager.EventCalendarHud(this,rotation,events,bossBars);
        calendarHud.setNetherView(at->netherAdmission==null?null:netherAdmission.view(at));
        calendarHud.setAdditionalFrames(now->{
            var frames=new java.util.ArrayList<String>();
            if(buildingShop!=null)frames.addAll(pl.lokos.core.market.BuildingShopNotices.hud(now));
            if(marketOrders!=null&&marketOrders.loaded())frames.addAll(pl.lokos.core.market.MarketDemandNotices.hud(now));
            return java.util.List.copyOf(frames);
        });
        pl.lokos.core.chat.AutoAnnouncementCatalog.setLiveNotices(()->{
            long now=System.currentTimeMillis();
            var notices=new java.util.ArrayList<>(pl.lokos.core.chat.LiveWorldAnnouncements.messages(events.publicProgramme(),
                    events.liveProgramme(),netherAdmission==null?null:netherAdmission.view(java.time.Instant.ofEpochMilli(now)),now));
            if(buildingShop!=null)notices.addAll(pl.lokos.core.market.BuildingShopNotices.chat(now));
            if(marketOrders!=null&&marketOrders.loaded())notices.addAll(pl.lokos.core.market.MarketDemandNotices.chat(now));
            if(voice!=null&&voice.active())notices.add(pl.lokos.core.voice.VoiceService.notice());
            return java.util.List.copyOf(notices);
        });
        getServer().getScheduler().runTaskTimer(this,bossBars::refresh,20L,20L);
        getServer().getPluginManager().registerEvents(homes,this);
        commandModules.register(this,"ustawdom",new pl.lokos.core.commands.player.HomeCommand(homes,pl.lokos.core.commands.player.HomeCommand.Mode.SET));
        commandModules.register(this,"dom",new pl.lokos.core.commands.player.HomeCommand(homes,pl.lokos.core.commands.player.HomeCommand.Mode.OPEN));
        commandModules.register(this,"usundom",new pl.lokos.core.commands.player.HomeCommand(homes,pl.lokos.core.commands.player.HomeCommand.Mode.DELETE));
        if(rankVisuals!=null){
            plots.setVisualRefresh(rankVisuals::refresh);
            rankVisuals.setSidebarTask(id->{var quest=quests.sidebarTask(id);return quest!=null||crafting==null?quest:crafting.tracker().sidebar(id);});
            rankVisuals.setSidebarFocusClear(id->{quests.clearSidebarFocus(id);if(crafting!=null)crafting.tracker().clear(id);});
            if(crafting!=null)crafting.tracker().connect(rankVisuals::refreshSidebar,quests::clearSidebarFocus);
            quests.setSidebarRefresh(rankVisuals::refreshSidebar);
            rankVisuals.configureSidebar(sidebarConfig,economy,events,plots);
        }
        commandModules.register(this,"zlecenie",new pl.lokos.core.commands.player.QuestViewCommand(quests));
        if(rankListener!=null)rankListener.setRelationSuffix(plots::relationSuffix);
        if(sessionGate!=null)sessionGate.setUiRefresh(()->{
            if(rankVisuals!=null)rankVisuals.refresh();
            if(bossBars!=null)bossBars.refresh();
        });
        if(regionManager!=null)regionManager.setBoundaryValidator(border::permits);
        getServer().getPluginManager().registerEvents(battlePass,this);
        getServer().getPluginManager().registerEvents(battlePass.menu(),this);
        var rewardsInbox=rewardsInboxMenu=new pl.lokos.core.pass.RewardsInboxMenu(this,inbox,battlePass,
                player->persistentModulesReady&&player.isOnline()&&
                        (sessionGate==null||sessionGate.authenticated(player.getUniqueId())));
        getServer().getPluginManager().registerEvents(rewardsInbox,this);
        if(mailbox!=null){
            // What waits in /odbierz for more than 24 h comes back as a message in /mailbox.
            mailboxReminders=new pl.lokos.core.pass.InboxReminders(mailbox,id->{
                var keys=inbox.pending(id);
                var items=battlePass.pendingItems(id);
                var cash=dailyRewards==null?java.util.concurrent.CompletableFuture.completedFuture(java.util.List.<pl.lokos.core.daily.DailyRewardRepository.Cash>of()):dailyRewards.pendingCash(id);
                return keys.thenCombine(items,(k,i)->k.stream().mapToInt(pl.lokos.core.rewards.KeyInbox.Pending::amount).sum()+i.size())
                        .thenCombine(cash,(sum,c)->sum+c.size());
            },p->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId()));
        }
        battlePass.setInboxOpener(player->rewardsInbox.open(player,0));
        rewardsInbox.setDailyRewards(dailyRewards);
        // Disco nick / Disco armor bought with a Premium rank wait here (RankPerks).
        rewardsInbox.setRankPerks(new pl.lokos.core.premium.RankPerks(database),
                player->{if(cosmeticService!=null)cosmeticService.reload(player);});
        if(rankManager!=null){
            // Premium Pro includes the pass Premium track; refresh the cached pass progress when ranks change.
            var passCache=battlePass;
            rankManager.addChangeListener(snapshot->{for(Player online:getServer().getOnlinePlayers())passCache.refresh(online.getUniqueId());});
        }
        dailyRewards.setInbox(player->rewardsInbox.open(player,0));
        rewardsInbox.setGhasts(player->{if(ghasts!=null)ghasts.openBags(player);});
        rewardsInbox.setPreparation(player->ghasts==null?java.util.concurrent.CompletableFuture.completedFuture(null):ghasts.prepareInbox(player));
        commandModules.register(this,"odbierz",new ClaimKeysCommand(rewardsInbox).withDeaths(player->{
            if(deathPickups==null)pl.lokos.core.helpers.Messages.info(player,"Odbiór po śmierci jest teraz niedostępny.");else deathPickups.open(player);
        },player->deathPickups==null?0:deathPickups.waiting(player.getUniqueId()).size()));
        // /przepustka is an alias declared in CommandCatalog, so register only once.
        commandModules.register(this,"karnet",
                new pl.lokos.core.commands.player.BattlePassCommand(battlePass));
        commandModules.register(this,"karnetadmin",
                new pl.lokos.core.commands.admin.BattlePassAdminCommand(battlePass,rankManager));
        getServer().getPluginManager().registerEvents(events,this);
        getServer().getPluginManager().registerEvents(seasonEvents,this);
        getServer().getPluginManager().registerEvents(seasonEvents.eggs(),this);
        getServer().getPluginManager().registerEvents(seasonEvents.seasonal(),this);
        getServer().getPluginManager().registerEvents(
                new pl.lokos.core.items.EventRelicAbilities(events,specialItems),this);
        getServer().getPluginManager().registerEvents(events.meteors(),this);
        getServer().getPluginManager().registerEvents(events.elites(),this);
        getServer().getPluginManager().registerEvents(events.eggs(),this);
        getServer().getPluginManager().registerEvents(
                new pl.lokos.core.events.EasterBasketMenu(this,events,specialItems),this);
        getServer().getPluginManager().registerEvents(events.contracts(),this);
        getServer().getPluginManager().registerEvents(events.seasonal(),this);
        getServer().getPluginManager().registerEvents(events.fishingDepths(),this);
        getServer().getPluginManager().registerEvents(new pl.lokos.core.events.FishingCollectionMenu(events),this);
        var afkMenu=new pl.lokos.core.crates.AfkMenu(this,crates);
        getServer().getPluginManager().registerEvents(afkMenu,this);
        var afkCommand=new pl.lokos.core.commands.player.AfkCommand(afkMenu);
        commandModules.register(this,"afk",afkCommand);
        getServer().getPluginManager().registerEvents(afkCommand,this);
        // Visual AFK-zone slime blocks gently lift stationary players;
        // does not alter rewards, protection or slime physics elsewhere.
        var afkSlime=new pl.lokos.core.crates.AfkSlimeBounce(
                this,crates,sessionGate::authenticated);
        getServer().getPluginManager().registerEvents(afkSlime,this);
        afkSlime.start();
        getServer().getPluginManager().registerEvents(crates,this);
        getServer().getPluginManager().registerEvents(crateBattles,this);
        getServer().getPluginManager().registerEvents(crafting,this);
        getServer().getPluginManager().registerEvents(crafting.tracker(),this);
        glideDamage=new pl.lokos.core.combat.GlideDamageGuard(this);
        getServer().getPluginManager().registerEvents(border,this);
        getServer().getPluginManager().registerEvents(plots,this);
        getServer().getPluginManager().registerEvents(abyss,this);
        getServer().getPluginManager().registerEvents(netherAdmission,this);
        getServer().getPluginManager().registerEvents(abyssHolograms,this);
        getServer().getPluginManager().registerEvents(abyssGui,this);
        getServer().getPluginManager().registerEvents(abyssGuideGui,this);
        getServer().getPluginManager().registerEvents(new PlotChatListener(this,plots),this);
        var plotAdmin=new pl.lokos.core.plots.PlotAdminMenu(this,plots);
        getServer().getPluginManager().registerEvents(plotAdmin,this);plots.setAdminOpener(plotAdmin::card);
        commandModules.register(this,"dzialkaadmin",new pl.lokos.core.plots.PlotAdminCommand(plots,plotAdmin));
        commandModules.register(this,"dzialka",new PlotCommand(plots,cosmetics)
                .treasury((player,amount,deposit)->{if(industryService!=null)industryService.treasury().command(player,amount,deposit);}));
        buildTools=new pl.lokos.core.build.BuildTools(this);
        getServer().getPluginManager().registerEvents(buildTools,this);
        commandModules.register(this,"buduj",buildTools);
        // Core access is checked in the isolated lobby and again before world activation.
        pl.lokos.core.moderation.ModerationService moderation=
                new pl.lokos.core.moderation.ModerationService(this,database,rankManager);
        lobbyModeration=moderation;
        if(sessionGate!=null){
            moderation.setBanLobby(sessionGate::banned);
            commandModules.register(this,"lobby",new pl.lokos.core.commands.player.LobbyCommand(sessionGate,this::lobbyTravelBlocked));
            if(whitelistService!=null){
                whitelistService.setLobbyAdmission(()->true,id->false);
                if(networkModeSessions!=null)whitelistService.setNetworkMembership(networkModeSessions::listed);
                whitelistService.setStaffPass(id->maintenanceStaff(id,getServer().getOfflinePlayer(id).isOp()));
            }
            if(editionService!=null)editionService.setLobbyAdmission(()->true,id->false);
        }
        if(antiCheat!=null){
            antiCheat.setModeration(moderation);
            if(privateMessages!=null)antiCheat.setPrivateMessages(privateMessages.staffSwitch);
            if(teleportSwitch!=null)antiCheat.setTeleportRequests(teleportSwitch);
            moderation.setAutomaticSanctionsAllowed(()->antiCheat.settings().automaticBansEnabled()
                    &&antiCheat.state().enabled()
                    &&antiCheat.packetFlySettings().enforcementEnabled());
            moderation.setPacketIpSanctionsEnabled(()->antiCheat.packetFlySettings().enforcementEnabled()
                    &&antiCheat.packetIpBansEnabled());
            moderation.setAntiCheatForgiveSink(antiCheat::pardon);
            antiCheat.setSanctionEligibility(id->sessionGate!=null&&sessionGate.authenticated(id)
                    &&!sessionGate.locked(id)
                    &&(staffChecks==null||!staffChecks.restricted(id)));
            // Embedded PacketEvents; no external anticheat or second ban ledger.
            packetFlyEngine.attach(database,antiCheat);
            antiCheat.setPacketFlyEngine(packetFlyEngine);
            getServer().getPluginManager().registerEvents(packetFlyEngine,this);
        }
        if(packetGuard!=null){packetGuard.setBanSink(incident->
                antiCheat!=null&&antiCheat.packetFlySettings().enforcementEnabled()
                ?moderation.banPacketAddress(incident)
                :java.util.concurrent.CompletableFuture.completedFuture(false));moderation.setPacketUnbanSink(packetGuard::forgiveAddress);}
        getServer().getPluginManager().registerEvents(moderation,this);
        var staffCheckLedger=new pl.lokos.core.moderation.StaffCheckRepository(database);
        if(chatManager!=null)chatManager.setMuteAudit((actor,victim)->
                staffCheckLedger.recordMute(actor,victim).exceptionally(error->{
                    getLogger().warning("Nie zapisano statystyki wyciszenia: "+error);
                    return null;
                }));
        staffChecks=new pl.lokos.core.moderation.StaffCheckService(
                this,regionManager,rankManager,combat,bossBars,moderation,sessionGate,null,
                database);
        getServer().getPluginManager().registerEvents(staffChecks,this);
        if(regionTeleports!=null)staffChecks.setCancelQueuedTeleport(
                player->regionTeleports.cancel(player,false));
        if(staffManager!=null)staffManager.setStaffChecks(staffChecks);
        if(privateMessages!=null)privateMessages.setStaffChecking(staffChecks::restricted);
        if(notifications!=null)notifications.setStaffChecking(staffChecks::restricted);

        // The original announcement predicate already asks NotificationService,
        // which now suppresses active checks AND preserves personal opt-outs.
        if(rankVisuals!=null){
            rankVisuals.setStaffCheck(staffChecks::restricted);
            staffChecks.setVisualRefresh(rankVisuals::refresh);
        }
        if(bossBars!=null)bossBars.setStaffCheck(staffChecks::restricted);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("moderation.staff-check",staffChecks::tick),20L,20L);
        if(antiCheat!=null)antiCheat.setStaffChecks(staffChecks);
        // Standalone /sprawdz is intentionally removed; use /ac sprawdz instead.
        commandModules.register(this,"pomocnik",
                new pl.lokos.core.commands.mod.StaffCheckCommand.Helpers(staffChecks));
        commandModules.register(this,"przyznaje",
                new pl.lokos.core.commands.mod.StaffCheckCommand.Confess(staffChecks));
        // Standalone /ban, /unban and /banlist are intentionally removed: use /ac ban, /ac unban and /ac bany.
        // Every death is archived; staff may request an audited rollback with player consent.
        // Optional escrow separately preserves custody of suppressed death drops.
        var deathRecords=new pl.lokos.core.backup.DeathRecordRepository(database);
        // Optional, read-only remains never alter drops or existing backup leases.
        try {
            deathRemains=new pl.lokos.core.backup.DeathRemainsService(
                    this,getDataFolder().toPath(),database,deathRecords);
            deathRemains.setAuthenticated(id->sessionGate!=null&&sessionGate.authenticated(id));
            getServer().getPluginManager().registerEvents(deathRemains,this);
            deathRemains.ready().whenComplete((ignored,error)->{
                if(error!=null)getLogger().log(java.util.logging.Level.SEVERE,
                        "Pozostałości zgonów wyłączone: nie odczytano stanu SQL.",error);
            });
        }catch(IOException error){
            deathRemains=null;
            getLogger().log(java.util.logging.Level.WARNING,
                    "Nie uruchomiono pozostałości zgonów; podstawowy backup działa.",error);
        }
        try {
            deathLoot=new pl.lokos.core.backup.DeathLootService(this,getDataFolder().toPath(),database);
            getServer().getPluginManager().registerEvents(deathLoot,this);
            if(deathRemains!=null)deathRemains.setLoot(deathLoot);
            // What nobody takes from a head goes to the spawn treasure chest, never onto the ground.
            deathLoot.setTreasureChest(lostFound);
            deathLoot.ready().whenComplete((ignored,error)->{
                if(error!=null)getLogger().log(java.util.logging.Level.SEVERE,
                        "Łup z głów wyłączony: nie odczytano stanu SQL (przedmioty wypadają na ziemię).",error);
            });
        }catch(IOException error){
            deathLoot=null;
            getLogger().log(java.util.logging.Level.WARNING,
                    "Nie uruchomiono łupu z głów; przedmioty po śmierci wypadają na ziemię.",error);
        }
        // Admin diagnostics are read-only and count only loaded PDC-tagged renders.
        commandModules.register(this,"glowkadiag",
                new io.papermc.paper.command.brigadier.BasicCommand(){
                    @Override public void execute(
                            io.papermc.paper.command.brigadier.CommandSourceStack source,String[] args){
                        if(deathRemains==null){
                            pl.lokos.core.helpers.Messages.error(source.getSender(),
                                    "Pozostałości po śmierci są niedostępne.");return;
                        }
                        deathRemains.diagnostic(source.getSender(),args);
                    }
                    @Override public java.util.Collection<String> suggest(
                            io.papermc.paper.command.brigadier.CommandSourceStack source,String[] args){
                        return args.length<=1&&source.getSender() instanceof org.bukkit.entity.Player player
                                &&player.hasPermission("core.backup.admin")?pl.lokos.core.helpers.Suggest.players(player):java.util.List.of();
                    }
                });
        var backupMenu=new pl.lokos.core.backup.BackupHistoryMenu(
                this,deathRecords,rankManager);
        getServer().getPluginManager().registerEvents(backupMenu,this);
        try {
            var deathEscrow=new pl.lokos.core.backup.DeathEscrowReceipt(
                    getDataFolder().toPath());
            // Claims are available only for operator-enabled escrow, never for
            // ordinary ground drops. SQL reservation shares the backup mutex.
            var claimRepository=new pl.lokos.core.backup.DeathRemainsClaimRepository(database);
            var claimService=new pl.lokos.core.backup.DeathRemainsClaimService(
                    this,deathRecords,deathEscrow,claimRepository);
            claimService.setAuthenticated(id->sessionGate!=null&&sessionGate.authenticated(id));
            backupMenu.setRemainsClaims(claimRepository);
            if(deathRemains!=null){
                if(lostFound!=null)deathRemains.setLostFound(lostFound,deathEscrow);
                deathRemains.setClaims(claimService);
                deathPickups=new pl.lokos.core.backup.DeathPickupService(this,getDataFolder().toPath(),database,claimService,
                        at->{var spawn=regionManager.mainSpawn();return spawn==null||at.getWorld()!=null
                                &&spawn.contains(at.getWorld().getUID(),at.getBlockX(),at.getBlockZ());},
                        id->sessionGate!=null&&sessionGate.authenticated(id));
                deathPickups.setLoot(deathLoot);
                deathRemains.setPickups(deathPickups);
                getServer().getPluginManager().registerEvents(deathPickups,this);
                // Read unresolved claims only after the SQL documents are ready.
                deathRemains.ready().thenRun(()->{
                    claimService.warnUnresolved();
                    claimService.reconcileDisplayedHeads();
                });
            }
            var deathCapture=new pl.lokos.core.backup.DeathCaptureListener(
                    this,deathRecords,deathEscrow);
            // Without a head nobody could reach the items, so the loot needs the remains module too.
            if(deathRemains!=null)deathCapture.setLoot(deathLoot);
            if(deathRemains!=null){
                deathCapture.setHeadPlacement(deathRemains::place);
                deathCapture.setEmptyKillTitle(deathRemains::emptyDeath);
                deathCapture.setCommitted(record->deathRemains.recorded(
                        record.capture(),record.at(),record.escrowed(),record.skin(),
                        record.reason()));
            }
            getServer().getPluginManager().registerEvents(deathCapture,this);
            var backupRestore=new pl.lokos.core.backup.BackupRestoreService(
                    this,deathRecords,deathEscrow,backupMenu::allowed);
            if(deathRemains!=null)
                backupRestore.onDeathReserved(deathRemains::hideAdministrativelyReserved);
            backupRestore.setAuthenticated(id->sessionGate!=null&&sessionGate.authenticated(id));
            backupMenu.setRestorer(backupRestore);
            getServer().getPluginManager().registerEvents(backupRestore,this);
            getServer().getScheduler().runTaskTimerAsynchronously(
                    this,()->deathEscrow.reconcile(deathRecords),80L,1200L);
            getLogger().info("Backup escrow death-drop capture: "+
                    (pl.lokos.core.config.GeneralConfig.active().backupEscrowDropCapture()?
                            "ENABLED (normal death item drops are safely escrowed)":
                            "DISABLED (normal death drops remain unchanged)"));
        } catch(java.io.IOException error){
            var deathCapture=new pl.lokos.core.backup.DeathCaptureListener(
                    this,deathRecords);
            // Without a head nobody could reach the items, so the loot needs the remains module too.
            if(deathRemains!=null)deathCapture.setLoot(deathLoot);
            if(deathRemains!=null){
                deathCapture.setHeadPlacement(deathRemains::place);
                deathCapture.setEmptyKillTitle(deathRemains::emptyDeath);
                deathCapture.setCommitted(record->deathRemains.recorded(
                        record.capture(),record.at(),record.escrowed(),record.skin(),
                        record.reason()));
            }
            getServer().getPluginManager().registerEvents(deathCapture,this);
            getLogger().log(java.util.logging.Level.SEVERE,
                    "Backup escrow unavailable; death history stays READ_ONLY.",error);
        }
        pl.lokos.core.backup.FullInventoryBackups fullBackups=null;
        try{
            fullBackups=new pl.lokos.core.backup.FullInventoryBackups(this,database,backupMenu::allowed,
                    id->sessionGate!=null&&sessionGate.authenticated(id),()->editionService.snapshot().edition());
            getServer().getPluginManager().registerEvents(fullBackups,this);
            getServer().getScheduler().runTaskTimer(this,fullBackups::periodic,600L,6000L);
        }catch(IOException error){getLogger().log(java.util.logging.Level.SEVERE,"Pełne backupy niedostępne.",error);}
        commandModules.register(this,"backup",new pl.lokos.core.backup.BackupCommand(backupMenu,fullBackups));
        // Owner-only signed RTP block picker and live SQL pad registry.
        var rtpPads=new pl.lokos.core.rtp.RtpPadRepository(database);
        var rtpMenu=new pl.lokos.core.rtp.RtpAdminMenu(this,rtpPads,rankManager);
        getServer().getPluginManager().registerEvents(rtpMenu,this);
        pl.lokos.core.rtp.RtpPadItemService rtpItems=null;
        try {
            byte[] secret=pl.lokos.core.rtp.RtpPadSigningKey.loadOrCreate(
                    getDataFolder().toPath());
            try {
                rtpItems=new pl.lokos.core.rtp.RtpPadItemService(
                        this,rtpPads,regionManager,plots,secret,
                        player -> rtpMenu.allowed(player)
                                && (sessionGate==null
                                    || !sessionGate.locked(player.getUniqueId())));
                rtpMenu.setIssuer(rtpItems);
                // Both modules receive clones of the exact SAME key snapshot.
                var rtpTransfers=new pl.lokos.core.rtp.RtpTransferService(
                        this,rtpPads,regionManager,plots,secret,
                        player -> sessionGate==null
                                || !sessionGate.locked(player.getUniqueId()),
                        new pl.lokos.core.rtp.RtpTransferJournal(database));
                getServer().getPluginManager().registerEvents(rtpItems,this);
                getServer().getPluginManager().registerEvents(rtpTransfers,this);
                rtpTransferService=rtpTransfers;
                var rtpLabels=new pl.lokos.core.rtp.RtpPadHolograms(
                        this,rtpPads,secret);
                rtpLabels.setGroupActivator(rtpTransfers::autoGroup);
                rtpLabels.setEligibility(p->sessionGate.authenticated(p.getUniqueId()));
                getServer().getPluginManager().registerEvents(rtpLabels,this);
                getServer().getScheduler().runTaskTimer(
                        this,rtpLabels::refresh,60L,200L);
                // Live participant counter while the countdown is five seconds.
                // Uses the signed SQL pad cache; no once-per-second SQL polling.
                getServer().getScheduler().runTaskTimer(
                        this,rtpLabels::refreshCounters,80L,20L);
            } finally {
                java.util.Arrays.fill(secret,(byte)0);
            }
        } catch(java.io.IOException keyError) {
            // Never rotate malformed/unreadable keys. Existing signed pads
            // stay intact, but issuance and placement fail closed.
            getLogger().log(java.util.logging.Level.SEVERE,
                    "RTP pad signing disabled: check private HMAC key",keyError);
        }
        var rtpAdmin = new pl.lokos.core.rtp.RtpAdminCommand(rtpMenu,rtpItems);
        var publicRtp = new pl.lokos.core.rtp.PublicRtpCommand(this,database,
                new pl.lokos.core.rtp.RtpLiveLandingValidator(regionManager,plots),canTravel,rtpAdmin,
                id -> rtpTransferService!=null && rtpTransferService.busy(id));
        if(rtpTransferService!=null)rtpTransferService.setOtherTransfer(publicRtp::busy);
        getServer().getPluginManager().registerEvents(publicRtp,this);
        commandModules.register(this,"rtp",publicRtp);
        commandModules.register(this,"rtpadmin",rtpAdmin);
        commandModules.register(this,"otchlan",new AbyssCommand(abyss,abyssReactors,abyssGui,rankManager,abyssHolograms));
        // /hologram jest rejestrowane razem z nowymi hologramami (HologramRouter), niżej.
        RankingsCommand playerRankings=new RankingsCommand(plots,database,this);
        plots.setUnifiedTopHub(playerRankings::open);
        commandModules.register(this,"topki",playerRankings);
        try{
            topAreas=services.register(pl.lokos.core.rankings.TopAreaService.class,new pl.lokos.core.rankings.TopAreaService(this,database,plots,rankManager,skinService,cosmetics,id->sessionGate!=null&&sessionGate.authenticated(id)));
            getServer().getPluginManager().registerEvents(topAreas,this);
            var placement=new pl.lokos.core.rankings.TopAreaMenu(this,topAreas,rankManager,specialItems,id->sessionGate!=null&&sessionGate.authenticated(id));
            playerRankings.withPlacement(placement);
            getServer().getPluginManager().registerEvents(placement,this);
        }catch(IOException error){throw new IllegalStateException("Nie uruchomiono stref topki",error);}
        getServer().getPluginManager().registerEvents(playerRankings.menu(),this);
        plots.refreshTopCache();
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("abyss.odliczanie",()->{
            if(persistentModulesReady){
                abyss.tick();
                netherAdmission.tick();
                abyssGui.refreshNetherStatus();
                abyssHolograms.tick();
                if(deathRemains!=null)deathRemains.tick();
            }
        }),20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("events.odliczanie",()->{
                    if(persistentModulesReady){events.tick();seasonEvents.tick();}
                }),20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("events.kalendarz",()->{
                    if(persistentModulesReady)rotation.tick();
                }),20L,1200L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("skrzynie.hologramy",()->{
                    if(persistentModulesReady)crates.tick();
                }),20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("skrzynie.particle",()->{
                    if(persistentModulesReady)crates.particleTick();
                }),20L,4L);
        getServer().getScheduler().runTaskTimer(this,()->{
            if(persistentModulesReady&&crateBattles!=null)crateBattles.tick();
        },20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("granica.inicjalizacja",border::bootstrap),20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("granica.aktywnosc",border::tick),20L,1200L);
        getServer().getScheduler().runTaskTimer(this,
                border::tickDisplay,20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("crafting.namierzanie",crafting::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("dzialki.odnowienia",()->{
                    if(persistentModulesReady)plots.tick();
                }),200L,400L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("dzialki.granice",plots::borderVisualTick),10L,10L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("dzialki.topki",plots::refreshTopCache),1200L,1200L);
        getServer().getScheduler().runTaskTimer(this,
                monitoring.measured("bossbary.priorytety",bossBars::refresh),20L,20L);
        exploration=new pl.lokos.core.border.ExplorationService(this,database,id->sessionGate!=null&&sessionGate.authenticated(id));
        getServer().getPluginManager().registerEvents(exploration,this);
        worldAtlas=new pl.lokos.core.border.WorldAtlasService(this,border,exploration,database,
                id->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(id)
                        &&(staffChecks==null||!staffChecks.restricted(id)));
        worldAtlas.setPackReady(player->eventResourcePack!=null&&eventResourcePack.modelsReady(player));
        worldAtlas.setBossBars(bossBars);
        var milestones=new pl.lokos.core.border.ExplorationMilestones(this,database);
        exploration.setCartographer(id->quests!=null&&quests.employed(id,pl.lokos.core.quests.QuestCatalog.Patron.KARTOGRAF));
        exploration.setSurvivalWorld(worldAtlas::world);
        if(regionManager!=null)exploration.setSpawnRegion(regionManager::mainSpawn);
        getServer().getScheduler().runTaskTimer(this,()->{var w=worldAtlas.world();if(w!=null)pl.lokos.core.rankings.TopRankingsQuery.explorationWorld(w.getUID());},100L,6000L);
        milestones.setWorld(()->{var w=worldAtlas.world();if(w!=null)pl.lokos.core.rankings.TopRankingsQuery.explorationWorld(w.getUID());return w==null?null:w.getUID();});
        exploration.onRemember((player,sector)->{
            worldAtlas.remembered(player,sector);
            milestones.discovered(player);
            if(armorSets!=null)armorSets.explored(player);
        });
        getServer().getPluginManager().registerEvents(worldAtlas,this);
        if(rtpTransferService!=null)rtpTransferService.setExploration(exploration);
        cushionSeats=new pl.lokos.core.region.CushionSeats(this,regionManager,id->sessionGate==null||sessionGate.locked(id));
        getServer().getPluginManager().registerEvents(cushionSeats,this);
        new CommandRegistry(this)
                .withDiscordAccounts(networkWalletClient==null?null:pl.lokos.core.votes.VoteWire.remoteLinks(networkWalletClient))
                .withMailbox(mailbox).withCosmetics(cosmetics).withRotation(rotation).withQuests(quests)
                .withDiagnostics(runtimeGovernor,performanceDiagnosticSimulation,consoleLogControl)
                .withVersions(versionManager).withSidebar(rankVisuals).withCareer(playerCareer)
                .withEdition(editionService)
                .withModules(commandModules)
                .register(configurations.commands(), database,
                repository, playerData, rankManager, rankMenus, monitoring, reloadService,
                chatManager,privateMessages,staffManager,inventoryAudit,
                specialItems,specialItemMenu,antiCheat,events,crates,border,crafting);
        MarketMenu sharedMarketMenu = null;
        if(database!=null&&economy!=null&&specialItems!=null){
            marketService=new MarketService(this,new MarketRepository(database),
                    economy,sessionGate,specialItems);
            marketService.setMonitoring(monitoring);
            if(networkWalletMirror!=null)marketService.setNetworkPay(networkWalletMirror::transfer);
            if(networkWalletClient!=null)marketService.setDiscord(post->networkWalletClient.publishMarket(post).exceptionally(error->false));
            if(networkWalletClient!=null&&networkModeSessions!=null)
                new pl.lokos.core.network.wallet.ModeMarketBuys(this,networkWalletClient,marketService,()->persistentModulesReady&&networkModeSessions.ready());
            if(abyss!=null)marketService.setAbyssItems(abyss.items());
            sharedMarketMenu = new MarketMenu(this,marketService);
            buildingShop=new pl.lokos.core.market.BuildingShopService(this,marketService,economy);
            buildingShopMenu=new pl.lokos.core.gui.market.BuildingShopMenu(this,marketService,sharedMarketMenu,buildingShop);
            sharedMarketMenu.setBuildingShop(buildingShopMenu);
            spawnerService=new pl.lokos.core.production.SpawnerService(this,database,economy,marketService,plots,canTravel);
            buildingShopMenu.setSpawnerShop(spawnerService);
            getServer().getPluginManager().registerEvents(spawnerService,this);
            getServer().getScheduler().runTaskTimer(this,spawnerService::tick,20L,10L);
            rawStoneService=new pl.lokos.core.production.RawStoneService(this,database,plots,specialItems,marketService,economy,canTravel);
            plots.rawStoneUpgrades(rawStoneService);
            deviceModels=new pl.lokos.core.production.DeviceModels(this,player->eventResourcePack!=null&&eventResourcePack.modelsReady(player));
            rawStoneService.models(deviceModels);
            getServer().getPluginManager().registerEvents(rawStoneService,this);
            getServer().getScheduler().runTaskTimer(this,rawStoneService::tick,20L,2L);
            industryService=new pl.lokos.core.production.IndustryService(this,plots,specialItems,economy,()->marketOrders,rawStoneService,spawnerService,canTravel);
            getServer().getPluginManager().registerEvents(industryService,this);
            getServer().getPluginManager().registerEvents(new pl.lokos.core.production.DeviceJobSites(this),this);
            getServer().getPluginManager().registerEvents(new pl.lokos.core.market.VillagerEmeraldLimit(),this);
            getServer().getPluginManager().registerEvents(buildingShopMenu,this);
            getServer().getPluginManager().registerEvents(marketService,this);
            getServer().getPluginManager().registerEvents(sharedMarketMenu,this);
            try{
                marketOrders=new pl.lokos.core.market.MarketOrdersService(this,database,economy,marketService);
                var ordersMenu=new pl.lokos.core.gui.market.MarketOrdersMenu(this,marketOrders,sharedMarketMenu);
                marketOrdersMenu=ordersMenu;
                sharedMarketMenu.setOrders(ordersMenu);
                buildingShopMenu.setRotation(ordersMenu::openDemand);ordersMenu.setShop(buildingShopMenu::open);
                getServer().getPluginManager().registerEvents(ordersMenu,this);
            }catch(java.io.IOException failure){
                getLogger().log(java.util.logging.Level.SEVERE,"Zamówienia kupna: nie wczytano pliku.",failure);
            }
            commandModules.register(this,"market",new MarketCommand(marketService,sharedMarketMenu));
            commandModules.register(this,"sklep",new pl.lokos.core.commands.player.ShopCommand(marketService,buildingShopMenu,()->marketOrdersMenu));
            commandModules.register(this,"wystaw",new SellCommand(marketService));
            coinflipService=services.register(pl.lokos.core.market.CoinflipService.class,
                    new pl.lokos.core.market.CoinflipService(this,economy,sessionGate));
            coinflipService.setShownName(player->cosmetics!=null&&cosmetics.incognito(player.getUniqueId())?cosmetics.look(player.getUniqueId()).alias():player.getName());
            coinflipService.setPlace(player->{
                var spawn=regionManager==null?null:regionManager.mainSpawn();var at=player.getLocation();
                return spawn==null||spawn.contains(at.getWorld().getUID(),at.getBlockX(),at.getBlockZ());
            });
            coinflipService.setTableNotice((player,stake)->{
                if(notifications==null)return;
                String owner=cosmetics!=null&&cosmetics.incognito(player.getUniqueId())?cosmetics.look(player.getUniqueId()).alias():player.getName();
                notifications.broadcast(pl.lokos.core.notifications.NotificationPreferences.Category.COINFLIP,viewer->
                        pl.lokos.core.helpers.ChatCard.titled("Coinflip").accent(pl.lokos.core.helpers.ChatCard.TIP).icon(viewer,"[moneta]").subject(owner)
                                .line("Czeka na spawnie na rywala: &#FFE47A"+EconomyManager.format(stake)+" $ &#BBC8D7• "+pl.lokos.core.helpers.ChatCard.LINK+"/coinflip").build());
            });
            coinflipService.setWinNotice((player,amount,rival)->{
                if(notifications==null||amount<500_00L)return;
                String winner=cosmetics!=null&&cosmetics.incognito(player.getUniqueId())?cosmetics.look(player.getUniqueId()).alias():player.getName();
                notifications.broadcast(pl.lokos.core.notifications.NotificationPreferences.Category.COINFLIP,viewer->
                        pl.lokos.core.helpers.ChatCard.titled("Coinflip").accent(pl.lokos.core.helpers.ChatCard.TIP).icon(viewer,"[moneta]").subject(winner)
                                .line("Wygrana: &#89E5B0+"+EconomyManager.format(amount)+" $ &#BBC8D7• "+(rival.equals("bank")?"gra z bankiem":"rywal: "+rival)).build());
            });
            getServer().getPluginManager().registerEvents(coinflipService,this);
            if(rankVisuals!=null)
                rankVisuals.setMoneyDisplay(coinflipService::presentedMoney);
            commandModules.register(this,"coinflip",
                    new pl.lokos.core.commands.player.CoinflipCommand(coinflipService));
            // All fees were written atomically by MarketRepository V63.
            // The daily winner and fees are settled together through EconomyManager.
            var piggybank=services.register(pl.lokos.core.market.PiggybankService.class,
                    new pl.lokos.core.market.PiggybankService(
                            this,new pl.lokos.core.market.PiggybankRepository(database),
                            economy,regionManager,rankManager,sessionGate,bossBars));
            piggybank.setDiscordFeed(this::publishDiscordGameEvent);
            piggybank.setModelAudience(player->eventResourcePack!=null&&eventResourcePack.modelsReady(player));
            marketService.onFeeCommitted(piggybank::deposit);
            coinflipService.onLossCommitted(piggybank::deposit);
            piggybank.setPublicIdentity(id->{
                Player found=Bukkit.getPlayer(id);
                return (cosmetics==null||!cosmetics.incognito(id))
                        &&(staffManager==null||found==null||!staffManager.vanished(found));
            });
            getServer().getPluginManager().registerEvents(piggybank,this);
            commandModules.register(this,"skarbonka",
                    new pl.lokos.core.commands.admin.PiggybankCommand(piggybank));
            getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("rynek.skarbonka",piggybank::tick),60L,20L);
            getServer().getScheduler().runTaskTimer(this,piggybank::particleTick,60L,4L);
            // The bank of the server: a safe with the balance above it, scheduled top-ups every 2-5 days, /bank for admins.
            bankSafe=new pl.lokos.core.market.BankSafeService(this,economy,coinflipService,piggybank::admin);
            bankSafe.setDiscordFeed(this::publishDiscordGameEvent);
            bankSafe.setModelAudience(player->eventResourcePack!=null&&eventResourcePack.modelsReady(player));
            coinflipService.onSettled(bankSafe::refreshSoon);
            getServer().getPluginManager().registerEvents(bankSafe,this);
            commandModules.register(this,"bank",
                    new pl.lokos.core.commands.admin.BankCommand(bankSafe,piggybank::admin));
        }
        if(database!=null&&events!=null){
            try{
                weeklyCycle=new pl.lokos.core.events.WeeklyCycleService(this,database);
                weeklyCycle.setDiscordFeed(this::publishDiscordGameEvent);
                weeklyCycle.setSources(()->economy,()->spawnZone,()->plots,()->raids,()->marketOrders);
                var hub=new pl.lokos.core.events.EventsHubMenu(this,events,weeklyCycle);
                java.util.function.Predicate<Player> eventStaff=player->pl.lokos.core.security.CoreAccess.allowed(player,rankManager,"core.event.admin",true);
                hub.setStaff(eventStaff);
                if(abyss!=null){
                    var control=services.register(pl.lokos.core.events.AbyssControlMenu.class,
                            new pl.lokos.core.events.AbyssControlMenu(this,abyss,eventStaff,hub::open));
                    getServer().getPluginManager().registerEvents(control,this);
                    events.setAbyssControl(new pl.lokos.core.events.EventManager.AbyssControl(){
                        private pl.lokos.core.abyss.NetherAdmissionController gate(org.bukkit.command.CommandSender staff){
                            var gate=abyss.netherAdmission();
                            if(gate==null)pl.lokos.core.helpers.Messages.error(staff,"Otchłań nie jest jeszcze gotowa. Spróbuj za chwilę.");
                            return gate;
                        }
                        @Override public void menu(Player staff){control.open(staff);}
                        @Override public void open(org.bukkit.command.CommandSender staff,java.time.Duration time){
                            var gate=gate(staff);
                            if(gate!=null)gate.acknowledge(staff,time==null?gate.mode(pl.lokos.core.abyss.NetherScheduleService.Mode.OPEN):gate.openFor(time));
                        }
                        @Override public void close(org.bukkit.command.CommandSender staff){
                            var gate=gate(staff);
                            if(gate!=null)gate.acknowledge(staff,gate.closeNow());
                        }
                    });
                }
                eventHubMenu=hub;
                if(bankSafe!=null)hub.setBank(bankSafe::nowLines,bankSafe::dayLines);
                if(sharedMarketMenu!=null&&sharedMarketMenu.orders()!=null){
                    var ordersMenu=sharedMarketMenu.orders();
                    hub.setDemand(ordersMenu::openDemand);
                }
                getServer().getPluginManager().registerEvents(hub,this);
                events.setHub(hub::open);
            }catch(java.io.IOException failure){
                getLogger().log(java.util.logging.Level.SEVERE,"Tydzień RawCraft: nie wczytano pliku.",failure);
            }
        }
        if(database!=null&&economy!=null&&rankManager!=null&&crates!=null&&crafting!=null){
            try{
                npcShop=new NpcShop(this,getDataFolder().toPath(),
                        economy,rankManager,crates,sessionGate,database);
                npcService=new NpcService(this,new NpcRepository(database),
                        npcShop,sessionGate,crafting,crates);
                npcShop.onPurchaseCommitted(npcService::shopPurchaseCommitted);
                if(worldAtlas!=null&&borderMapMenu!=null){
                    npcMapBoard=new pl.lokos.core.border.NpcMapBoard(this,npcService,worldAtlas,borderMapMenu::open);
                    if(packetFlyEngine!=null)packetFlyEngine.setPrivateUiEntity(npcMapBoard::ownsPacketEntity);
                    npcService.setMapMenu(npcMapBoard::open);
                    var atlasPicker=borderMapMenu;var atlasService=worldAtlas;
                    // Board click -> /mapa centred on the pointed sector; the target is pinned only by clicking its tile.
                    npcMapBoard.setPicker((player,atlasX,atlasY)->{
                        var projection=atlasService.projection(player);
                        if(projection==null){atlasPicker.open(player);return;}
                        atlasPicker.openFocused(player,projection.sectorX(atlasX),projection.sectorZ(atlasY));
                    });
                    getServer().getPluginManager().registerEvents(npcMapBoard,this);
                }
                ghasts=new pl.lokos.core.ghast.GhastService(this,database,specialItems,economy,plots,regionManager,sessionGate,bossBars,npcService);
                specialItemMenu.setInbox(database,inbox,ghasts);
                ghasts.setRestricted(id->staffChecks!=null&&staffChecks.restricted(id));
                ghasts.setNotifications(notifications);
                ghasts.setCombat(combat);
                ghasts.setRecipes(player->{if(crafting!=null)crafting.openCategory(player,CraftingManager.GHAST_CATEGORY);});
                pl.lokos.core.ghast.WildDriedGhast.start(this);
                ghasts.setPublicName(id->cosmetics!=null&&cosmetics.incognito(id)?cosmetics.look(id).alias():java.util.Optional.ofNullable(Bukkit.getOfflinePlayer(id).getName()).orElse("Gracz"));
                npcService.setGhasts(ghasts);
                var kebabDialogue=new pl.lokos.core.npc.KebabDialogueService(this,npcService,sessionGate,economy,database);
                npcService.setKebab(kebabDialogue);
                getServer().getPluginManager().registerEvents(kebabDialogue,this);
                voucherRepository=new pl.lokos.core.vouchers.VoucherRepository(database);
                voucherService=new pl.lokos.core.vouchers.VoucherService(this,voucherRepository,economy,rankManager);
                crates.setVouchers(voucherService);
                var exchangeService=new pl.lokos.core.vouchers.ExchangeService(this,voucherRepository,voucherService,economy,
                        new pl.lokos.core.vouchers.ExchangeLedger(database),crates,specialItems);
                var transferService=new pl.lokos.core.vouchers.MoneyTransferService(this,voucherRepository,economy,
                        networkWalletMirror,id->sessionGate==null||sessionGate.authenticated(id));
                getServer().getPluginManager().registerEvents(voucherService,this);
                getServer().getPluginManager().registerEvents(exchangeService,this);
                exchangeService.setEvents(()->events==null?java.util.List.of():events.liveProgramme().stream().map(pl.lokos.core.events.EventProgramme.Live::type).toList());
                exchangeService.setPlace(player->{
                    var spawn=regionManager==null?null:regionManager.mainSpawn();var at=player.getLocation();
                    return spawn==null||spawn.contains(at.getWorld().getUID(),at.getBlockX(),at.getBlockZ());
                });
                commandModules.register(this,"wymiana",new pl.lokos.core.vouchers.ExchangeCommand(exchangeService));
                npcService.setExchange(exchangeService);
                var voucherCommand=new pl.lokos.core.vouchers.VoucherCommand(voucherService,rankManager,economy);
                commandModules.register(this,"voucher",voucherCommand);
                commandModules.register(this,"przelej",new pl.lokos.core.vouchers.TransferCommand(transferService));
                voucherService.start();exchangeService.start();transferService.start();
                cosmeticService=new pl.lokos.core.cosmetics.CosmeticService(this,voucherRepository);
                // Vanish (also spectator mode) hides every cosmetic of that player.
                cosmeticService.setConcealed(player->staffManager!=null&&staffManager.vanished(player));
                getServer().getPluginManager().registerEvents(cosmeticService,this);
                cosmeticPreview=new pl.lokos.core.cosmetics.CosmeticPreview(this);
                cosmeticPreview.setRefused(player->combat!=null&&combat.tagged(player.getUniqueId(),System.currentTimeMillis())
                        ||staffChecks!=null&&staffChecks.restricted(player.getUniqueId()));
                getServer().getPluginManager().registerEvents(cosmeticPreview,this);
                cosmeticService.setPreview(cosmeticPreview);
                cosmeticService.setFighting(id->combat!=null&&combat.tagged(id,System.currentTimeMillis()));
                if(npcService!=null)npcService.setWardrobe(cosmeticService::openWardrobe);
                if(rankListener!=null)rankListener.setDiscoNick(cosmeticService::discoNick);
                if(rankVisuals!=null){
                    rankVisuals.setDiscoNick(cosmeticService::discoNick);
                    rankVisuals.setCosmeticLift(cosmeticService::nameplateClearance);
                    cosmeticService.setOnChange(()->rankVisuals.refresh());
                }
                if(rankManager!=null)cosmeticService.setRankProvider(uuid->{var r=rankManager.snapshot().forPlayer(uuid);return r==null?null:r.name();});
                // Premium Pro wings: wearable only while the rank lasts; a rank change re-checks what is worn.
                if(rankManager!=null){
                    cosmeticService.setRankBound(uuid->pl.lokos.core.premium.PremiumBenefits.tier(uuid,rankManager).rankWings()
                            ?java.util.Set.of("wings_premium_pro"):java.util.Set.of());
                    var wornRecheck=cosmeticService;
                    rankManager.addChangeListener(snapshot->{for(Player online:getServer().getOnlinePlayers())wornRecheck.recheck(online);});
                }
                cosmeticService.start();
                // /media: requirements for everyone, the Media giveaway pack (only for other players).
                var mediaMenu=new pl.lokos.core.media.MediaMenu(this,rankManager,new pl.lokos.core.media.MediaRepository(database),voucherService,
                        p->persistentModulesReady&&p.isOnline()&&!p.isDead()&&(sessionGate==null||!sessionGate.locked(p.getUniqueId()))
                                &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId())));
                if(cosmetics!=null){var mediaCosmetics=cosmetics;mediaMenu.setHidden(mediaCosmetics::incognito);}
                getServer().getPluginManager().registerEvents(mediaMenu,this);
                commandModules.register(this,"media",new MediaCommand(mediaMenu));
                voucherCommand.setCosmetics(cosmeticService,()->database==null?null:pl.lokos.core.rankings.TopRankingsCache.shared(this,database));
                if(events!=null)events.setCosmeticAward(cosmeticService::grant);
                if(seasonEvents!=null)seasonEvents.setCosmeticAward(cosmeticService::grant);
                if(specialItemMenu!=null)specialItemMenu.setVouchers(voucherService);
                if(rewardsInboxMenu!=null)rewardsInboxMenu.setVouchers(voucherService);
                getServer().getPluginManager().registerEvents(ghasts,this);
                npcService.setConnectionDiagnostics(versionManager::playerDiagnostics);
                quests.integration(npcService,notifications,cosmetics);
                var timberTrader=new pl.lokos.core.quests.TimberTrader(this,economy,npcService,p->quests.canAct(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis()));
                getServer().getPluginManager().registerEvents(timberTrader,this);
                quests.setSupplyShop(timberTrader::open);
                timberTrader.setReturnToQuest((p,kind)->quests.npc(p,kind));
                timberTrader.setLocalAccess((p,kind)->{
                    var patron=pl.lokos.core.quests.QuestCatalog.Patron.parse(kind.id());
                    return patron!=null&&questTrophies!=null&&questTrophies.nearby(p,patron);
                });
                var forge=new pl.lokos.core.items.forge.ForgeService(this,specialItems,player->plots!=null&&plots.memberPlot(player)!=null,
                        player->player.isOnline()&&!player.isDead()&&(sessionGate==null||!sessionGate.locked(player.getUniqueId()))
                                &&(staffChecks==null||!staffChecks.restricted(player.getUniqueId())),npcService::list);
                if(abyss!=null)forge.setAbyssGear(item->abyss.items().gear(item));
                forge.setStarterCore(player->{if(crafting!=null)crafting.openStarterCore(player);});
                getServer().getPluginManager().registerEvents(forge,this);
                getServer().getScheduler().runTaskTimer(this,monitoring.measured("npc.kuznia",forge::ambient),100L,10L);
                npcService.setForge(forge::visit);
                npcService.setQuestConversation((p,kind)->kind==pl.lokos.core.npc.NpcKind.TARTAK?timberTrader.open(p):quests.npc(p,kind));
                npcService.setAbyssGuide(abyssGuideGui);
                if(abyss!=null)npcService.setAbyssGuideLocation(abyss::guideLocation);
                npcService.setMarketMenu(sharedMarketMenu);
                if(coinflipService!=null)npcService.setCoinflip(coinflipService);
                npcService.setBattles(crateBattles);
                npcService.setBattlePass(battlePass);
                npcService.setDailyRewards(dailyRewards::open);
                pl.lokos.core.events.EasterTraderMenu easterTrader=
                        new pl.lokos.core.events.EasterTraderMenu(this,events);
                getServer().getPluginManager().registerEvents(easterTrader,this);
                npcService.setEventTrader(events,easterTrader);
                npcService.setLeaderboardNames(id->cosmetics!=null&&cosmetics.incognito(id)?"Ukryty gracz":getServer().getOfflinePlayer(id).getName());
                pl.lokos.core.npc.PromoCodeService promoCodes=
                        new pl.lokos.core.npc.PromoCodeService(this,
                                new pl.lokos.core.npc.PromoCodeRepository(database),bossBars);
                npcShop.setPromotions(promoCodes);
                if(battlePass!=null)battlePass.setPromotions(promoCodes);
                promoCodes.setShop(npcShop);
                if(getServer().getPluginManager().getPermission(
                        pl.lokos.core.commands.player.PromoCodeCommand.OWNER_PERMISSION)==null)
                    getServer().getPluginManager().addPermission(new Permission(
                            pl.lokos.core.commands.player.PromoCodeCommand.OWNER_PERMISSION,
                            PermissionDefault.OP));
                commandModules.register(this,"kod",
                        new pl.lokos.core.commands.player.PromoCodeCommand(this,promoCodes,rankManager));
                promoCodes.refreshAnnouncement();
                npcShop.setBattlePass(battlePass);
                npcShop.setNotifications(notifications);
                if(crates!=null)crates.setKeyShop(npcShop::openKey);
                ItemCatalog itemCatalog=new ItemCatalog(this,specialItems,crates);
                itemCatalog.setRanks(rankManager);
                itemCatalog.setIssuer(specialItemMenu);
                if(abyss!=null)itemCatalog.setAbyss(abyss);
                if(sessionGate!=null)itemCatalog.setAuthBlocked(sessionGate::locked);
                getServer().getPluginManager().registerEvents(itemCatalog,this);
                if(armorSets!=null){
                    var setMenu=new pl.lokos.core.items.ArmorSetMenu(this,armorSets,specialItems,itemCatalog);
                    getServer().getPluginManager().registerEvents(setMenu,this);itemCatalog.setSets(setMenu::open);
                }
                commandModules.register(this,"przedmioty",new ItemCatalogCommand(itemCatalog));
                npcShop.setCosmetics(cosmetics);
                java.util.function.Predicate<Player> helpAllowed=p->persistentModulesReady
                        &&sessionGate!=null&&sessionGate.authenticated(p.getUniqueId())
                        &&(combat==null||!combat.tagged(p.getUniqueId(),System.currentTimeMillis()))
                        &&(staffChecks==null||!staffChecks.restricted(p.getUniqueId()));
                helpMenu=new pl.lokos.core.gui.guide.HelpMenu(this,helpAllowed,
                        p->eventResourcePack!=null&&eventResourcePack.dualHudReady(p));
                var help=helpMenu;
                if(abyssGuideGui!=null)abyssGuideGui.setHelp(p->help.open(p,"otchlan"));
                if(livingWorldGuide!=null)livingWorldGuide.setHelp(p->help.open(p,"nagrody"));
                var commandHelp=new pl.lokos.core.gui.guide.CommandHelpMenu(this,commandModules,helpAllowed);
                commandHelp.setHome(help::open);
                help.setCommandDocs(commandHelp::open);
                getServer().getPluginManager().registerEvents(help,this);
                getServer().getPluginManager().registerEvents(commandHelp,this);
                commandModules.register(this,"pomoc",new HelpCommand(help,commandHelp::open));
                pl.lokos.core.gui.profile.PlayerProfileMenu profileMenu=
                        new pl.lokos.core.gui.profile.PlayerProfileMenu(this,playerCareer,cosmetics,economy);
                profileMenu.setMasteries(quests::openCosmetics,quests::hover,battlePass::hover);
                profileMenu.setIconLegend(badgeLegend::open);
                if(cosmeticService!=null){profileMenu.setCosmeticsOpener(cosmeticService::open);cosmeticService.setBackOpener(profileMenu::open);profileMenu.setDiscoNick(cosmeticService::discoNick,cosmeticService::disableDiscoNick);}
                profileMenu.setSpawnInspect(regionManager,sessionGate,
                        staffChecks==null?id->false:staffChecks::restricted);
                getServer().getPluginManager().registerEvents(profileMenu,this);
                commandModules.register(this,"profil",new ProfileCommand(profileMenu));
                getServer().getPluginManager().registerEvents(npcShop,this);
                getServer().getPluginManager().registerEvents(npcService,this);
                NpcEquipmentMenu npcEquipment=new NpcEquipmentMenu(this,npcService,rankManager);
                getServer().getPluginManager().registerEvents(npcEquipment,this);
                if(getServer().getPluginManager().getPermission(NpcCommand.PERMISSION)==null)
                    getServer().getPluginManager().addPermission(
                            new Permission(NpcCommand.PERMISSION,PermissionDefault.OP));
                commandModules.register(this,"npc",new NpcCommand(this,npcService,rankManager,npcEquipment));
                npcService.excludeLobbyNpcs();
                npcService.start();
                getServer().getScheduler().runTaskTimer(this,()->{
                    if(npcService!=null)npcService.lookTick();
                },20L,10L);
                // Event NPC are created EXCLUSIVELY by admins using /npc eventowy.
                // No automatic placement near the main spawn.
                getServer().getScheduler().runTaskTimer(this,()->{
                    if(persistentModulesReady&&npcShop!=null)npcShop.deliverPending();
                },100L,1200L);
            }catch(IOException error){
                getLogger().severe("NPC Shop config nie uruchomiono: "+error.getMessage());
                admissionGate.failStartup();
                return false;
            }
        }
        if(regionManager!=null) {
            NamespacedKey wandKey=new NamespacedKey("core","region_wand");
            NamespacedKey menuKey=new NamespacedKey("core","region_menu");
            RegionSelection selection=new RegionSelection();
            this.statusBar=services.register(PlayerStatusBar.class,new PlayerStatusBar(regionManager,config.regions().actionBar()));
            pl.lokos.core.manager.ActionBarBridge.bind(this,this.statusBar);
            statusBar.setDualHud(player->eventResourcePack!=null&&eventResourcePack.dualHudReady(player));
            if(rankVisuals!=null){
                eventResourcePack.setBundledPackListener(rankVisuals::refresh);
                rankVisuals.setSkinAudience(player->eventResourcePack!=null&&eventResourcePack.dualHudReady(player));
            }
            pl.lokos.core.gui.CoreSounds.setPackAudience(player->eventResourcePack!=null&&eventResourcePack.dualHudReady(player));
            statusBar.setEventOverlay(player->events==null?null:events.hudObjective(player));
            var terrainLocations=new pl.lokos.core.manager.TerrainLocationService();
            getServer().getPluginManager().registerEvents(terrainLocations,this);
            statusBar.setTerrainName(terrainLocations::name);
            if(border!=null){
                border.setStatusBar(this.statusBar);
                if(sessionGate!=null)border.setAuthenticated(sessionGate::authenticated);
            }
            // Lobby players keep the shared HUD, in its lobby form (PlayerStatusBar.setLobby): one compositor, no flicker.
            if(sessionGate!=null)statusBar.setLoginBlocked(id->sessionGate.locked(id));
            if(staffChecks!=null)statusBar.setStaffChecking(staffChecks::restricted);
            if(battlePass!=null)battlePass.setStatusBar(statusBar);
            statusBar.setTerritoryOverlay(plots::territoryOverlay);
            statusBar.setTravelOverlay(plots::teleportOverlay);
            statusBar.setHeldItemOverlay(abyss::heldCompassOverlay);
            statusBar.setAbyssOverlay(player->{
                var admission=abyss.netherAdmission();
                return admission==null?null:admission.closingOverlay(player);
            });
            regionTeleports.setStatusBar(statusBar);
            this.borderPreview=new RegionBorderPreview(this);
            RegionMenuFactory menus=new RegionMenuFactory(regionManager,rankManager,menuKey,config.regions().teleportSeconds());
            var warps=services.register(pl.lokos.core.warps.WarpService.class,
                    new pl.lokos.core.warps.WarpService(this,
                            new pl.lokos.core.warps.WarpRepository(database),regionManager,rankManager,
                            configurations.commands().region().permission(),
                            player->persistentModulesReady
                                    &&sessionGate!=null&&sessionGate.authenticated(player.getUniqueId())
                                    &&(staffChecks==null||!staffChecks.restricted(player.getUniqueId()))
                                    &&pl.lokos.core.security.GameplayAccess.allModes(player)
                                    &&(combat==null||!combat.tagged(player.getUniqueId(),System.currentTimeMillis()))
                                    &&(regionTeleports==null||!regionTeleports.busy(player))));
            getServer().getPluginManager().registerEvents(warps,this);
            commandModules.register(this,"warp",warps.playerCommand());
            var spawnTrails=services.register(pl.lokos.core.region.SpawnTrailService.class,
                    new pl.lokos.core.region.SpawnTrailService(
                            this,database,regionManager,id->sessionGate.authenticated(id)
                                    &&(staffChecks==null||!staffChecks.restricted(id)),economy));
            getServer().getPluginManager().registerEvents(spawnTrails,this);
            spawnTrails.start();
            if(rankVisuals!=null)rankVisuals.setEventSidebar(spawnTrails.events()::sidebar);
            holograms=new pl.lokos.core.holograms.HologramService(this,
                    new pl.lokos.core.holograms.HologramRepository(database));
            var customHolo=new pl.lokos.core.holograms.HologramCommand(holograms,rankManager);
            commandModules.register(this,"hologram",new pl.lokos.core.holograms.HologramRouter(
                    customHolo,sender->customHolo.canUse(sender),
                    abyssHolograms,sender->pl.lokos.core.security.CoreAccess.permitted(sender,rankManager,"core.event.admin"),
                    id->holograms.ids().contains(id)));
            holograms.setPlaceholders(()->{
                var announcement=pl.lokos.core.edition.EditionAnnouncement.current();
                return java.util.Map.of("lobby","0","survival",Integer.toString(getServer().getOnlinePlayers().size()),
                        "edycja",announcement==null?"Edytuj termin w Lobby":announcement.discordEntry());
            });
            holograms.start();
            statusBar.addOverlay("mascot-event",spawnTrails.events()::hud);
            if(staffManager!=null)statusBar.addOverlay("vanish",staffManager::vanishHud);
            if(spawnZone!=null){statusBar.addOverlay("zone",spawnZone::hud);statusBar.setSpawnPlace(spawnZone::place);}
            if(worldAtlas!=null)statusBar.addOverlay("atlas-explore",worldAtlas::exploreHud);
            new RegionCommandRegistry(this,commandModules).register(regionManager,selection,menus,
                    rankManager,config.regions(),wandKey,configurations.commands(),regionTeleports,warps,spawnTrails);
            RegionProtectionListener regionProtection=new RegionProtectionListener(
                    regionManager,selection,wandKey,configurations.commands().region().permission(),statusBar);
            if(ghasts!=null)regionProtection.setManagedCompanion(ghasts::managedMob);
            regionProtection.setManagedTrail(spawnTrails::managedMob);
            regionProtection.setManagedNpc(entity->
                    npcService!=null&&(npcService.authorizedRegionSpawn(entity)||npcService.isManagedNpc(entity))
                    ||topAreas!=null&&topAreas.authorizedRegionSpawn(entity));
            regionProtection.setPlotCrops(location->{
                if(regionManager.inHalo(location))return false;
                var spawnRegion=regionManager.mainSpawn();
                if(spawnRegion!=null&&spawnRegion.contains(location.getWorld().getUID(),
                        location.getBlockX(),location.getBlockZ()))return false;
                return plots.at(location)!=null;
            });
            regionProtection.setPlotTilling((player,location)->{
                if(regionManager.inHalo(location))return false;
                var spawnRegion=regionManager.mainSpawn();
                if(spawnRegion!=null&&spawnRegion.contains(location.getWorld().getUID(),
                        location.getBlockX(),location.getBlockZ()))return false;
                var plot=plots.at(location);
                return plot!=null&&(player.isOp()
                        ||player.hasPermission("core.dzialka.admin")
                        ||plot.permitted(player.getUniqueId(),"buduj"));
            });
            getServer().getPluginManager().registerEvents(regionProtection,this);
            getServer().getPluginManager().registerEvents(new pl.lokos.core.listeners.regions.VehicleBoundaryListener(this,regionManager,statusBar),this);
            RegionPlayerListener playerRegions=new RegionPlayerListener(
                    this,regionManager,regionTeleports,statusBar);
            getServer().getPluginManager().registerEvents(playerRegions,this);
            getServer().getPluginManager().registerEvents(
                    new RegionMenuListener(this,menus,regionManager,regionTeleports,borderPreview,configurations.commands().region().permission(),configurations.commands().lokalizacje().permission()),this);
            regionManager.start().thenRun(()->getServer().getScheduler().runTask(this,()->{
                if(isEnabled()&&combat!=null)combat.enableSpawnWorldPvp();
            })).exceptionally(error->{
                getLogger().log(java.util.logging.Level.SEVERE,
                        "Nie uruchomiono rejestru regionów.",error);
                admissionGate.failStartup();return null;
            });
            // Concrete boundary is installed only on loaded terrain. SQL records
            // own every marker before the world is edited; no tile is overwritten.
            pl.lokos.core.region.SpawnBoundaryManager spawnBoundary=
                    new pl.lokos.core.region.SpawnBoundaryManager(this,database,regionManager);
            getServer().getPluginManager().registerEvents(spawnBoundary,this);
            getServer().getScheduler().runTaskTimer(this,spawnBoundary::tick,40L,20L);
            getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("regiony.actionbar", playerRegions::actionbar),
                    Math.min(10,config.regions().actionBar().refreshTicks()),
                    Math.min(10,config.regions().actionBar().refreshTicks()));
        }

        CoreCommandVisibilityListener commandVisibility=new CoreCommandVisibilityListener(
                configurations.commands(),rankManager,commandModules);
        commandVisibility.setEvents(events);
        if(staffChecks!=null)commandVisibility.setStaffChecks(staffChecks::restricted);
        getServer().getPluginManager().registerEvents(commandVisibility,this);

        if (rankManager != null) {
            getServer().getPluginManager().registerEvents(
                    rankListener, this);
            mentionListener=new pl.lokos.core.chat.ChatMentionListener(this,cosmetics);
            getServer().getPluginManager().registerEvents(mentionListener,this);
            rankManager.start();
            getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("rangi.napisF5", rankVisuals::tick), 2L, 2L);
            getServer().getScheduler().runTaskTimer(
                    this, monitoring.measured("rangi.TAB", rankVisuals::updateTab),
                    config.ranks().tabRefreshTicks(), config.ranks().tabRefreshTicks());
            getServer().getScheduler().runTaskTimer(
                    this, monitoring.measured("ui.sidebar",rankVisuals::updateSidebar),
                    sidebarConfig.refreshTicks(),sidebarConfig.refreshTicks());
            getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("rangi.wygasanie", rankManager::expire), 20L, 20L);
            // Ranks granted by the website, Lobby, vouchers or Discord work at once, without a relog.
            getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("rangi.synchronizacja", rankManager::syncOnline), 200L, 200L);
            // Last 24 h of a timed rank: boss bar with the countdown on this mode.
            rankExpiryBar=new pl.lokos.core.premium.RankExpiryBar(rankManager,"Survival").mailbox((id,draft)->{if(mailbox!=null)mailbox.notify(id,draft);});
            getServer().getPluginManager().registerEvents(rankExpiryBar,this);
            getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("rangi.wygasa-pasek", rankExpiryBar::tick), 40L, 20L);
        }

        if(database!=null){
            worldTelemetry=new WorldTelemetry(this,database);
            worldTelemetry.setAuthenticated(id->sessionGate!=null&&sessionGate.authenticated(id));
            getServer().getPluginManager().registerEvents(worldTelemetry,this);
            getServer().getScheduler().runTaskTimer(this,()->{
                if(!persistentModulesReady)return;
                worldTelemetry.capture().exceptionally(error->{
                    getLogger().log(java.util.logging.Level.WARNING,
                            "Nie zapisano statystyk graczy/światów SQL.",error);
                    return null;
                });
            },1200L,2400L); // First after 1 min, subsequent every 2 min: the rankings read these numbers.
        }
        if (playerData != null) {
            getServer().getPluginManager().registerEvents(new PlayerConnectionListener(playerData), this);
            // Sessions for already connected players are started by the
            // Callback after accepting the network grant.
            long interval = config.autosaveSeconds() * 20L;
            this.autosaveTask = getServer().getScheduler().runTaskTimer(this,
                    monitoring.measured("gracze.zapis", playerData::autosave), interval, interval);
            // AFK zone and 5 min without moving do not count as play time; idle players see an actionbar notice.
            idleNotice=new pl.lokos.core.manager.IdleNotice(this,
                    idlePlayer->persistentModulesReady&&sessionGate!=null&&sessionGate.authenticated(idlePlayer.getUniqueId())
                            &&(staffChecks==null||!staffChecks.restricted(idlePlayer.getUniqueId())),
                    idlePlayer->crates!=null&&crates.inAfkRegion(idlePlayer.getLocation()));
            getServer().getPluginManager().registerEvents(idleNotice,this);
            if(rankVisuals!=null){
                rankVisuals.setAfkSidebar(idleNotice::snapshot);
                idleNotice.setSidebarAvailable(rankVisuals::afkSidebarAvailable);
            }
            java.util.function.Predicate<java.util.UUID> idle=idleId->{
                var online=getServer().getPlayer(idleId);
                return online!=null&&(idleNotice.idle(idleId)||crates!=null&&crates.inAfkRegion(online.getLocation()));
            };
            playerData.setPaused(idle);
            // AFK time does not earn RawCoins either.
            if(rawCoins!=null)rawCoins.setPaused(idle);
            // The sidebar shows play time counted by Core (MySQL sessions + this session), not the vanilla statistic.
            if(rankVisuals!=null)rankVisuals.setPlaytime(playerData::activePlaytimeMillis);
            getServer().getScheduler().runTaskTimer(this,monitoring.measured("gracze.czas",playerData::tick),20L,20L);
        }
        getLogger().info(""+pl.lokos.core.config.GeneralConfig.active().serverName()+": bootstrap komend/listenerów zakończony; trwa asynchroniczne odtwarzanie SQL i pregeneracja.");
        return true;
    }

    private boolean initializeWhitelist(){
        try{
            whitelistService=new WhitelistService(this);
            if(getServer().getPluginManager().getPermission("core.whitelist.admin")==null)
                getServer().getPluginManager().addPermission(
                        new Permission("core.whitelist.admin",PermissionDefault.OP));
            WhitelistMenu whitelistMenu=new WhitelistMenu(whitelistService);
            WhitelistCommand whitelistCommand=new WhitelistCommand(
                    this,whitelistService,whitelistMenu,()->rankManager)
                    .withModeControl(new pl.lokos.core.network.ModeControl(this,"Survival",this::localModeBackend,
                            pl.lokos.core.network.ModeControl.SURVIVAL_RESET));
            commandModules.register(this,"whitelist",whitelistCommand);
            pendingWhitelistCommand=whitelistCommand;
            pendingWhitelistMenu=whitelistMenu;
            getServer().getPluginManager().registerEvents(
                    new AntiBotGuard(this),this);
            return true;
        }catch(IOException error){
            getLogger().severe("Nie można uruchomić whitelisty: "+error.getMessage());
            admissionGate.failStartup();
            return false;
        }
    }

    public java.util.List<java.nio.file.Path> editionRealmPaths(){
        var selected=new java.util.LinkedHashSet<java.nio.file.Path>();
        for(var world:Bukkit.getWorlds())if(pl.lokos.core.helpers.PlayableWorlds.contains(world)
                &&world.getEnvironment()!=org.bukkit.World.Environment.NORMAL)selected.add(world.getWorldPath().toAbsolutePath().normalize());
        var level=getServer().getLevelDirectory();
        var names=new java.util.ArrayList<>(java.util.List.of("the_nether","the_end"));
        if(abyss!=null){names.add(abyss.config().netherWorld());names.add(abyss.config().endWorld());}
        for(String name:names){var path=level.resolve("dimensions/minecraft").resolve(name).toAbsolutePath().normalize();
            if(java.nio.file.Files.isDirectory(path,java.nio.file.LinkOption.NOFOLLOW_LINKS))selected.add(path);
        }
        return java.util.List.copyOf(selected);
    }
    public boolean editionResetInProgress(){return editionService!=null&&editionService.preparingNewEdition();}
    public void lockForEditionRestart(){
        persistentModulesReady=false;motdAcceptingPlayers=false;
        if(admissionGate!=null)admissionGate.failStartup();
        if(editionService!=null)editionService.freezeForReset();
    }
    private boolean worldResetFailed;
    @Override public void onLoad(){
        // First: from here on every Core warning/error is grouped per class in plugins/Core/bledy and on Discord.
        pl.lokos.core.diagnostics.ErrorReport.install(this);
        try{
            com.github.retrooper.packetevents.PacketEvents.setAPI(
                    io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder.build(this));
            // Disable the update thread before load(): its Adventure JSON
            // serializer can resolve an incompatible legacy Builder interface.
            com.github.retrooper.packetevents.PacketEvents.getAPI()
                    .getSettings().checkForUpdates(false);
            com.github.retrooper.packetevents.PacketEvents.getAPI().load();
            packetFlyEngine=new pl.lokos.core.anticheat.packet.PacketFlyEngine(this);
            com.github.retrooper.packetevents.PacketEvents.getAPI().getEventManager()
                    .registerListener(packetFlyEngine,
                            com.github.retrooper.packetevents.event.PacketListenerPriority.NORMAL);
        }catch(RuntimeException|LinkageError failure){
            packetBackendFailed=true;
            getLogger().log(java.util.logging.Level.SEVERE,
                    "Wbudowany PacketEvents 2.14.0 nie został uruchomiony; Core nie uruchomi się bez analizy pakietów.",failure);
        }
        // Paper's anti-xray: on before the worlds are created (per-world files now, the defaults file from the next start).
        try{getLogger().info(pl.lokos.core.diagnostics.AntiXrayConfigurator.apply(java.nio.file.Path.of("").toAbsolutePath(),
                getServer().getLevelDirectory(),getLogger()));}
        catch(RuntimeException failure){getLogger().warning("Anti-xray: nie ustawiono konfiguracji Paper: "+failure.getMessage());}
        // Paper's switches that bring the known ways of copying items back: off, from the next start.
        try{String copying=pl.lokos.core.diagnostics.DupeSettings.apply(java.nio.file.Path.of("").toAbsolutePath());
            if(copying.startsWith("!"))getLogger().warning(copying.substring(1));else getLogger().info(copying);}
        catch(java.io.IOException|RuntimeException failure){getLogger().warning("Kopiowanie przedmiotów: nie sprawdzono config/paper-global.yml: "+failure.getMessage());}
        try{pl.lokos.core.persistence.WorldEditionReset.apply(getDataFolder().toPath(),
                getServer().getLevelDirectory(),!Bukkit.getWorlds().isEmpty());}
        catch(Exception failure){worldResetFailed=true;getLogger().log(java.util.logging.Level.SEVERE,
                "World edition reset stopped; admission and SQL reset will stay closed. Preserve world archives.",failure);}
    }

    @Override
    public void onEnable() {
        if(packetBackendFailed||packetFlyEngine==null){
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        // Planned restart from RAWCRAFT Control: countdown boss bar, purchases paused, no combat-logout deaths.
        new pl.lokos.core.restart.NetworkRestart(this).start();
        new pl.lokos.core.restart.PanelNotices(this).mailbox(mailbox).start();
        try{com.github.retrooper.packetevents.PacketEvents.getAPI().init();}
        catch(RuntimeException|LinkageError failure){
            getLogger().log(java.util.logging.Level.SEVERE,
                    "Nie można zainicjować wbudowanego PacketEvents.",failure);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new pl.lokos.core.versions.ServerBrand(this),this);
        getLogger().info("========================================================");
        getLogger().info(" "+pl.lokos.core.config.GeneralConfig.active().serverName()+" "+getPluginMeta().getVersion()+" | START | Paper");
        getLogger().info("[CORE BUILD] "+pl.lokos.core.diagnostics.BuildIdentity.describe(this));
        getLogger().info("========================================================");
        configureStartupGuard();
        if(worldResetFailed){admissionGate.failStartup();return;}
        // Only four JSON files remain editable in the Core configuration folder.
        getServer().getPluginManager().registerEvents(
                new pl.lokos.core.items.CoreEnchantmentListener(this),this);
        if(!loadBootstrapConfiguration())return;
        eventResourcePack=new pl.lokos.core.events.EventResourcePack(this);
        eventResourcePack.setDiagnosticsAccess(sender->!(sender instanceof org.bukkit.entity.Player p)||
                rankManager!=null&&pl.lokos.core.security.CoreAccess.allowed(p,rankManager,"core.admin",true));
        getServer().getPluginManager().registerEvents(eventResourcePack,this);
        entryProtection=new pl.lokos.core.protection.EntryProtection(this);
        getServer().getPluginManager().registerEvents(entryProtection,this);
        // Only Core's own pack pushes/removals reach the client: nothing can replace or unload the required pack.
        resourcePackGuard=new pl.lokos.core.events.ResourcePackGuard(getLogger());
        com.github.retrooper.packetevents.PacketEvents.getAPI().getEventManager().registerListener(resourcePackGuard);
        if(pl.lokos.core.config.GeneralConfig.active().resourcePackOptionalRequested())
            getLogger().warning("[PACK] Config.json próbuje wyłączyć lub uczynić opcjonalną paczkę RawCraft; paczka jest zawsze wymagana i to ustawienie jest pomijane.");
        commandModules.register(this,"paczka",new pl.lokos.core.commands.player.ResourcePackCommand(eventResourcePack));
        commandModules.register(this,"corestatus",new io.papermc.paper.command.brigadier.BasicCommand(){
            public void execute(io.papermc.paper.command.brigadier.CommandSourceStack source,String[] args){
                if(source.getSender() instanceof org.bukkit.entity.Player){source.getSender().sendMessage("Diagnostyka uruchomienia jest dostępna w konsoli: corestatus");return;}
                for(String line:startupReport())source.getSender().sendMessage(line);
            }
        });
        getServer().getPluginManager().registerEvents(new pl.lokos.core.gui.GuiBackFeedback(),this);
        getServer().getPluginManager().registerEvents(new pl.lokos.core.gui.CoreGuiClickFeedback(),this);
        guiOpenAnimation=new pl.lokos.core.gui.CoreGuiOpenAnimation(this);
        getServer().getPluginManager().registerEvents(guiOpenAnimation,this);
        startRuntimePresentation();
        if(!initializeWhitelist())return;

        if(!initializeCoreServices())return;
        eventResourcePack.setClientProtocol(versionManager::clientProtocol);
        if(!initializePlayerServices())return;
        if(!initializeGameplayServices())return;
        var journeyConfirmation=new pl.lokos.core.helpers.ActionConfirmation(this);
        getServer().getPluginManager().registerEvents(journeyConfirmation,this);
        if(plotReactorMenu!=null)plotReactorMenu.setConfirmations(journeyConfirmation);
        workshop.setConfirmations(journeyConfirmation);craftingOrders.setConfirmations(journeyConfirmation);
        expeditions.setConfirmations(journeyConfirmation);settlements.setConfirmations(journeyConfirmation);
        getServer().getPluginManager().registerEvents(quests,this);
        getServer().getPluginManager().registerEvents(questActivities,this);
        getServer().getPluginManager().registerEvents(armorSets,this);
        getServer().getPluginManager().registerEvents(toolAbilities,this);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("items.sets",armorSets::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("items.magnet",toolAbilities::tick),20L,5L);
        getServer().getPluginManager().registerEvents(new pl.lokos.core.world.VillageZombieLimit(),this);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("quests.state",()->{quests.tick();questActivities.tick();}),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("quests.tags",questVisuals::tick),20L,5L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("quests.particles",questVisuals::particles),40L,20L);
        getServer().getPluginManager().registerEvents(journey,this);
        getServer().getPluginManager().registerEvents(workshop,this);
        getServer().getPluginManager().registerEvents(craftingOrders,this);
        getServer().getPluginManager().registerEvents(worldCampaign,this);
        getServer().getPluginManager().registerEvents(expeditions,this);
        getServer().getPluginManager().registerEvents(settlements,this);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.osady",settlements::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.wyprawy",expeditions::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.kampania",worldCampaign::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.kometa",cometFinale::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.zamowienia",craftingOrders::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.warsztat",workshop::tick),20L,20L);
        getServer().getScheduler().runTaskTimer(this,monitoring.measured("journey.postep",journey::tick),20L,20L);
        awaitCriticalReadiness();
        if(!registerRuntimeComponents())return;
    }

    @Override
    public void onDisable() {
        if(voteRewards!=null)voteRewards.close();
        if(entryProtection!=null)entryProtection.close();
        if(glideDamage!=null)glideDamage.close();
        if(rankExpiryBar!=null)rankExpiryBar.stop();
        if(dupeGuard!=null)dupeGuard.stop();
        if(raids!=null)raids.close();
        if(ghastRaces!=null)ghastRaces.close();
        if(spawnZone!=null)spawnZone.close();
        if(dailyRewards!=null)dailyRewards.close();
        if(mailbox!=null)mailbox.close();
        if(serverIcon!=null)serverIcon.close();
        if(questVisuals!=null)questVisuals.close();
        if(idleNotice!=null)idleNotice.close();
        if(questTrophies!=null)questTrophies.close();
        if(homes!=null)homes.close();
        if(quests!=null)quests.close();
        if(cometFinale!=null)cometFinale.close();
        if(livingWorldGuide!=null)livingWorldGuide.close();
        if(settlementEvents!=null)settlementEvents.close();
        if(eventWorkshopItems!=null)eventWorkshopItems.close();
        if(armorSets!=null)armorSets.close();
        if(settlements!=null)settlements.close();
        if(expeditions!=null)expeditions.close();
        if(worldCampaign!=null)worldCampaign.close();
        if(craftingOrders!=null)craftingOrders.close();
        if(workshop!=null)workshop.close();
        if(journey!=null)journey.close();
        if(eventContracts!=null)eventContracts.close();
        if(holograms!=null)holograms.close();
        if(voice!=null)voice.close();
        if(cosmeticPreview!=null)cosmeticPreview.close();
        if(cosmeticService!=null)cosmeticService.close();
        if(lostFound!=null)lostFound.close();
        if(resourcePackGuard!=null){
            try{com.github.retrooper.packetevents.PacketEvents.getAPI().getEventManager().unregisterListener(resourcePackGuard);}
            catch(RuntimeException|LinkageError ignored){}
            pl.lokos.core.events.ResourcePackGuard.clear();
        }
        if(eventResourcePack!=null)eventResourcePack.close();
        getLogger().info("================ "+pl.lokos.core.config.GeneralConfig.active().serverName()+" | WYŁĄCZANIE ================");
        getLogger().info("[STOP 1/4] Zamknięcie sesji, receptur i trybu walki");
        motdAcceptingPlayers=false;
        if(versionManager!=null)versionManager.shutdown();
        if(diskSafetyMonitor!=null)diskSafetyMonitor.stop();
        if(performanceDiagnosticSimulation!=null)performanceDiagnosticSimulation.shutdown();
        if(cushionSeats!=null)cushionSeats.close();
        if(runtimeGovernor!=null)runtimeGovernor.shutdown();
        if(crafting!=null)crafting.shutdownRecipes();
        // Protect against death-on-disconnect before Paper kicks anyone on shutdown.
        if(combat!=null)combat.prepareShutdown();
        if(staffChecks!=null)staffChecks.shutdown();
        // Użytkownicy dostają estetyczny powód przy planowym wyłączeniu.
        if (whitelistService != null) {
            // Komunikat wyłączenia wyłącznie przy rzeczywistym STOP serwera.
            // Wyłączenie samego pluginu nie może wyrzucać wszystkich graczy.
            if (Bukkit.isStopping()) {
                for (var player : Bukkit.getOnlinePlayers()) {
                    try { player.kick(pl.lokos.core.motd.ServerListMotd.kick("maintenance",java.util.Map.of())); }
                    catch (RuntimeException ignored) { }
                }
            }
            whitelistService.close();
        }
        getLogger().info("[STOP 2/4] Zatrzymanie Discord, zadań i sesji graczy");
        if(buildTools!=null)buildTools.close();
        if (skinService != null) skinService.close();
        if (reloadService != null) reloadService.close();
        if (monitoring != null) monitoring.stop();
        if (autosaveTask != null) {
            autosaveTask.cancel();
        }
        getLogger().info("[STOP 3/4] Zamykanie modułów, GUI, światów i cache");
        if(npcMapBoard!=null)npcMapBoard.close();
        if(worldAtlas!=null)worldAtlas.close();
        if(guiOpenAnimation!=null)guiOpenAnimation.close();
        if(teleportRequests!=null)teleportRequests.close();
        if(regionTeleports!=null) regionTeleports.cancelAll();
        if(borderPreview!=null) borderPreview.shutdown();
        if(regionManager!=null) regionManager.shutdown();
        if (rankManager != null) rankManager.stop();
        if(bankSafe!=null)bankSafe.close();
        if(coinflipService!=null)coinflipService.close();
        if(weeklyCycle!=null)weeklyCycle.close();
        if(helpMenu!=null)helpMenu.close();
        if(eventHubMenu!=null)eventHubMenu.close();
        if(calendarHud!=null)calendarHud.close();
        pl.lokos.core.chat.AutoAnnouncementCatalog.setLiveNotices(java.util.List::of);
        if(marketOrdersMenu!=null)marketOrdersMenu.close();
        if(marketOrders!=null)marketOrders.close();
        if(buildingShopMenu!=null)buildingShopMenu.close();
        if(industryService!=null)industryService.close();
        if(keyRain!=null)keyRain.close();
        if(spawnerService!=null)spawnerService.close();
        if(rawStoneService!=null)rawStoneService.close();
        if(deviceModels!=null)deviceModels.close();
        buildingShop=null;buildingShopMenu=null;
        if(marketService!=null)marketService.close();
        if(abyssGuideGui!=null)abyssGuideGui.close();
        if(npcService!=null)npcService.close();
        if(packetGuard!=null)packetGuard.close();
        if(ghasts!=null)ghasts.close();
        if(npcShop!=null)npcShop.close();
        if(notifications!=null)notifications.close();
        if (chatManager != null) chatManager.close();
        if (privateMessages != null) privateMessages.close();
        if (topAreas != null) topAreas.close();
        if (staffManager != null) staffManager.close();
        if (combat != null) combat.shutdown();
        if(walletAnnouncements!=null)walletAnnouncements.close();
        if(walletDeposits!=null)walletDeposits.close();
        if(survivalAdmission!=null)survivalAdmission.close();
        if(networkStaffSync!=null)networkStaffSync.close();
        if(networkWalletClient!=null)networkWalletClient.close();
        if(machineProtection!=null)machineProtection.close();
        if(fairPlay!=null)fairPlay.close();
        if(packetFlyEngine!=null)packetFlyEngine.close();
        try{
            var api=com.github.retrooper.packetevents.PacketEvents.getAPI();
            if(api!=null)api.terminate();
        }catch(RuntimeException|LinkageError failure){
            getLogger().warning("Nie można zamknąć PacketEvents: "+failure);
        }
        if (antiCheat != null) antiCheat.close();
        if (deathPickups != null) deathPickups.close();
        if (deathLoot != null) deathLoot.close();
        if (deathRemains != null) deathRemains.close();
        if (abyssHolograms != null) abyssHolograms.close();
        if (netherAdmission != null) netherAdmission.close();
        if (abyss != null) abyss.close();
        if (abyssReactors != null) abyssReactors.close();
        if (rotation != null) rotation.close();
        if (events != null) events.close();
        if (seasonEvents != null) seasonEvents.close();
        if (crateBattles != null) crateBattles.close();
        if (crates != null) crates.close();
        if (plots != null) plots.close();
        if (battlePass != null) battlePass.close();
        if (economy != null) economy.close();
        if (border != null) border.close();
        if (supportSpotlight != null) supportSpotlight.close();
        if (bossBars != null) bossBars.shutdown();
        // Last MySQL copies of the break and the plan, before the database closes.
        if(maintenanceWindow!=null)maintenanceWindow.close();
        if(editionPlan!=null)editionPlan.close();
        if (services != null) services.close();
        getLogger().info("[STOP 4/4] Flush danych oraz zamykanie puli SQL");
        // SQL workers must finish BEFORE the Hikari pool is closed.
        if (database != null) {
            CompletableFuture<Void> pending = playerData != null
                    ? playerData.shutdownAndFlush()
                    : CompletableFuture.completedFuture(null);
            CompletableFuture<Void> telemetry=worldTelemetry==null
                    ?CompletableFuture.completedFuture(null):worldTelemetry.capture();
            CompletableFuture<Void> explored=exploration==null?CompletableFuture.completedFuture(null):exploration.close();
            CompletableFuture<?> saved=CompletableFuture.allOf(pending,telemetry,explored);
            if(persistence!=null&&persistentModulesReady)saved=saved
                .thenCompose(v->pl.lokos.core.persistence.PersistenceCoordinator.mirror(getDataFolder().toPath(),database))
                .thenCompose(v->persistence.backup());
            database.shutdown(saved);
        }
        getLogger().info("================ "+pl.lokos.core.config.GeneralConfig.active().serverName()+" | WYŁĄCZONY ================");
        pl.lokos.core.diagnostics.ErrorReport.shutdown();
    }

    public InventoryRegistry inventories() {
        return inventories;
    }

    public PlayerDataManager playerData() {
        return playerData;
    }

    public RankManager ranks() {
        return rankManager;
    }

    public RegionManager regions() {
        return regionManager;
    }

    public CoreConfig config() {
        return config;
    }

    public MonitoringService monitoring() { return monitoring; }
    public ConfigRegistry configurations() {
        return configurations;
    }
}

