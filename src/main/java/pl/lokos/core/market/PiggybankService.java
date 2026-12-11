package pl.lokos.core.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Display;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.network.PlayerSessionAccess;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.manager.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import pl.lokos.core.region.Region;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

/**
 * Daily market-fee raffle. MarketRepository's escrow and EconomyManager's
 * durable balance are authoritative; the GUI, hologram and reel never pay money.
 */
public final class PiggybankService implements Listener,AutoCloseable {
    private record Pad(UUID world,int x,int y,int z,Float yaw){
        boolean matches(Block block){
            return block!=null&&block.getWorld().getUID().equals(world)
                    &&block.getX()==x&&block.getY()==y&&block.getZ()==z;
        }
    }
    private static final class Screen implements InventoryHolder {
        final UUID viewer;
        int page;
        Inventory inventory;
        Screen(UUID id){viewer=id;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private static final ZoneId ZONE=ZoneId.of("Europe/Warsaw");
    private static final int START_HOUR=20,START_MINUTE=0;
    private final JavaPlugin plugin;
    private final PiggybankRepository repository;
    private final EconomyManager economy;
    private final RegionManager regions;
    private final RankManager ranks;
    private final PlayerSessionAccess auth;
    private final BossBarHub bars;
    private final Path file;
    private final PiggybankPendingStore pendingStore;
    private final SecureRandom random=new SecureRandom();
    private java.util.function.Predicate<UUID> publicIdentity=id->true;

    /** Incognito/vanish affects presentation only, not the SQL winner. */
    public void setPublicIdentity(java.util.function.Predicate<UUID> visible){
        publicIdentity=Objects.requireNonNull(visible);
    }
    private String publicName(UUID id,String real,String hidden){
        return publicIdentity.test(id)?real:hidden;
    }
    private final Map<UUID,Inventory> viewers=new HashMap<>();
    private Pad pad;
    private World ticketWorld;
    private int ticketChunkX,ticketChunkZ;
    private boolean ticketInstalled;
    /** Keep exactly one spawn chunk resident while the raffle is active. */
    private void keepPadChunkReady(){
        if(pad==null){releasePadTicket();return;}
        World world=Bukkit.getWorld(pad.world());
        if(world==null)return;
        int chunkX=pad.x()>>4,chunkZ=pad.z()>>4;
        if(ticketInstalled&&ticketWorld==world&&ticketChunkX==chunkX
                &&ticketChunkZ==chunkZ)return;
        releasePadTicket();
        try{
            world.addPluginChunkTicket(chunkX,chunkZ,plugin);
            ticketWorld=world;
            ticketChunkX=chunkX;
            ticketChunkZ=chunkZ;
            ticketInstalled=true;
        }catch(RuntimeException unavailable){
            plugin.getLogger().log(Level.WARNING,
                    "Nie można utrzymać chunku skarbonki",unavailable);
        }
    }
    private void releasePadTicket(){
        if(ticketInstalled&&ticketWorld!=null){
            ticketWorld.removePluginChunkTicket(ticketChunkX,ticketChunkZ,plugin);
        }
        ticketWorld=null;
        ticketInstalled=false;
    }
    private TextDisplay hologram;
    private pl.lokos.core.manager.BlockModelDisplay furniture;
    private final PiggybankCoinShow coinShow=new PiggybankCoinShow();
    public void setModelAudience(java.util.function.Predicate<Player> audience){if(furniture!=null)furniture.audience(audience);}
    private final List<ItemDisplay> publicReels=new ArrayList<>();
    private long revealAt;private int lastCountdown=-1;private boolean burstAnnounced;
    private final Map<UUID,ItemStack> reelHeads=new HashMap<>();
    private PiggybankRepository.Summary cached;
    private String startedDay="";
    /** Coinflip bank (cents) as last read from SQL; -1 until the first read. */
    private volatile long coinflipBank=-1;
    private volatile long bankNextTopUp=-1;
    private volatile boolean bankTopUpRunning;
    private volatile pl.lokos.core.notifications.DiscordFeed discord=pl.lokos.core.notifications.DiscordFeed.NONE;
    public void setDiscordFeed(pl.lokos.core.notifications.DiscordFeed feed){
        discord=feed==null?pl.lokos.core.notifications.DiscordFeed.NONE:feed;
    }
    private java.nio.file.Path bankFile(){return plugin.getDataFolder().toPath().resolve("Bank-serwera-doladowanie.txt");}
    /**
     * The server manages the Coinflip bank itself: once a day it reads the balance and the biggest stake played in the
     * last 7 days, and tops up only what is missing to the target ({@link pl.lokos.core.market.CoinflipBankPolicy}).
     * A full bank gets nothing; a nearly empty one may be topped up again 6 h after the last top-up.
     */
    private void dailyBankTopUp(long now){
        if(bankTopUpRunning)return;
        if(bankNextTopUp<0){
            try{
                var file=bankFile();
                bankNextTopUp=java.nio.file.Files.exists(file)?Long.parseLong(java.nio.file.Files.readString(file).trim()):0L;
            }catch(Exception unreadable){bankNextTopUp=0L;}
        }
        boolean due=now>=bankNextTopUp;
        boolean emergency=!due&&bankNextTopUp-now<=18L*3_600_000L&&coinflipBank>=0
                &&pl.lokos.core.market.CoinflipBankPolicy.emergency(coinflipBank);
        if(!due&&!emergency)return;
        bankTopUpRunning=true;
        economy.coinflipSnapshot(now-7L*86_400_000L).whenComplete((snapshot,readError)->{
            if(readError!=null){
                bankTopUpRunning=false;
                plugin.getLogger().log(Level.WARNING,"Bank serwera: nie odczytano stanu banku",readError);
                return;
            }
            coinflipBank=snapshot[0];
            long cents=pl.lokos.core.market.CoinflipBankPolicy.topUp(snapshot[0],snapshot[1],
                    java.util.concurrent.ThreadLocalRandom.current().nextDouble());
            if(cents<1){
                scheduleNextBankTopUp(now);
                bankTopUpRunning=false;
                return;
            }
            economy.coinflipTopUp(cents).whenComplete((balance,error)->{
                try{
                    if(error!=null){
                        plugin.getLogger().log(Level.WARNING,"Bank serwera: nie udało się doładować",error);
                        return;
                    }
                    scheduleNextBankTopUp(now);
                    coinflipBank=balance;
                    String amount=EconomyManager.format(cents);
                    String total=EconomyManager.format(balance);
                    long target=pl.lokos.core.market.CoinflipBankPolicy.target(snapshot[1]);
                    String goal=EconomyManager.format(target);
                    discord.post("Bank serwera zasilony",
                            "Skarbiec serwera dorzucił **"+amount+" $** do Banku Coinflipa.\n\nSaldo banku: **"+total+" $** (cel: "+goal+" $)\n"
                            +"Bank sam pilnuje, by starczyło na największe stawki graczy. Zagraj w `/coinflip`!",0x3FD6C6);
                    main(()->announceBankTopUp(amount,total,goal));
                }finally{bankTopUpRunning=false;}
            });
        });
    }
    private BossBar bankBar;
    private org.bukkit.scheduler.BukkitTask bankBarTask;
    /** Vault sound, a 12 s boss bar for everyone and a framed chat message with the pack icons. */
    private void announceBankTopUp(String amount,String total,String goal){
        var gap=Component.text(" ");
        var bag=pl.lokos.core.manager.SidebarSkin.glyph("bag");
        var wallet=pl.lokos.core.manager.SidebarSkin.glyph("wallet");
        var star=pl.lokos.core.manager.SidebarSkin.glyph("star");
        String line="&#3FD6C6━━━━━━━━━━━━━ &#FFB84D✦ &#3FD6C6━━━━━━━━━━━━━";
        Bukkit.broadcast(Component.empty()
                .append(Colors.color(line)).append(Component.newline())
                .append(gap).append(bag).append(gap).append(Colors.color("&#3FD6C6&lBANK SERWERA &#FFB84D&l✦ &#E8EEF6&lZASILONY")).append(gap).append(bag).append(Component.newline())
                .append(gap).append(wallet).append(gap).append(Colors.color("&#DCE5F0Skarbiec dorzucił &#FFE47A&l+"+amount+" $ &#DCE5F0do banku Coinflipa")).append(Component.newline())
                .append(gap).append(star).append(gap).append(Colors.color("&#DCE5F0Saldo: &#FFE47A"+total+" $ &#687A8C• &#DCE5F0cel: &#FFE47A"+goal+" $")).append(Component.newline())
                .append(gap).append(star).append(gap).append(Colors.color("&#DCE5F0Postaw na szczęście: &#9CF2FF&l/coinflip")).append(Component.newline())
                .append(Colors.color(line)));
        for(Player online:Bukkit.getOnlinePlayers()){
            online.playSound(online.getLocation(),Sound.BLOCK_IRON_DOOR_OPEN,.55f,.55f);
            online.playSound(online.getLocation(),Sound.BLOCK_VAULT_OPEN_SHUTTER,.9f,.9f);
        }
        long[] delays={6L,9L,12L,15L,18L};
        for(int i=0;i<delays.length;i++){
            float pitch=1.1f+i*.12f;
            Bukkit.getScheduler().runTaskLater(plugin,()->{
                for(Player online:Bukkit.getOnlinePlayers()){
                    online.playSound(online.getLocation(),Sound.ENTITY_EXPERIENCE_ORB_PICKUP,.5f,pitch);
                    online.playSound(online.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.35f,pitch);
                }
            },delays[i]);
        }
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            for(Player online:Bukkit.getOnlinePlayers())online.playSound(online.getLocation(),Sound.BLOCK_CHEST_CLOSE,.7f,.7f);
        },30L);
        if(bankBarTask!=null)bankBarTask.cancel();
        bankBar=BossBar.bossBar(Component.empty()
                .append(bag).append(gap)
                .append(Colors.color("&#3FD6C6&lBANK SERWERA &#E8EEF6zasilony o &#FFE47A&l"+amount+" $ &#687A8C• &#E8EEF6saldo &#FFE47A"+total+" $"))
                .append(gap).append(bag),
                1f,BossBar.Color.GREEN,BossBar.Overlay.NOTCHED_10);
        bars.setGlobal(BossBarHub.Slot.BANK,bankBar,null);
        long started=System.currentTimeMillis();
        bankBarTask=new org.bukkit.scheduler.BukkitRunnable(){
            @Override public void run(){
                double left=1.0-(System.currentTimeMillis()-started)/12_000.0;
                if(left<=0||closed){
                    cancel();bankBarTask=null;bankBar=null;
                    bars.setGlobal(BossBarHub.Slot.BANK,null,null);
                    return;
                }
                bankBar.progress((float)left);
            }
        }.runTaskTimer(plugin,4L,4L);
    }
    private void scheduleNextBankTopUp(long now){
        long next=now+24L*3_600_000L;
        try{java.nio.file.Files.writeString(bankFile(),Long.toString(next));}
        catch(java.io.IOException failure){plugin.getLogger().log(Level.WARNING,"Bank serwera: nie zapisano terminu",failure);}
        bankNextTopUp=next;
    }
    private String bankNextText(long now){
        long t=bankNextTopUp;
        if(t<0)return "&#FFE47Aza chwilę";
        long m=Math.max(0,(t-now+59_999L)/60_000L);
        return "&#FFE47A"+(m>=60?(m/60)+" godz. "+(m%60)+" min":Math.max(1,m)+" min");
    }
    private long lastRefresh,endsAt,lastSpin,lastDailyCheck,lastMenuRefresh,lastReelSound;
    private org.bukkit.scheduler.BukkitTask acceleratedReel;
    private boolean drawing,cracked,closed,recoveryBlocked,selectingWinner;
    // Fix the selected winner and cutoff while SQL is unavailable. A failed
    // settlement must NOT silently abandon the draw or reroll the winner.
    private record PendingDraw(String day,UUID winner,String name,int participants,
                               long cutoff){}
    private PendingDraw pendingDraw;
    private boolean settlementInFlight;
    private long nextSettlementAttempt;
    private BossBar drawBar;

