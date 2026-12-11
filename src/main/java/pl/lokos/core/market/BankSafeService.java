package pl.lokos.core.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.notifications.DiscordFeed;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * The bank of the server: a safe (vault block) with a hologram that shows the balance of the Coinflip bank, and the
 * schedule that tops the bank up every 2–5 days with 500–10 000 $ (it is part of the /eventy calendar).
 * An administrator creates the safe with {@code /bank stworz}. The balance itself lives in the SQL Coinflip bank;
 * this class only reads it, shows it and adds the scheduled top-ups.
 */
public final class BankSafeService implements Listener,AutoCloseable {
    private record Pad(UUID world,int x,int y,int z){
        boolean matches(Block block){
            return block!=null&&block.getWorld().getUID().equals(world)
                    &&block.getX()==x&&block.getY()==y&&block.getZ()==z;
        }
    }
    private static final class Screen implements InventoryHolder {
        final UUID viewer;
        final Map<Integer,Runnable> actions=new HashMap<>();
        Inventory inventory;
        Screen(UUID viewer){this.viewer=viewer;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final JavaPlugin plugin;
    private final EconomyManager economy;
    private final CoinflipService coinflip;
    private final Predicate<Player> admin;
    private final SecureRandom random=new SecureRandom();
    private final Path padFile,scheduleFile;
    private final NamespacedKey placementKey;
    private volatile DiscordFeed discord=DiscordFeed.NONE;
    private Pad pad;
    private TextDisplay hologram;
    private String hologramText="";
    private volatile long bank=-1;
    private long bankReadAt;
    private boolean reading;
    private volatile long nextAt;
    private final List<BankSchedule.Top> history=new ArrayList<>();
    private boolean topUpRunning;
    private long retryAt;
    private boolean closed;
    private final org.bukkit.scheduler.BukkitTask ticker;

    public BankSafeService(JavaPlugin plugin,EconomyManager economy,CoinflipService coinflip,Predicate<Player> admin){
        this.plugin=Objects.requireNonNull(plugin);
        this.economy=Objects.requireNonNull(economy);
        this.coinflip=Objects.requireNonNull(coinflip);
        this.admin=Objects.requireNonNull(admin);
        this.placementKey=new NamespacedKey("core","bank_sejf_place");
        Path root=plugin.getDataFolder().toPath();
        Path pads,schedule;
        try{
            pads=pl.lokos.core.config.CoreFileLayout.internal(root,"Bank-serwera-sejf.json");
            schedule=pl.lokos.core.config.CoreFileLayout.internal(root,"Bank-serwera-harmonogram.json");
        }catch(java.io.IOException unusable){
            pads=root.resolve("Bank-serwera-sejf.json");
            schedule=root.resolve("Bank-serwera-harmonogram.json");
        }
        padFile=pads;scheduleFile=schedule;
        loadPad();
        loadSchedule();
        ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,40L,20L);
    }
    public void setDiscordFeed(DiscordFeed feed){discord=feed==null?DiscordFeed.NONE:feed;}

    // ---- files ----
    private void loadPad(){
        try{
            if(!Files.exists(padFile))return;
            JsonObject json=JsonParser.parseString(Files.readString(padFile,StandardCharsets.UTF_8)).getAsJsonObject();
            pad=new Pad(UUID.fromString(json.get("world").getAsString()),json.get("x").getAsInt(),
                    json.get("y").getAsInt(),json.get("z").getAsInt());
        }catch(Exception damaged){
            plugin.getLogger().log(Level.WARNING,"Bank serwera: nieprawidłowy plik sejfu, sejf nieaktywny",damaged);
        }
    }
    private void savePad()throws java.io.IOException{
        JsonObject json=new JsonObject();
        json.addProperty("world",pad.world().toString());
        json.addProperty("x",pad.x());json.addProperty("y",pad.y());json.addProperty("z",pad.z());
        write(padFile,json.toString());
    }
    private void loadSchedule(){
        try{
            if(Files.exists(scheduleFile)){
                JsonObject json=JsonParser.parseString(Files.readString(scheduleFile,StandardCharsets.UTF_8)).getAsJsonObject();
                nextAt=json.has("nextAt")?json.get("nextAt").getAsLong():0L;
                if(json.has("history"))for(var element:json.getAsJsonArray("history")){
                    JsonObject top=element.getAsJsonObject();
                    history.add(new BankSchedule.Top(top.get("at").getAsLong(),top.get("cents").getAsLong()));
                }
            }
        }catch(Exception damaged){
            plugin.getLogger().log(Level.WARNING,"Bank serwera: nieprawidłowy harmonogram, planuję od nowa",damaged);
            nextAt=0L;
        }
        if(nextAt<=0L){
            nextAt=BankSchedule.planNext(System.currentTimeMillis(),BankSchedule.daysFor(random.nextInt(1000)));
            saveSchedule();
        }
    }
    private void saveSchedule(){
        JsonObject json=new JsonObject();
        json.addProperty("nextAt",nextAt);
        JsonArray array=new JsonArray();
        for(var top:history){
            JsonObject entry=new JsonObject();
            entry.addProperty("at",top.at());entry.addProperty("cents",top.cents());
            array.add(entry);
        }
        json.add("history",array);
        try{write(scheduleFile,json.toString());}
        catch(java.io.IOException failure){plugin.getLogger().log(Level.WARNING,"Bank serwera: nie zapisano harmonogramu",failure);}
    }
    private static void write(Path file,String text)throws java.io.IOException{
        Path parent=file.toAbsolutePath().getParent();
        if(parent!=null)Files.createDirectories(parent);
        Path temp=file.resolveSibling(file.getFileName()+".tmp");
        Files.writeString(temp,text,StandardCharsets.UTF_8);
        try{Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);}
        catch(java.nio.file.AtomicMoveNotSupportedException unsupported){
            Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ---- what the calendar shows ----
    public List<String> dayLines(LocalDate day){
        return BankSchedule.dayLines(nextAt,List.copyOf(history),day,System.currentTimeMillis());
    }
    public List<String> nowLines(){
        return BankSchedule.nowLines(nextAt,bank,System.currentTimeMillis());
    }
    /** Re-read the balance soon (after a round of Coinflip, a top-up or a forfeited deposit). */
    public void refreshSoon(){bankReadAt=0L;}

    // ---- top-ups ----
    private void tick(){
        if(closed||!plugin.isEnabled())return;
        long now=System.currentTimeMillis();
        if(!reading&&now-bankReadAt>=30_000L){
            reading=true;
            economy.coinflipBankBalance().whenComplete((value,error)->main(()->{
                reading=false;
                bankReadAt=System.currentTimeMillis();
                if(error==null&&value!=null)bank=value;
            }));
        }
        if(!topUpRunning&&now>=nextAt&&now>=retryAt)topUp(now,0L,false);
        render();
    }
    /** {@code fixedCents} 0 draws the amount; manual top-ups of an admin do not move the schedule. */
    private void topUp(long now,long fixedCents,boolean manual){
        topUpRunning=true;
        long cents=fixedCents>0?fixedCents:BankSchedule.amountCents(random.nextInt(9_501));
        economy.coinflipTopUp(cents).whenComplete((balance,error)->main(()->{
            topUpRunning=false;
            if(error!=null||balance==null){
                plugin.getLogger().log(Level.WARNING,"Bank serwera: nie udało się zasilić banku, ponowię za 5 minut",error);
                retryAt=System.currentTimeMillis()+5*60_000L;
                return;
            }
            bank=balance;bankReadAt=System.currentTimeMillis();
            long done=System.currentTimeMillis();
            history.add(new BankSchedule.Top(done,cents));
            while(history.size()>20)history.remove(0);
            if(!manual)nextAt=BankSchedule.planNext(done,BankSchedule.daysFor(random.nextInt(1000)));
            saveSchedule();
            announce(cents,balance);
        }));
    }
    /** One notice card like the other server events, and a post on Discord. */
    private void announce(long cents,long balance){
        String amount=EconomyManager.format(cents),total=EconomyManager.format(balance);
        var card=new pl.lokos.core.chat.AutoAnnouncementCatalog.Notice("BANK SERWERA • ZASILENIE",
                List.of("Serwer dorzucił +"+amount+" $ do banku Coinflipa.","Saldo banku: "+total+" $ • zagraj: /coinflip"),
                "/coinflip",false,"[moneta]");
        for(Player online:Bukkit.getOnlinePlayers())
            online.sendMessage(pl.lokos.core.chat.AutoAnnouncementCatalog.render(card,online));
        discord.post("Bank serwera zasilony",
                "Serwer dorzucił **"+amount+" $** do banku Coinflipa.\n\nSaldo banku: **"+total+" $**\n"
                        +"Następne zasilenie: "+BankSchedule.at(nextAt)+" (co 2–5 dni, 500–10 000 $). Zagraj w `/coinflip`!",0x3FD6C6);
    }
    /** {@code /bank zasil <kwota>}: an administrator adds a fixed amount (the schedule stays as it was). */
    public void manualTopUp(Player who,long cents){
        if(!admin.test(who)){Messages.unknown(who);return;}
        if(cents<100L||cents>100_000_00L){Messages.error(who,"Kwota od 1 do 100 000 $.");return;}
        if(topUpRunning){Messages.info(who,"Trwa zasilanie banku. Spróbuj za chwilę.");return;}
        plugin.getLogger().info("Bank serwera: "+who.getName()+" zasila bank ręcznie kwotą "+EconomyManager.format(cents)+" $.");
        topUp(System.currentTimeMillis(),cents,true);
        Messages.success(who,"Zasilono bank kwotą "+EconomyManager.format(cents)+" $.");
    }

    // ---- safe ----
    private void main(Runnable action){
        if(!closed&&plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,action);
    }
    private Location location(){
        if(pad==null)return null;
        World world=Bukkit.getWorld(pad.world());
        if(world==null||!world.isChunkLoaded(pad.x()>>4,pad.z()>>4))return null;
        Block block=world.getBlockAt(pad.x(),pad.y(),pad.z());
        return block.getType()==Material.VAULT?block.getLocation().add(.5,.5,.5):null;
    }
    private ItemStack placementItem(Player who){
        ItemStack item=new ItemStack(Material.VAULT);
        var meta=item.getItemMeta();
        meta.displayName(ItemStyle.itemName("&#3FD6C6&lSEJF BANKU SERWERA"));
        meta.lore(ItemStyle.lore(GuiTheme.lore(
                "&#A8B7C9Postaw w wybranym miejscu.",
                "&#89E5B0Nad sejfem pojawi się stan banku Coinflipa.",
                "&#687A8CUsunięcie: /bank usun")));
        meta.getPersistentDataContainer().set(placementKey,PersistentDataType.STRING,who.getUniqueId().toString());
        item.setItemMeta(meta);
        return item;
    }
    private boolean marked(ItemStack item){
        return item!=null&&item.getType()==Material.VAULT&&item.hasItemMeta()
                &&item.getItemMeta().getPersistentDataContainer().has(placementKey,PersistentDataType.STRING);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void guardPlacement(BlockPlaceEvent event){
        if(!marked(event.getItemInHand()))return;
        Player player=event.getPlayer();
        var owner=event.getItemInHand().getItemMeta().getPersistentDataContainer().get(placementKey,PersistentDataType.STRING);
        if(!admin.test(player)||!player.getUniqueId().toString().equals(owner)||pad!=null){
            event.setCancelled(true);
            Messages.error(player,pad!=null?"Sejf banku już stoi. Usuń go przez /bank usun.":"Tego sejfu nie możesz postawić.");
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent event){
        if(!marked(event.getItemInHand())||pad!=null||!admin.test(event.getPlayer()))return;
        Block block=event.getBlockPlaced();
        Pad next=new Pad(block.getWorld().getUID(),block.getX(),block.getY(),block.getZ());
        Pad before=pad;
        pad=next;
        try{
            savePad();
            removeHologram();
            bankReadAt=0L;
            render();
            Messages.success(event.getPlayer(),"Sejf banku został postawiony i zapisany.");
        }catch(java.io.IOException failure){
            pad=before;
            plugin.getLogger().log(Level.SEVERE,"Nie zapisano miejsca sejfu banku",failure);
            Messages.error(event.getPlayer(),"Nie zapisano sejfu. Blok nie jest aktywny; skontaktuj się z administracją.");
        }
    }
    public void unset(Player who){
        if(!admin.test(who)){Messages.unknown(who);return;}
        if(pad==null){Messages.error(who,"Sejf banku nie jest postawiony.");return;}
        Pad existing=pad;
        try{
            Files.deleteIfExists(padFile);
            pad=null;
            removeHologram();
            World world=Bukkit.getWorld(existing.world());
            if(world!=null&&world.isChunkLoaded(existing.x()>>4,existing.z()>>4)){
                Block block=world.getBlockAt(existing.x(),existing.y(),existing.z());
                if(block.getType()==Material.VAULT)block.setType(Material.AIR,false);
            }
            Messages.success(who,"Sejf banku usunięty. Nowy odbierzesz przez /bank stworz.");
        }catch(java.io.IOException failure){
            plugin.getLogger().log(Level.SEVERE,"Nie usunięto sejfu banku",failure);
            Messages.error(who,"Nie usunięto zapisu sejfu.");
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void interact(PlayerInteractEvent event){
        if(pad==null||event.getAction()!=Action.RIGHT_CLICK_BLOCK||event.getHand()!=EquipmentSlot.HAND)return;
        Block block=event.getClickedBlock();
        if(block==null||!pad.matches(block))return;
        event.setCancelled(true);
        coinflip.open(event.getPlayer());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void breakBlock(BlockBreakEvent event){
        if(pad==null||!pad.matches(event.getBlock()))return;
        event.setCancelled(true);
        Messages.info(event.getPlayer(),admin.test(event.getPlayer())?"Sejf banku usuniesz komendą /bank usun.":"Sejfu banku nie można zniszczyć.");
    }
    @EventHandler(ignoreCancelled=true) public void explode(EntityExplodeEvent event){
        if(pad!=null)event.blockList().removeIf(pad::matches);
    }
    @EventHandler(ignoreCancelled=true) public void explode(BlockExplodeEvent event){
        if(pad!=null)event.blockList().removeIf(pad::matches);
    }

    // ---- hologram ----
    private void removeHologram(){
        if(hologram!=null){hologram.remove();hologram=null;}
        hologramText="";
    }
    private static String gradient(String text,int from,int to,boolean bold){
        StringBuilder out=new StringBuilder();
        int n=Math.max(1,text.length()-1);
        for(int i=0;i<text.length();i++){
            double t=(double)i/n;
            int r=(int)Math.round(((from>>16)&255)*(1-t)+((to>>16)&255)*t);
            int g=(int)Math.round(((from>>8)&255)*(1-t)+((to>>8)&255)*t);
            int b=(int)Math.round((from&255)*(1-t)+(to&255)*t);
            out.append(String.format("&#%02X%02X%02X",r,g,b)).append(bold?"&l":"").append(text.charAt(i));
        }
        return out.toString();
    }
    private void render(){
        Location at=location();
        if(at==null){removeHologram();return;}
        if(hologram==null||!hologram.isValid()||hologram.getWorld()!=at.getWorld()){
            removeHologram();
            hologram=at.getWorld().spawn(at.clone().add(0,2.25,0),TextDisplay.class,display->{
                display.setPersistent(false);
                display.setGravity(false);
                display.setBillboard(Display.Billboard.CENTER);
                display.setShadowed(true);
                display.setViewRange(.5f);
                display.setDefaultBackground(false);
                display.setBackgroundColor(Color.fromARGB(0,0,0,0));
            });
        }
        long now=System.currentTimeMillis();
        String balance=bank<0?"&#A8B7C9sprawdzam…":"&#FFE47A&l"+EconomyManager.format(bank)+" $";
        var status=coinflip.status();
        String banker=status.seated()==null?"&#89E5B0wolny":"&#FF727Fzajęty &#A8B7C9• &#E5EAF0"+status.seated();
        String queue=status.queue()==0?"":" &#A8B7C9• kolejka: &#FFE47A"+status.queue();
        String body="\n&#E8EEF6Aktualny status banku: "+balance+
                "\n&#E8EEF6Bankier: "+banker+queue+
                "\n&#B8C7D8Następne zasilenie: &#FFE47A"+BankSchedule.left(nextAt-now)+
                "\n\n&#6FE3CFKliknij prawym, aby zagrać w Coinflip";
        if(!body.equals(hologramText)){
            var gap=Component.text(" ");
            var wallet=pl.lokos.core.manager.SidebarSkin.glyph("wallet");
            hologram.text(Component.empty()
                    .append(wallet).append(gap)
                    .append(Colors.color(gradient("BANK SERWERA",0x3FD6C6,0xFFE47A,true)))
                    .append(gap).append(wallet)
                    .append(Colors.color(body)));
            hologramText=body;
        }
    }

    // ---- /bank stworz ----
    public void open(Player viewer){
        if(!admin.test(viewer)){Messages.unknown(viewer);return;}
        Screen screen=new Screen(viewer.getUniqueId());
        Inventory inv=Bukkit.createInventory(screen,27,Colors.guiTitle(GuiTheme.title("BANK SERWERA • SEJF")));
        screen.inventory=inv;
        ProfileGuiStyle.fill(inv);
        long now=System.currentTimeMillis();
        String balance=bank<0?"&#A8B7C9sprawdzam…":"&#FFE47A"+EconomyManager.format(bank)+" $";
        inv.setItem(4,GuiTheme.button(Material.NETHER_STAR,"&#3FD6C6&lBANK SERWERA",
                "&#E8EEF6Aktualny status banku: "+balance,
                "&#E8EEF6Następne zasilenie: &#FFE47A"+BankSchedule.left(nextAt-now)+" &#A8B7C9("+BankSchedule.at(nextAt)+")",
                "&#A8B7C9Kwota: losowo &#FFE47A500–10 000 $&#A8B7C9, co 2–5 dni.",
                "&#A8B7C9Z banku Coinflipa korzystają gracze (/coinflip)."));
        if(pad==null){
            inv.setItem(11,GuiTheme.button(Material.VAULT,"&#FFE47A&lODBIERZ SEJF",
                    "&#A8B7C9Postaw sejf w wybranym miejscu.",
                    "&#A8B7C9Nad nim pojawi się informacja o stanie banku.",
                    "&#89E5B0Kliknij, aby otrzymać sejf."));
            screen.actions.put(11,()->giveSafe(viewer));
        }else{
            World world=Bukkit.getWorld(pad.world());
            inv.setItem(11,GuiTheme.button(Material.BARRIER,"&#FF727F&lSEJF JUŻ STOI",
                    "&#E8EEF6Miejsce: &#FFE47A"+(world==null?"?":world.getName())+" "+pad.x()+", "+pad.y()+", "+pad.z(),
                    "&#A8B7C9Najpierw usuń obecny: &#FFE47A/bank usun"));
        }
        List<String> calendar=new ArrayList<>();
        calendar.add("&#E8EEF6Najbliższe: &#FFE47A"+BankSchedule.at(nextAt));
        int shown=0;
        for(int i=history.size()-1;i>=0&&shown<3;i--,shown++){
            var top=history.get(i);
            calendar.add("&#A8B7C9"+BankSchedule.at(top.at())+": &#89E5B0+"+EconomyManager.format(top.cents())+" $");
        }
        if(shown==0)calendar.add("&#A8B7C9Dotąd nie było zasileń.");
        calendar.add("&#687A8CPełny plan: /eventy");
        inv.setItem(15,GuiTheme.button(Material.CLOCK,"&#9CF2FF&lZASILENIA BANKU",calendar.toArray(String[]::new)));
        inv.setItem(8,GuiTheme.button(Material.KNOWLEDGE_BOOK,"&#FFE47A&lKOMENDY",
                "&#E8EEF6/bank stworz &#A8B7C9• ten panel",
                "&#E8EEF6/bank usun &#A8B7C9• usuwa sejf",
                "&#E8EEF6/bank zasil <kwota> &#A8B7C9• ręczne zasilenie"));
        inv.setItem(22,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij"));
        screen.actions.put(22,viewer::closeInventory);
        viewer.openInventory(inv);
        pl.lokos.core.gui.GuiSoundService.play(viewer,pl.lokos.core.gui.GuiSoundService.Cue.OPEN);
        bankReadAt=0L;
    }
    private void giveSafe(Player who){
        if(pad!=null){Messages.error(who,"Najpierw usuń obecny sejf: /bank usun.");return;}
        var overflow=who.getInventory().addItem(placementItem(who));
        if(!overflow.isEmpty()){Messages.error(who,"Zwolnij miejsce w ekwipunku.");return;}
        who.closeInventory();
        Messages.success(who,"Otrzymano sejf banku. Postaw go w wybranym miejscu.");
    }
    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Screen screen))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||!player.getUniqueId().equals(screen.viewer)
                ||event.getClickedInventory()!=screen.inventory
                ||!GuiInteractionPolicy.action(event.getRawSlot(),screen.inventory.getSize(),event.getClick(),
                        event.getCursor()==null||event.getCursor().getType().isAir()))return;
        Runnable action=screen.actions.get(event.getRawSlot());
        if(action==null||!admin.test(player))return;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(player.isOnline()&&player.getOpenInventory().getTopInventory()==screen.inventory)action.run();
        });
    }
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Screen)event.setCancelled(true);
    }
    @Override public void close(){
        closed=true;
        ticker.cancel();
        removeHologram();
    }
}