    public PiggybankService(JavaPlugin plugin,PiggybankRepository repository,
                            EconomyManager economy,RegionManager regions,
                            RankManager ranks,PlayerSessionAccess auth,BossBarHub bars) {
        this.plugin=Objects.requireNonNull(plugin);
        furniture=new pl.lokos.core.manager.BlockModelDisplay(plugin);
        this.repository=Objects.requireNonNull(repository);
        this.economy=Objects.requireNonNull(economy);
        this.regions=Objects.requireNonNull(regions);
        this.ranks=Objects.requireNonNull(ranks);
        this.auth=auth;
        this.bars=Objects.requireNonNull(bars);
        try{
            this.file=pl.lokos.core.config.CoreFileLayout.internal(
                    plugin.getDataFolder().toPath(),"Skarbonka-lokalizacja.json");
            this.pendingStore=new PiggybankPendingStore(
                    pl.lokos.core.config.CoreFileLayout.internal(
                            plugin.getDataFolder().toPath(),
                            "Skarbonka-nierozliczone-losowanie.json"));
        }catch(java.io.IOException failure){
            throw new IllegalStateException("Nie można przenieść dziennika skarbonki; wstrzymano rozliczenia.",failure);
        }
        try{
            pendingStore.load().ifPresent(draw->{
                pendingDraw=new PendingDraw(draw.day(),draw.winner(),
                        draw.name(),draw.participants(),draw.cutoff());
                startedDay=draw.day();
                plugin.getLogger().warning("Skarbonka: wznowiono nierozliczone losowanie "+
                        draw.day()+"; sprawdzam SQL przed próbą wypłaty.");
            });
        }catch(Exception journalError){
            recoveryBlocked=true;
            plugin.getLogger().log(Level.SEVERE,
                    "Skarbonka: uszkodzony dziennik losowania! "+
                    "Wstrzymano losowania, sprawdź plik ręcznie.",journalError);
        }
        try{
            if(Files.exists(file)){
                var saved=JsonParser.parseString(Files.readString(file,StandardCharsets.UTF_8))
                        .getAsJsonObject();
                pad=new Pad(UUID.fromString(saved.get("world").getAsString()),
                        saved.get("x").getAsInt(),saved.get("y").getAsInt(),
                        saved.get("z").getAsInt(),saved.has("yaw")?saved.get("yaw").getAsFloat():null);
            }
        }catch(Exception error){
            plugin.getLogger().log(Level.SEVERE,
                    "Nieprawidłowy Skarbonka-lokalizacja.json — skarbonka nieaktywna",error);
        }
    }
    private void main(Runnable action){
        if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,action);
    }
    public boolean admin(Player player){
        var rank=ranks.snapshot().forPlayer(player.getUniqueId());
        if(player.isOp())return true;
        if(rank==null)return false;
        String id=rank.name().toLowerCase(Locale.ROOT);
        return Set.of("admin","wlasciciel","właściciel","owner").contains(id);
    }
    private boolean allowed(Player player){
        return player!=null&&player.isOnline()&&
                (auth==null||auth.authenticated(player.getUniqueId()));
    }
    private Location location(){
        if(pad==null)return null;
        World world=Bukkit.getWorld(pad.world());
        if(world==null||!world.isChunkLoaded(pad.x()>>4,pad.z()>>4))return null;
        Block block=world.getBlockAt(pad.x(),pad.y(),pad.z());
        return block.getType()==Material.BARREL
                ?block.getLocation().add(.5,.5,.5):null;
    }
    /** Small piggy-bank icon (core:piggybank_icon) instead of a gold ingot or barrel. */
    private static ItemStack pigIcon(ItemStack item){
        var meta=item.getItemMeta();
        meta.setItemModel(new NamespacedKey("core","piggybank_icon"));
        item.setItemMeta(meta);
        return item;
    }
    private final NamespacedKey placementKey=new NamespacedKey("core","skarbonka_place");
    /** Issued from the admin panel. It is not a random barrel. */
    private ItemStack placementItem(Player admin){
        ItemStack item=new ItemStack(Material.BARREL);
        var meta=item.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.ItemStyle.itemName("&#FFE47A&lSKARBONKA SERWERA"));
        meta.lore(GuiTheme.lore(
                "&#A8B7C9Postaw na głównym spawnie.",
                "&#89E5B0Zbiera 1% obrotu rynku.",
                "&#687A8CUsunięcie: /skarbonka usun"));
        meta.lore(pl.lokos.core.helpers.ItemStyle.lore(meta.lore()));
        meta.getPersistentDataContainer().set(placementKey,
                org.bukkit.persistence.PersistentDataType.STRING,
                admin.getUniqueId().toString());
        meta.setItemModel(new NamespacedKey("core","piggybank_icon"));
        item.setItemMeta(meta);
        return item;
    }
    private boolean marked(ItemStack item){
        return item!=null&&item.getType()==Material.BARREL&&item.hasItemMeta()
                &&item.getItemMeta().getPersistentDataContainer().has(placementKey,
                        org.bukkit.persistence.PersistentDataType.STRING);
    }
    /** This is the only placement operation: a successful normal BlockPlaceEvent. */
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void guardPlacement(BlockPlaceEvent event){
        if(!marked(event.getItemInHand()))return;
        Player player=event.getPlayer();
        var owner=event.getItemInHand().getItemMeta().getPersistentDataContainer()
                .get(placementKey,org.bukkit.persistence.PersistentDataType.STRING);
        Region spawn=regions.mainSpawn();
        if(!admin(player)||!player.getUniqueId().toString().equals(owner)
                ||pad!=null||spawn==null||!spawn.contains(
                        event.getBlockPlaced().getWorld().getUID(),
                        event.getBlockPlaced().getX(),event.getBlockPlaced().getZ())){
            event.setCancelled(true);
            Messages.error(player,pad!=null?"Skarbonka już stoi. Usuń ją przez /skarbonka usun."
                    :"Skarbonkę można postawić tylko na głównym spawnie.");
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent event){
        if(!marked(event.getItemInHand()))return;
        if(pad!=null)return;
        Block block=event.getBlockPlaced();
        Region spawn=regions.mainSpawn();
        if(!admin(event.getPlayer())||spawn==null||!spawn.contains(
                block.getWorld().getUID(),block.getX(),block.getZ()))return;
        Location viewer=event.getPlayer().getLocation();
        float yaw=face(viewer.getX()-block.getX()-.5,viewer.getZ()-block.getZ()-.5,viewer.getYaw()+180);
        Pad next=new Pad(block.getWorld().getUID(),block.getX(),block.getY(),block.getZ(),yaw);
        JsonObject json=new JsonObject();
        json.addProperty("world",next.world().toString());
        json.addProperty("x",next.x());json.addProperty("y",next.y());json.addProperty("z",next.z());
        json.addProperty("yaw",next.yaw());
        try{
            Files.createDirectories(file.getParent());
            Path tmp=file.resolveSibling(file.getFileName()+".tmp");
            Files.writeString(tmp,json.toString(),StandardCharsets.UTF_8);
            try{
                Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            }catch(AtomicMoveNotSupportedException unsupported){
                Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);
            }
            removeHologram();
            pad=next;
            keepPadChunkReady();
            render();
            Messages.success(event.getPlayer(),"Skarbonka została postawiona i zapisana.");
        }catch(Exception failure){
            plugin.getLogger().log(Level.SEVERE,"Nie zapisano miejsca skarbonki",failure);
            Messages.error(event.getPlayer(),
                    "Nie zapisano skarbonki. Blok nie jest aktywny; skontaktuj się z administracją.");
        }
    }
    public void unset(Player admin){
        if(!admin(admin)){Messages.unknown(admin);return;}
        if(pad==null){
            Messages.error(admin,"Nie ma ustawionej skarbonki.");return;
        }
        if(drawing||selectingWinner||pendingDraw!=null||settlementInFlight){
            Messages.error(admin,"Poczekaj na zakończenie losowania i rozliczenia SQL.");
            return;
        }
        Pad existing=pad;
        try{
            Files.deleteIfExists(file);
            pad=null;
            removeHologram();
            removePublicReel();
            World world=Bukkit.getWorld(existing.world());
            if(world!=null&&world.isChunkLoaded(existing.x()>>4,existing.z()>>4)){
                Block block=world.getBlockAt(existing.x(),existing.y(),existing.z());
                if(block.getType()==Material.BARREL)block.setType(Material.AIR,false);
            }
            releasePadTicket();
            Messages.success(admin,"Skarbonka usunięta. Nową odbierzesz przez /skarbonka.");
        }catch(Exception failure){
            plugin.getLogger().log(Level.SEVERE,"Nie usunięto skarbonki",failure);
            Messages.error(admin,"Nie usunięto zapisu skarbonki.");
        }
    }
    public void open(Player viewer){
        if(!allowed(viewer)){Messages.error(viewer,"Ta funkcja jest teraz niedostępna.");return;}
        Screen holder=new Screen(viewer.getUniqueId());
        Inventory inv=Bukkit.createInventory(holder,54,
                Colors.guiTitle(GuiTheme.title(drawing?"SKARBONKA • LOSOWANIE":
                        "SKARBONKA • RANKING SPRZEDAŻY")));
        holder.inventory=inv;
        ProfileGuiStyle.fill(inv);
        viewers.put(viewer.getUniqueId(),inv);
        renderMenu(inv,viewer);
        viewer.openInventory(inv);
        pl.lokos.core.gui.GuiSoundService.play(viewer,pl.lokos.core.gui.GuiSoundService.Cue.PIGGYBANK);
    }
    public void summary(Player player){
        repository.summary().whenComplete((value,error)->main(()->{
            if(!player.isOnline())return;
            if(error!=null){Messages.error(player,"Dane skarbonki są teraz niedostępne.");return;}
            Messages.title(player,"SKARBONKA SERWERA");
            Messages.info(player,"Prowizje od początku: "+
                    EconomyManager.format(value.lifetimeCents())+" $.");
            Messages.info(player,"Oczekująca pula: "+
                    EconomyManager.format(value.availableCents())+" $.");
            Messages.info(player,"W tym prowizje rynku: "+
                    EconomyManager.format(value.marketAvailableCents())+" $, "+
                    "zaległe środki dawnego coinflipa: "+EconomyManager.format(
                            value.coinflipAvailableCents())+" $.");
            Messages.info(player,"Suma historyczna zawiera również wypłacone losowania.");
            Messages.info(player,"Codzienne losowanie: 20:00, 3 minuty.");
        }));
    }
    /** Polish local-time countdown, including summer/winter time shifts. */
    private static String timeToDraw(long now){
        ZonedDateTime current=Instant.ofEpochMilli(now).atZone(ZONE);
        ZonedDateTime next=current.toLocalDate()
                .atTime(START_HOUR,START_MINUTE).atZone(ZONE);
        if(!next.isAfter(current))next=next.plusDays(1);
        long minutes=Math.max(0,Duration.between(current,next).toMinutes());
        return (minutes/60)+" godz. "+(minutes%60)+" min";
    }
    private void renderMenu(Inventory inv,Player viewer){
        var sum=cached;
        // Every refresh must remove stale heads when a new draw starts or the
        // viewer moves between pages. Never leave previous player heads behind.
        for(int row=0;row<3;row++)for(int column=0;column<7;column++)
            inv.setItem(10+row*9+column,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        inv.setItem(45,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        inv.setItem(52,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        String total=sum==null?"&#FF727FBrak odczytu SQL":
                "&#FFE47A"+EconomyManager.format(sum.lifetimeCents())+" $";
        String pool=sum==null?"&#FF727FBrak odczytu SQL":
                "&#89E5B0"+EconomyManager.format(sum.availableCents())+" $";
        // Private, current-player odds: one base ticket plus one per sale,
        // using the same capped weight as the SQL-authoritative raffle.
        Map<UUID,Long> sales=new HashMap<>();
        int myRank=0;
        if(sum!=null)for(int i=0;i<sum.sellers().size();i++){
            var seller=sum.sellers().get(i);
            sales.put(seller.id(),seller.soldItems());
            if(seller.id().equals(viewer.getUniqueId()))myRank=i+1;
        }
        long mySold=sales.getOrDefault(viewer.getUniqueId(),0L);
        List<Player> candidates=eligiblePlayers();
        long totalTickets=0;
        for(Player candidate:candidates)
            totalTickets+=PiggybankRafflePolicy.weight(
                    sales.getOrDefault(candidate.getUniqueId(),0L));
        boolean eligible=candidates.stream().anyMatch(p->p.getUniqueId().equals(viewer.getUniqueId()));
        double chance=eligible&&totalTickets>0
                ?100d*PiggybankRafflePolicy.weight(mySold)/totalTickets:0;
        inv.setItem(0,GuiTheme.button(Material.PLAYER_HEAD,
                "&#9CF2FF&lTWÓJ UDZIAŁ W LOSOWANIU",
                "&#E8EEF6Ranking sprzedaży: &#FFE47A"+
                        (myRank==0?"poza rankingiem":"#"+myRank),
                "&#E8EEF6Sprzedane przedmioty: &#89E5B0"+mySold,
                "&#E8EEF6Twoje losy: &#FFE47A"+
                        PiggybankRafflePolicy.weight(mySold),
                "&#89E5B0Orientacyjna szansa: &#FFE47A"+
                        String.format(Locale.ROOT,"%.2f",chance)+"%",
                "&#A8B7C9Szansa zależy od losów aktualnych uczestników."));
        inv.setItem(8,GuiTheme.button(Material.KNOWLEDGE_BOOK,
                "&#FFE47A&lJAK WYGRAĆ SKARBONKĘ?",
                "&#A8B7C9Każdy aktywny uczestnik ma 1 los.",
                "&#89E5B0Każda sprzedana sztuka przedmiotu daje +1 los.",
                "&#A8B7C9Limit 100 000 dodatkowych losów na konto.",
                "&#9CF2FFLosowani są tylko gracze obecni online.",
                "&#687A8CPrzedmioty w skarbonce są tylko wizualizacją losowania."));
        inv.setItem(4,pigIcon(GuiTheme.button(Material.PAPER,
                "&#FFE47A&lSKARBONKA SERWERA",
                "&#E8EEF6Zebrano łącznie: "+total,
                "&#E8EEF6Pula na dziś: "+pool,
                "&#3FD6C6&lBank serwera: &#FFE47A"+(coinflipBank<0?"brak":EconomyManager.format(coinflipBank)+" $"),
                "&#B8C7D8Codziennie +500–5 000 $ • następne za: "+bankNextText(System.currentTimeMillis()),
                "&#B8C7D8Dokładają się też przegrane i opłaty z rynku. Gra: /coinflip",
                "&#E8EEF6Losowanie: &#9CF2FF20:00 &#687A8C• &#FFE47A"+
                        timeToDraw(System.currentTimeMillis()))));
        if(recoveryBlocked){
            inv.setItem(49,GuiTheme.button(Material.BARRIER,
                    "&#FF727F&lLOSOWANIE WSTRZYMANE",
                    "&#A8B7C9Nie można zweryfikować dziennika losowań.",
                    "&#FF727FAutomatyczne wypłaty są zablokowane.",
                    "&#687A8CSkontaktuj się z administracją serwera."));
        }else if(selectingWinner){
            inv.setItem(49,GuiTheme.button(Material.CLOCK,
                    "&#FFE47A&lWERYFIKACJA SPRZEDAŻY",
                    "&#A8B7C9Trwa odczyt najnowszego rankingu SQL.",
                    "&#A8B7C9Szanse obejmują sprzedaż do końca losowania.",
                    "&#687A8CŚrodki nie są jeszcze wypłacane."));
        }else if(pendingDraw!=null&&!drawing){
            inv.setItem(49,GuiTheme.button(Material.CLOCK,
                    "&#FFE47A&lTRWA ROZLICZANIE",
                    "&#A8B7C9Wynik losowania jest już zapisany.",
                    "&#A8B7C9Oczekuje na potwierdzenie bazy SQL.",
                    "&#687A8CPowtórzenie wypłaty nie losuje nowego zwycięzcy."));
        }else if(drawing){
            inv.setItem(49,GuiTheme.button(Material.CLOCK,
                    cracked?"&#FF727F&lSKARBONKA PĘKŁA!":"&#FFE47A&lTRWA LOSOWANIE",
                    "&#A8B7C9Zakończenie za &#FFE47A"+
                            Math.max(0,(endsAt-System.currentTimeMillis()+999)/1000)+" sek.",
                    "&#687A8CTrwa losowanie główek graczy."));
            List<UUID> candidateIds=candidates.stream().map(Player::getUniqueId).toList();
            Map<UUID,Long> weights=new HashMap<>();
            if(sum!=null)for(var seller:sum.sellers())
                weights.put(seller.id(),seller.soldItems());
            for(int slot:new int[]{19,20,21,22,23,24,25}){
                if(candidateIds.isEmpty())break;
                UUID previewId=PiggybankRafflePolicy.draw(candidateIds,weights,random);
                Player sample=Bukkit.getPlayer(previewId);
                if(sample==null)continue;
                inv.setItem(slot,GuiTheme.playerHead(
                        publicIdentity.test(sample.getUniqueId())?sample.getUniqueId():null,
                        "&#D4AF37"+publicName(sample.getUniqueId(),sample.getName(),
                                "Anonimowy gracz"),
                        "&#A8B7C9Losowanie trwa...",
                        "&#687A8CWięcej sprzedaży • więcej losów."));
            }
        }else{
            inv.setItem(49,GuiTheme.button(Material.CLOCK,
                    "&#9CF2FF&lNASTĘPNE LOSOWANIE",
                    "&#A8B7C9Codziennie o 20:00.",
                    "&#A8B7C9Za: &#FFE47A"+timeToDraw(System.currentTimeMillis()),
                    "&#A8B7C9Czas trwania: 3 minuty.",
                    "&#A8B7C9Im więcej sprzedanych przedmiotów, tym większa szansa."));
            if(sum!=null){
                Screen screen=inv.getHolder() instanceof Screen h?h:null;
                int pages=PiggybankPagePolicy.pages(sum.sellers().size());
                int current=screen==null?0:PiggybankPagePolicy.clamp(screen.page,sum.sellers().size());
                if(screen!=null)screen.page=current;
                for(int index=PiggybankPagePolicy.start(current,sum.sellers().size());
                        index<PiggybankPagePolicy.end(current,sum.sellers().size());index++){
                    var seller=sum.sellers().get(index);
                    int local=index-PiggybankPagePolicy.start(current,sum.sellers().size());
                    int slot=(local/7+1)*9+(local%7)+1;
                    String playerName=economy.knownName(seller.id());
                    inv.setItem(slot,GuiTheme.playerHead(
                            publicIdentity.test(seller.id())?seller.id():null,
                            "&#FFE47A#"+(index+1)+" &#E5EAF0"+
                                    publicName(seller.id(),playerName,"Anonimowy sprzedawca"),
                            "&#E8EEF6Sprzedane przedmioty: &#89E5B0"+seller.soldItems(),
                            "&#E8EEF6Oddana prowizja: &#FFE47A"+
                                    EconomyManager.format(seller.contributedCents())+" $"));
                }
                if(current>0)inv.setItem(45,GuiTheme.action(Material.ARROW,
                        "&#FFE47A← Poprzednia strona rankingu"));
                if(current+1<pages)inv.setItem(52,GuiTheme.action(Material.ARROW,
                        "&#FFE47ANastępna strona rankingu →"));
                inv.setItem(48,GuiTheme.button(Material.PAPER,
                        "&#9CF2FFRanking sprzedaży",
                        "&#A8B7C9Strona &#FFE47A"+(current+1)+"&#687A8C / &#FFE47A"+pages,
                        "&#E8EEF6Wszystkich sprzedawców: &#E5EAF0"+
                                sum.sellers().size()));
                int recent=0;
                for(var last:sum.winners()){
                    if(recent>=5)break;
                    inv.setItem(38+recent,GuiTheme.playerHead(
                            publicIdentity.test(last.id())?last.id():null,
                            "&#89E5B0"+publicName(last.id(),last.name(),
                                    "Anonimowy zwycięzca"),
                            "&#A8B7C9Data: &#FFE47A"+last.day(),
                            "&#A8B7C9Wygrana: &#FFE47A"+
                                    EconomyManager.format(last.cents())+" $"));
                    recent++;
                }
            }
        }
        if(admin(viewer)){
            ItemStack give=GuiTheme.button(pad==null?Material.PAPER:Material.BARRIER,
                    pad==null?"&#FFE47A&lODBIERZ SKARBONKĘ":
                            "&#FF727F&lSKARBONKA JUŻ STOI",
                    pad==null?"&#A8B7C9Kliknij, aby otrzymać skarbonkę.":
                            "&#A8B7C9Najpierw usuń obecną: /skarbonka usun",
                    "&#89E5B0Postaw ją na głównym spawnie jak blok.");
            inv.setItem(46,pad==null?pigIcon(give):give);
        }
        inv.setItem(53,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij"));
    }
    private List<Player> eligiblePlayers(){
        return Bukkit.getOnlinePlayers().stream()
                .map(Player.class::cast)
                .filter(this::allowed)
                .toList();
    }
    private void removeHologram(){
        if(hologram!=null){hologram.remove();hologram=null;}
    }
    /** Public, non-persistent visual only. SQL chooses and pays the winner.
     * Spectators at the spawn see the spinning weighted heads without GUI.
     */
    private void updatePublicReel(long now){
        Location center=location();
        if(!drawing||center==null||now<revealAt){removePublicReel();return;}
        List<Player> eligible=eligiblePlayers();
        if(eligible.isEmpty()){removePublicReel();return;}
        if(publicReels.size()!=PiggybankOrbit.HEADS||publicReels.stream().anyMatch(d->!d.isValid()||d.getWorld()!=center.getWorld())){
            removePublicReel();
            for(int i=0;i<PiggybankOrbit.HEADS;i++)publicReels.add(center.getWorld().spawn(center,ItemDisplay.class,d->{
                d.setPersistent(false);d.setGravity(false);d.setBillboard(Display.Billboard.FIXED);
                d.setTeleportDuration(5);d.setInterpolationDuration(5);
                d.setBrightness(new Display.Brightness(15,15));
            }));
        }
        Map<UUID,Long> sold=new HashMap<>();
        if(cached!=null)for(var seller:cached.sellers())sold.put(seller.id(),seller.soldItems());
        var ids=eligible.stream().map(Player::getUniqueId).toList();
        for(int i=0;i<publicReels.size();i++){
            UUID sampled=PiggybankRafflePolicy.draw(ids,sold,random);
            ItemStack head=publicIdentity.test(sampled)?reelHeads.computeIfAbsent(sampled,id->{
                ItemStack item=new ItemStack(Material.PLAYER_HEAD);
                if(item.getItemMeta() instanceof org.bukkit.inventory.meta.SkullMeta meta
                        && pl.lokos.core.helpers.SafePlayerHead.applyOnline(meta,id))item.setItemMeta(meta);
                return item;
            }):new ItemStack(Material.PLAYER_HEAD);
            var point=PiggybankOrbit.at(now,i);Location target=center.clone().add(point.x(),point.y(),point.z());target.setYaw(point.yaw());
            var display=publicReels.get(i);display.setItemStack(head);display.teleport(target);
        }
        if(now-lastReelSound>=750){
            lastReelSound=now;
            for(Player viewer:center.getWorld().getNearbyPlayers(center,28))
                if(allowed(viewer))viewer.playSound(center,Sound.BLOCK_NOTE_BLOCK_HAT,.20f,.9f+(float)((now/1000L)%5)*.08f);
        }
    }
    private void removePublicReel(){
        for(ItemDisplay display:publicReels)if(display.isValid())display.remove();
        publicReels.clear();reelHeads.clear();
    }
    private void drawOpening(long now){
        Location center=location();if(center==null)return;
        int countdown=(int)Math.max(0,(revealAt-now+999)/1000);
        if(countdown>0){
            if(countdown==lastCountdown)return;lastCountdown=countdown;
            for(Player viewer:center.getWorld().getNearbyPlayers(center,96))if(allowed(viewer)){
                viewer.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#FFE47ASkarbonka za "+countdown),Colors.color("&#BBC8D7Zbierzcie się przy skarbonce na spawnie"),
                        net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(100),java.time.Duration.ofMillis(800),java.time.Duration.ofMillis(100))));
                viewer.playSound(center,Sound.BLOCK_NOTE_BLOCK_PLING,.35f,1.1f);
            }
            return;
        }
        if(burstAnnounced)return;burstAnnounced=true;
        for(Player viewer:center.getWorld().getNearbyPlayers(center,96))if(allowed(viewer)){
            viewer.showTitle(net.kyori.adventure.title.Title.title(Colors.color("&#FFE47ASKARBONKA WYBUCHŁA!"),Colors.color("&#BBC8D7Główki krążą wokół niej • trwa losowanie")));
            viewer.playSound(center,Sound.ENTITY_GENERIC_EXPLODE,.45f,1.25f);
            viewer.spawnParticle(Particle.EXPLOSION,center.clone().add(0,.6,0),1,0,0,0,0);
            viewer.spawnParticle(Particle.FIREWORK,center.clone().add(0,.8,0),48,1,.6,1,.04);
            SafeFlashParticle.show(viewer,center.clone().add(0,.7,0),Color.fromRGB(255,228,122),1,.3,.3,.3);
        }
    }
    private void render(){
        Location at=location();
        if(at==null){removeHologram();return;}
        if(hologram==null||!hologram.isValid()||hologram.getWorld()!=at.getWorld()){
            removeHologram();
            hologram=at.getWorld().spawn(at.clone().add(0,3.5,0),TextDisplay.class,display->{
                display.setPersistent(false);
                display.setGravity(false);
                display.setBillboard(Display.Billboard.CENTER);
                display.setShadowed(true);
                display.setDefaultBackground(false);display.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));
            });
        }
        String all=cached==null?"&#FF727FBrak odczytu SQL":
                "&#FFE47A"+EconomyManager.format(cached.lifetimeCents())+" $";
        String pending=cached==null?"&#FF727FBrak odczytu SQL":
                "&#89E5B0"+EconomyManager.format(cached.availableCents())+" $";
        String status=recoveryBlocked?"&#FF727FLOSOWANIE WSTRZYMANE • AUDYT DZIENNIKA":
                selectingWinner?"&#FFE47AWERYFIKACJA RANKINGU SQL":
                drawing?"&#FFE47A&lTRWA LOSOWANIE • "+
                Math.max(0,(endsAt-System.currentTimeMillis())/1000)+"s":
                pendingDraw!=null?"&#FFB65CTRWA ROZLICZANIE PULI W SQL":
                "&#9CF2FFLosowanie za: &#FFE47A"+timeToDraw(System.currentTimeMillis());
        String last=cached==null||cached.winners().isEmpty()?"brak":
                publicName(cached.winners().getFirst().id(),
                        cached.winners().getFirst().name(),"Anonimowy zwycięzca");
        String bank=coinflipBank<0?"brak":EconomyManager.format(coinflipBank)+" $";
        long clock=System.currentTimeMillis();
        var gap=net.kyori.adventure.text.Component.text(" ");
        var pig=pl.lokos.core.manager.SidebarSkin.glyph("bag");
        var vault=pl.lokos.core.manager.SidebarSkin.glyph("wallet");
        hologram.text(net.kyori.adventure.text.Component.empty()
                .append(pig).append(gap).append(Colors.color("&#FFD24A&lSKARBONKA SERWERA")).append(gap).append(pig)
                .append(Colors.color(
                "\n&#DCE5F0Pula do losowania: "+pending+
                "\n&#DCE5F0Zebrano łącznie: "+all+
                "\n"+status+
                "\n&#DCE5F0Ostatni zwycięzca: &#FFE47A"+last+"\n "))
                .append(net.kyori.adventure.text.Component.newline())
                .append(vault).append(gap).append(Colors.color("&#3FD6C6&lBANK SERWERA")).append(gap).append(vault)
                .append(Colors.color(
                "\n&#DCE5F0Saldo: &#3FD6C6&l"+bank+
                "\n&#DCE5F0Zasilanie: &#89E5B0codziennie +500–5 000 $"+
                "\n&#DCE5F0Następne za: "+bankNextText(clock)+
                "\n&#B8C7D8Zasila grę: &#9CF2FF/coinflip"+
                "\n\n&#6FE3CFKliknij prawym, aby &notworzyć")));
    }
    /** Refresh only players who are still watching their original GUI. */
    private void refreshViewers(){
        for(var entry:new ArrayList<>(viewers.entrySet())){
            Player player=Bukkit.getPlayer(entry.getKey());
            if(player!=null&&player.isOnline()
                    &&player.getOpenInventory().getTopInventory()==entry.getValue())
                renderMenu(entry.getValue(),player);
        }
    }
    private static float face(double dx,double dz,float fallback){
        return dx*dx+dz*dz<.01?fallback:(float)Math.toDegrees(Math.atan2(-dx,dz));
    }

    public void deposit(){
        if(!closed&&pad!=null){
            coinShow.deposit();
            lastRefresh=Math.min(lastRefresh,System.currentTimeMillis()-55_000L);
        }
    }

    /** One server-local tick per second. SQL reads are throttled to 1/minute. */
    public void tick(){
        if(closed||!plugin.isEnabled())return;
        keepPadChunkReady();
        if(furniture!=null){Location modelAt=location();if(modelAt==null){furniture.remove(PiggybankCoinShow.KEY);coinShow.clear();}else{
            Location padBlock=modelAt.getBlock().getLocation();
            furniture.show(PiggybankCoinShow.KEY,padBlock,PiggybankCoinShow.PIG_MODEL,
                    PiggybankCoinShow.SCALE,PiggybankCoinShow.lift(PiggybankCoinShow.SCALE));
            ItemDisplay pig=furniture.display(PiggybankCoinShow.KEY);
            if(pig!=null){
                var spawn=regions.mainSpawn();
                float yaw=pad.yaw()!=null?pad.yaw():spawn==null||spawn.spawn()==null?180f:
                        face(spawn.spawn().x()-modelAt.getX(),spawn.spawn().z()-modelAt.getZ(),180f);
                // Model front is the display's -Z side, so turn it half a circle to face the viewer.
                float shown=yaw+180f;shown=((shown+180f)%360f+360f)%360f-180f;
                if(Math.abs(pig.getYaw()-shown)>.01f)pig.setRotation(shown,0);
            }
            coinShow.tick(furniture,padBlock);
        }}
        long now=System.currentTimeMillis();
        if(now-lastRefresh>=60_000L){
            lastRefresh=now;
            dailyBankTopUp(now);
            economy.coinflipBankBalance().whenComplete((bank,bankError)->{if(bankError==null&&bank!=null)coinflipBank=bank;});
            repository.summary().whenComplete((value,error)->main(()->{
                if(error!=null){
                    plugin.getLogger().log(Level.WARNING,"Skarbonka: nie odczytano salda SQL",error);
                    cached=null;removeHologram();return;
                }
                cached=value;render();
            }));
        }
        render();
        if(recoveryBlocked)return; // Fail-closed on malformed/inaccessible journal.
        if(!drawing&&now-lastMenuRefresh>=10_000L){
            lastMenuRefresh=now;
            refreshViewers();
        }
        if(selectingWinner)return;
        if(pendingDraw!=null&&!drawing){
            settlePending();
            return;
        }
        if(drawing){
            drawOpening(now);
            if(drawBar!=null){
                long duration=cracked?45_000L:180_000L;
                double fraction=Math.clamp(1.0-(endsAt-now)/(double)duration,0.0,1.0);
                long remaining=Math.max(0,(endsAt-now+999)/1000);
                drawBar.name(Colors.color(pl.lokos.core.manager.HudMessages.piggybank(endsAt-now)));
                drawBar.progress((float)fraction);
            }
            if(now-lastSpin>=1000){
                lastSpin=now;
                if(acceleratedReel==null)updatePublicReel(now);
                refreshViewers();
            }
            if(now>=revealAt)emitEffects(now);
            if(now>=endsAt)finishDraw();
            return;
        }
        LocalDateTime local=LocalDateTime.ofInstant(Instant.ofEpochMilli(now),ZONE);
        String day=local.toLocalDate().toString();
        // Catch up after restart or SQL outage. Never drop the day's draw
        // simply because nobody was online at the exact minute 20:00.
        // The UNIQUE daily SQL key, not this in-memory gate, is authoritative.
        if(local.getHour()>=START_HOUR&&!day.equals(startedDay)
                &&now-lastDailyCheck>=60_000L
                &&cached!=null&&cached.availableCents()>0
                &&location()!=null&&!eligiblePlayers().isEmpty()){
            lastDailyCheck=now;
            repository.drawn(day).whenComplete((done,error)->main(()->{
                if(error!=null){
                    plugin.getLogger().log(Level.WARNING,
                            "Skarbonka: historia dnia niedostępna, spróbuję ponownie",error);
                    return;
                }
                if(Boolean.TRUE.equals(done)){startedDay=day;return;}
                if(!drawing&&location()!=null&&!eligiblePlayers().isEmpty()
                        &&cached!=null&&cached.availableCents()>0){
                    startedDay=day;
                    startDraw();
                }
            }));
        }
    }
    private void startDraw(){
        if(drawing||cached==null||cached.availableCents()<1)return;
        cracked=cached.availableCents()>=1_000_000L&&random.nextInt(100)<30;
        drawing=true;
        removePublicReel();
        lastSpin=0;
        revealAt=System.currentTimeMillis()+5000;lastCountdown=-1;burstAnnounced=false;
        endsAt=revealAt+(cracked?45_000L:180_000L);
        drawBar=BossBar.bossBar(Component.empty(),0f,
                cracked?BossBar.Color.RED:BossBar.Color.BLUE,BossBar.Overlay.PROGRESS);
        bars.setGlobal(BossBarHub.Slot.PIGGYBANK,drawBar,pad.world());
        {
            // One small cosmetic task animates all six heads around the barrel.
            acceleratedReel=Bukkit.getScheduler().runTaskTimer(plugin,()->{
                if(drawing&&!closed)updatePublicReel(System.currentTimeMillis());
            },0L,5L);
        }
        refreshViewers();
        for(Player player:Bukkit.getOnlinePlayers())
            player.sendMessage(Colors.color(cracked?
                    "&#FF0055• &#BBC8D7Skarbonka: przyspieszone losowanie! &#FFE47A/spawn":
                    "&#FFE47A• &#BBC8D7Rozpoczęło się losowanie skarbonki. &#FFE47A/spawn"));
    }
    /** Low-cost always-on rings; nearby clients only, no persistent entities. */
    private long ringStep;
    /** Every 2 ticks: a short moving arc of both rings and a glint, so the idle swirl is smooth. */
    public void particleTick(){
        if(closed||!plugin.isEnabled()||drawing||recoveryBlocked)return;
        Location center=location();
        if(center==null)return;
        long step=ringStep++;
        float phase=(float)(step*.11);
        var warm=new Particle.DustOptions(Color.fromRGB(255,204,85),1.35f);
        var cold=new Particle.DustOptions(Color.fromRGB(115,216,246),1.10f);
        var warmRing=pl.lokos.core.crates.CrateOrbit.circle(24,1.13,.28,phase);
        var coldRing=pl.lokos.core.crates.CrateOrbit.tilted(18,.86,.72,-phase,Math.PI/3.0);
        for(Player spectator:center.getWorld().getNearbyPlayers(center,30)){
            for(int i=(int)(step%4);i<warmRing.size();i+=4){var point=warmRing.get(i);
                spectator.spawnParticle(Particle.DUST,center.clone().add(
                        point.x(),point.y(),point.z()),1,0,0,0,0,warm);}
            for(int i=(int)(step%4);i<coldRing.size();i+=4){var point=coldRing.get(i);
                spectator.spawnParticle(Particle.DUST,center.clone().add(
                        point.x(),point.y(),point.z()),1,0,0,0,0,cold);}
            spectator.spawnParticle(Particle.END_ROD,center.clone().add(Math.cos(step*.57)*.45,.1,Math.sin(step*.57)*.45),
                    0,0,1,0,0.05);
            if(step%3==0)spectator.spawnParticle(Particle.END_ROD,
                    center.clone().add(0,1.5+.12*Math.sin(phase),0),
                    1,.15,.2,.15,.01);
        }
    }
    private void emitEffects(long now){
        Location center=location();
        if(center==null)return;
        World world=center.getWorld();
        double phase=now/700d;
        var gold=new Particle.DustOptions(Color.fromRGB(255,205,74),1.4f);
        var blue=new Particle.DustOptions(cracked?Color.fromRGB(255,80,105):
                Color.fromRGB(110,218,237),1.2f);
        for(Player player:world.getNearbyPlayers(center,28)){
            for(var point:pl.lokos.core.crates.CrateOrbit.circle(24,1.28,.24,phase))
                player.spawnParticle(Particle.DUST,center.clone().add(
                        point.x(),point.y(),point.z()),1,0,0,0,0,gold);
            for(var point:pl.lokos.core.crates.CrateOrbit.tilted(
                    24,1.03,.95,-phase,Math.PI/2.8))
                player.spawnParticle(Particle.DUST,center.clone().add(
                        point.x(),point.y(),point.z()),1,0,0,0,0,blue);
            for(int i=0;i<12;i++){
                double a=phase+i*Math.PI/6;
                player.spawnParticle(Particle.DUST,
                        center.clone().add(Math.cos(a)*1.25,
                                .55+.65*Math.sin(a),Math.sin(a)*.90),
                        1,0,0,0,0,new Particle.DustOptions(
                                cracked?Color.fromRGB(255,80,105):
                                        Color.fromRGB(255,205,74),1.2f));
            }
            if(now/1000%3==0)
                player.spawnParticle(Particle.END_ROD,center.clone().add(0,1.2,0),
                        2,.55,.3,.55,.01);
            // Cosmetic fireworks once every 15 seconds: no spawned damaging rockets.
            if(now/1000%15==0){
                var flash=center.clone().add(0,2.3,0);
                SafeFlashParticle.show(player,flash,
                        Color.fromRGB(255,205,74),2,.18,.18,.18);
                player.spawnParticle(Particle.FIREWORK,flash,25,.7,.65,.7,.06);
                player.playSound(flash,Sound.ENTITY_FIREWORK_ROCKET_BLAST,.45f,1.25f);
            }
        }
    }
    private void finishDraw(){
        if(!drawing)return;
        drawing=false;
        if(acceleratedReel!=null){acceleratedReel.cancel();acceleratedReel=null;}
        removePublicReel();
        bars.setGlobal(BossBarHub.Slot.PIGGYBANK,null,null);
        drawBar=null;
        // The verification state must become visible BEFORE any menu refresh.
        selectingWinner=true;
        refreshViewers();
        // A seller can complete a market sale during the last 60 seconds.
        // Do not select from the once-per-minute UI cache: take an authoritative
        // fresh SQL snapshot AFTER the animation and BEFORE choosing a winner.
        repository.summary().whenComplete((latest,error)->main(()->{
            if(closed)return;
            selectingWinner=false;
            if(error!=null||latest==null){
                plugin.getLogger().log(Level.WARNING,
                        "Skarbonka: brak bieżącego rankingu sprzedaży, losowanie odroczone",
                        error);
                startedDay="";
                cached=null;
                lastRefresh=0;
                render();
                refreshViewers();
                return;
            }
            cached=latest;
            refreshViewers();
            List<Player> players=eligiblePlayers();
            if(players.isEmpty()||latest.availableCents()<1){
                plugin.getLogger().warning(
                        "Skarbonka: brak graczy online albo środków; losowanie odroczone");
                startedDay="";
                lastRefresh=0;
                render();
                refreshViewers();
                return;
            }
            Map<UUID,Long> sales=new HashMap<>();
            for(var seller:latest.sellers())
                sales.put(seller.id(),seller.soldItems());
            UUID winningId=PiggybankRafflePolicy.draw(
                    players.stream().map(Player::getUniqueId).toList(),sales,random);
            Player selected=players.stream().filter(p->
                    p.getUniqueId().equals(winningId)).findFirst().orElseThrow();
            persistAndSettle(selected,players.size());
        }));
    }
    private void persistAndSettle(Player selected,int participants){
        PendingDraw picked=new PendingDraw(startedDay,selected.getUniqueId(),
                selected.getName(),participants,System.currentTimeMillis());
        // Selection becomes immutable ONLY after its intent survives disk.
        // If disk is inaccessible, do NOT credit money or select anew.
        try{
            pendingStore.save(new PiggybankPendingStore.Pending(
                    picked.day(),picked.winner(),picked.name(),picked.participants(),
                    picked.cutoff()));
        }catch(Exception journalError){
            recoveryBlocked=true;
            plugin.getLogger().log(Level.SEVERE,
                    "Skarbonka: nie zapisano zwycięzcy. Wypłata zablokowana.",journalError);
            return;
        }
        pendingDraw=picked;
        nextSettlementAttempt=0;
        settlePending();
    }

    /**
     * Payout retry is distinct from the visible draw. Every retry has the
     * SAME day, winner and cutoff. EconomyManager's journal and the SQL
     * UNIQUE(day_key) protect against duplicate rewards and concurrent servers.
     */
    private void settlePending(){
        PendingDraw draw=pendingDraw;
        if(draw==null||settlementInFlight||closed
                ||System.currentTimeMillis()<nextSettlementAttempt)return;
        settlementInFlight=true;
        // Reconcile the UNIQUE daily draw before retrying a possibly committed
        // transfer whose acknowledgement was lost.
        repository.drawn(draw.day()).whenComplete((alreadyDone,checkError)->main(()->{
            if(draw!=pendingDraw)return;
            if(checkError!=null){
                settlementFailed(draw,checkError);
                return;
            }
            if(Boolean.TRUE.equals(alreadyDone)){
                pendingDraw=null;
                settlementInFlight=false;
                clearPendingJournal();
                lastRefresh=0;
                return;
            }
            repository.poolAt(draw.cutoff()).whenComplete((pool,poolError)->main(()->{
                if(draw!=pendingDraw)return;
                if(poolError!=null||pool==null||pool<=0){
                    settlementFailed(draw,poolError==null
                            ?new IllegalStateException("Brak puli dla zapisanej daty odcięcia")
                            :poolError);
                    return;
                }
                var hook=repository.payoutHook(draw.day(),draw.winner(),
                        draw.name(),pool,draw.cutoff(),draw.participants());
                economy.payPiggybank(draw.winner(),draw.name(),pool,
                        draw.day(),hook).whenComplete((result,failure)->main(()->{
                    if(draw!=pendingDraw)return;
                    if(failure!=null||result==null||!result.changed()){
                        settlementFailed(draw,failure==null
                                ?new IllegalStateException(
                                        "Zapis wypłaty nie potwierdził nowej operacji")
                                :failure);
                        return;
                    }
                    pendingDraw=null;
                    settlementInFlight=false;
                    clearPendingJournal();
                    lastRefresh=0;
                    refreshViewers();
                    for(Player online:Bukkit.getOnlinePlayers())
                        online.sendMessage(Colors.color(
                                "&#2ECC71• &#BDC3C7Skarbonka&#7F8C8D: &#F1C40F"+
                                publicName(draw.winner(),draw.name(),"Anonimowy gracz")+
                                " &#BDC3C7wygrał &#2ECC71"+EconomyManager.format(pool)+" $"));
                    // Firework visuals are sent only after the durable SQL payout;
                    // never spawn damaging rockets or grant cosmetic item entities.
                    Location podium=location();
                    if(podium!=null)for(Player spectator:podium.getWorld()
                            .getNearbyPlayers(podium,35)){
                        spectator.spawnParticle(Particle.FIREWORK,
                                podium.clone().add(0,2.0,0),32,.65,.8,.65,.06);
                        spectator.playSound(podium,
                                Sound.ENTITY_FIREWORK_ROCKET_TWINKLE,.6f,1.2f);
                    }
                    Player selected=Bukkit.getPlayer(draw.winner());
                    if(selected!=null&&selected.isOnline()){
                        selected.showTitle(net.kyori.adventure.title.Title.title(
                                Colors.color("&#FFE47A&lSKARBONKA &#FAFAF7• GRATULACJE"),
                                Colors.color("&#89E5B0+"+EconomyManager.format(pool)+" $")));
                        selected.getWorld().spawnParticle(Particle.END_ROD,
                                selected.getLocation().add(0,1,0),45,.7,1,.7,.05);
                        selected.playSound(selected.getLocation(),
                                Sound.UI_TOAST_CHALLENGE_COMPLETE,1,1.1f);
                    }
                }));
            }));
        }));
    }
    private void clearPendingJournal(){
        try{
            pendingStore.clear();
        }catch(java.io.IOException error){
            // SQL already committed: leave the file for harmless reconciliation
            // on restart rather than risk a second payout.
            plugin.getLogger().log(Level.SEVERE,
                    "Skarbonka: nie usunięto rozliczonego dziennika. "+
                    "SQL zostanie sprawdzone po restarcie.",error);
        }
    }
    private void settlementFailed(PendingDraw draw,Throwable error){
        settlementInFlight=false;
        nextSettlementAttempt=System.currentTimeMillis()+60_000L;
        plugin.getLogger().log(Level.SEVERE,
                "Skarbonka: wypłata SQL niepotwierdzona, zachowano zwycięzcę "+
                        draw.winner()+" i cutoff="+draw.cutoff()+
                        ", ponowna próba za 60s (day="+draw.day()+")",error);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void click(PlayerInteractEvent event){
        if(event.getHand()!=org.bukkit.inventory.EquipmentSlot.HAND||(event.getAction()!=Action.RIGHT_CLICK_BLOCK&&event.getAction()!=Action.LEFT_CLICK_BLOCK)||pad==null
                ||!pad.matches(event.getClickedBlock()))return;
        event.setCancelled(true);
        open(event.getPlayer());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void breakPad(BlockBreakEvent event){
        if(pad!=null&&pad.matches(event.getBlock()))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void clickMenu(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Screen screen))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)
                ||!player.getUniqueId().equals(screen.viewer)
                ||event.getClickedInventory()!=screen.inventory
                ||!GuiInteractionPolicy.action(event.getRawSlot(),screen.inventory.getSize(),
                    event.getClick(),event.getCursor()==null
                        ||event.getCursor().getType().isAir()))return;
        int slot=event.getRawSlot();
        if(slot==53){
            Bukkit.getScheduler().runTask(plugin,(Runnable)player::closeInventory);
            return;
        }
        if(slot==46&&admin(player)&&event.getClick().isLeftClick()){
            if(pad!=null){
                Messages.error(player,"Najpierw usuń obecną skarbonkę: /skarbonka usun.");
                return;
            }
            ItemStack item=placementItem(player);
            var overflow=player.getInventory().addItem(item);
            if(!overflow.isEmpty()){
                Messages.error(player,"Zwolnij miejsce w ekwipunku.");
                return;
            }
            Bukkit.getScheduler().runTask(plugin,(Runnable)player::closeInventory);
            Messages.success(player,"Otrzymano skarbonkę. Postaw ją na głównym spawnie.");
            return;
        }
        if(drawing||cached==null||!event.getClick().isLeftClick())return;
        int pages=PiggybankPagePolicy.pages(cached.sellers().size());
        if(slot==45&&screen.page>0)screen.page--;
        else if(slot==52&&screen.page+1<pages)screen.page++;
        else return;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(player.isOnline()&&player.getOpenInventory().getTopInventory()==screen.inventory)
                renderMenu(screen.inventory,player);
        });
    }
    @EventHandler public void dragMenu(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Screen)
            event.setCancelled(true);
    }
    @EventHandler public void closeMenu(InventoryCloseEvent event){
        if(event.getInventory().getHolder() instanceof Screen screen)
            viewers.remove(screen.viewer,screen.inventory);
    }
    @Override public void close(){
        closed=true;
        if(bankBarTask!=null){bankBarTask.cancel();bankBarTask=null;bars.setGlobal(BossBarHub.Slot.BANK,null,null);}
        if(furniture!=null)furniture.close();
        if(acceleratedReel!=null){acceleratedReel.cancel();acceleratedReel=null;}
        bars.setGlobal(BossBarHub.Slot.PIGGYBANK,null,null);
        releasePadTicket();
        removeHologram();
        removePublicReel();
        viewers.clear();
    }
}
