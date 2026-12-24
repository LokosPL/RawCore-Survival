package pl.lokos.core.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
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
 * The bank of the server: a safe (iron block with a door) with a hologram that shows the balance of the Coinflip bank, and the
 * schedule that tops the bank up every 2–5 days with 500–4 000 $ (it is part of the /eventy calendar).
 * An administrator creates the safe with {@code /bank stworz}. The balance itself lives in the SQL Coinflip bank;
 * this class only reads it, shows it and adds the scheduled top-ups.
 */
public final class BankSafeService implements Listener,AutoCloseable {
    private record Pad(UUID world,int x,int y,int z,BlockFace face){
        boolean matches(Block block){
            return block!=null&&block.getWorld().getUID().equals(world)
                    &&block.getX()==x&&block.getY()==y&&block.getZ()==z;
        }
    }
    private static final class Screen implements InventoryHolder {
        final UUID viewer;
        final Map<Integer,Runnable> actions=new HashMap<>();
        /** The statement is open to every player; the safe panel is for administrators. */
        final boolean everyone;
        Inventory inventory;
        Screen(UUID viewer,boolean everyone){this.viewer=viewer;this.everyone=everyone;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final JavaPlugin plugin;
    private final EconomyManager economy;
    private final CoinflipService coinflip;
    private final Predicate<Player> admin;
    private final Path padFile,scheduleFile;
    private final NamespacedKey placementKey;
    private volatile DiscordFeed discord=DiscordFeed.NONE;
    private Pad pad;
    private TextDisplay hologram;
    private BlockDisplay door;
    /** The real safe model (core:bank_sejf) for players with the resource pack; the others keep the iron block and its door. */
    private final pl.lokos.core.manager.BlockModelDisplay furniture;
    private volatile java.util.function.Predicate<Player> modelAudience=player->false;
    private static final String MODEL_KEY="sejf",MODEL="core:bank_sejf",WHEEL="core:bank_sejf_wheel";
    /** What players without the pack see in place of the barrier. */
    private static org.bukkit.block.data.BlockData blockLook(){return Material.IRON_BLOCK.createBlockData();}
    /** Angle of the wheel on the door; it turns when somebody opens the bank or the server tops it up. */
    private float wheel;private boolean wheelTurning;
    private final BankLedger ledger;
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
        Path book;
        try{book=pl.lokos.core.config.CoreFileLayout.internal(root,"Bank-serwera-ksiega.json");}
        catch(java.io.IOException unusable){book=root.resolve("Bank-serwera-ksiega.json");}
        furniture=new pl.lokos.core.manager.BlockModelDisplay(plugin);
        ledger=new BankLedger(book);
        coinflip.onBankMove(move->ledger.add(new BankLedger.Entry(move.at(),move.text(),move.cents(),move.income())));
        loadPad();
        loadSchedule();
        ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,40L,20L);
    }
    public void setModelAudience(java.util.function.Predicate<Player> audience){
        modelAudience=Objects.requireNonNull(audience);
        furniture.audience(audience);
    }
    public void setDiscordFeed(DiscordFeed feed){discord=feed==null?DiscordFeed.NONE:feed;}

    // ---- files ----
    private void loadPad(){
        try{
            if(!Files.exists(padFile))return;
            JsonObject json=JsonParser.parseString(Files.readString(padFile,StandardCharsets.UTF_8)).getAsJsonObject();
            pad=new Pad(UUID.fromString(json.get("world").getAsString()),json.get("x").getAsInt(),
                    json.get("y").getAsInt(),json.get("z").getAsInt(),
                    json.has("face")?BlockFace.valueOf(json.get("face").getAsString()):BlockFace.SOUTH);
        }catch(Exception damaged){
            plugin.getLogger().log(Level.WARNING,"Bank serwera: nieprawidłowy plik sejfu, sejf nieaktywny",damaged);
        }
    }
    private void savePad()throws java.io.IOException{
        JsonObject json=new JsonObject();
        json.addProperty("world",pad.world().toString());
        json.addProperty("x",pad.x());json.addProperty("y",pad.y());json.addProperty("z",pad.z());
        json.addProperty("face",pad.face().name());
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
        // Older versions planned the next top-up up to five days ahead.
        long next=BankSchedule.next(System.currentTimeMillis());
        if(nextAt<=0L||nextAt>next){nextAt=next;saveSchedule();}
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
        return BankSchedule.dayLines(List.copyOf(history),day);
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
        if(!topUpRunning&&now>=nextAt&&now>=retryAt)settle();
        render();
    }
    /** 18:00: fill the reserve up, or hand the surplus over to the piggy bank, or leave everything as it is. */
    private void settle(){
        topUpRunning=true;
        economy.coinflipBankBalance().whenComplete((balance,error)->main(()->{
            topUpRunning=false;
            if(error!=null||balance==null){later(error);return;}
            bank=balance;bankReadAt=System.currentTimeMillis();
            long missing=BankSchedule.missing(balance);
            if(missing>0){topUp(missing,false,"Zasilenie serwera");return;}
            if(BankSchedule.surplus(balance)<1){planned();return;}
            topUpRunning=true;
            economy.coinflipSurplus(java.util.UUID.randomUUID(),CoinflipRules.SURPLUS).whenComplete((moved,failure)->main(()->{
                topUpRunning=false;
                if(failure!=null||moved==null){later(failure);return;}
                planned();bankReadAt=0L;
                if(moved<1)return;
                ledger.add(new BankLedger.Entry(System.currentTimeMillis(),"Nadwyżka dla Skarbonki",moved,false));
                turnWheel();
                card("BANK SERWERA • NADWYŻKA","Bank oddał "+EconomyManager.format(moved)+" $ do Skarbonki.","Losowanie dla graczy dziś o 20:00 • /skarbonka","/skarbonka");
                discord.post("Nadwyżka banku w Skarbonce","Bank serwera oddał **"+EconomyManager.format(moved)+" $** do Skarbonki.\n\nLosowanie dziś o **20:00**. Szansę ma każdy, kto sprzedaje na rynku i jest wtedy online.",0x3FD6C6);
            }));
        }));
    }
    private void planned(){nextAt=BankSchedule.next(System.currentTimeMillis());saveSchedule();}
    private void later(Throwable error){
        plugin.getLogger().log(Level.WARNING,"Bank serwera: nie udało się rozliczyć banku, ponowię za 5 minut",error);
        retryAt=System.currentTimeMillis()+5*60_000L;
    }
    /** Manual top-ups of an admin do not move the schedule. */
    private void topUp(long cents,boolean manual,String label){
        topUpRunning=true;
        economy.coinflipTopUp(cents).whenComplete((balance,error)->main(()->{
            topUpRunning=false;
            if(error!=null||balance==null){
                later(error);return;
            }
            bank=balance;bankReadAt=System.currentTimeMillis();
            long done=System.currentTimeMillis();
            history.add(new BankSchedule.Top(done,cents));
            ledger.add(new BankLedger.Entry(done,label,cents,true));
            while(history.size()>20)history.remove(0);
            if(!manual)nextAt=BankSchedule.next(done);
            saveSchedule();
            turnWheel();
            announce(cents,balance);
        }));
    }
    /** One notice card like the other server events, and a post on Discord. */
    private void announce(long cents,long balance){
        String amount=EconomyManager.format(cents),total=EconomyManager.format(balance);
        card("BANK SERWERA • ZASILENIE","Serwer dorzucił +"+amount+" $ do banku Coinflipa.","Saldo banku: "+total+" $ • zagraj: /coinflip","/coinflip");
        for(Player online:Bukkit.getOnlinePlayers()){
            // A short coin chime and a line above the hotbar, so the top-up is noticed without a bossbar.
            online.playSound(online,Sound.ENTITY_EXPERIENCE_ORB_PICKUP,.8f,1.3f);
            Bukkit.getScheduler().runTaskLater(plugin,()->{
                if(online.isOnline())online.playSound(online,Sound.BLOCK_NOTE_BLOCK_CHIME,.8f,1.6f);
            },4L);
            Bukkit.getScheduler().runTaskLater(plugin,()->{
                if(online.isOnline())online.playSound(online,Sound.BLOCK_NOTE_BLOCK_CHIME,.8f,2.0f);
            },8L);
            online.sendActionBar(Colors.color("&#3FD6C6&lBANK SERWERA &#687A8C• &#89E5B0+"+amount+" $ &#E8EEF6do banku Coinflipa"));
        }
        discord.post("Bank serwera zasilony",
                "Serwer dorzucił **"+amount+" $** do banku Coinflipa.\n\nSaldo banku: **"+total+" $**\n"
                        +"Zagraj z innym graczem albo z bankiem: `/coinflip`!",0x3FD6C6);
    }
    private static void card(String title,String first,String second,String command){
        var card=new pl.lokos.core.chat.AutoAnnouncementCatalog.Notice(title,List.of(first,second),command,false,"[moneta]");
        for(Player online:Bukkit.getOnlinePlayers())online.sendMessage(pl.lokos.core.chat.AutoAnnouncementCatalog.render(card,online));
    }
    /** {@code /bank zasil <kwota>}: an administrator adds a fixed amount (the schedule stays as it was). */
    public void manualTopUp(Player who,long cents){
        if(!admin.test(who)){Messages.unknown(who);return;}
        if(cents<100L||cents>100_000_00L){Messages.error(who,"Kwota od 1 do 100 000 $.");return;}
        if(topUpRunning){Messages.info(who,"Trwa zasilanie banku. Spróbuj za chwilę.");return;}
        plugin.getLogger().info("Bank serwera: "+who.getName()+" zasila bank ręcznie kwotą "+EconomyManager.format(cents)+" $.");
        topUp(cents,true,"Zasilenie ręczne • "+who.getName());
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
        // The world keeps an invisible barrier under the model: a click or a hit has nothing to uncover.
        if(block.getType()==Material.VAULT||block.getType()==Material.IRON_BLOCK)block.setType(Material.BARRIER,false);
        return block.getType()==Material.BARRIER?block.getLocation().add(.5,.5,.5):null;
    }
    private ItemStack placementItem(Player who){
        ItemStack item=new ItemStack(Material.IRON_BLOCK);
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
        return item!=null&&item.getType()==Material.IRON_BLOCK&&item.hasItemMeta()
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
        float yaw=event.getPlayer().getLocation().getYaw();
        BlockFace[] looking={BlockFace.SOUTH,BlockFace.WEST,BlockFace.NORTH,BlockFace.EAST};
        BlockFace front=looking[Math.floorMod(Math.round(yaw/90f),4)].getOppositeFace(); // the door faces the builder
        Pad next=new Pad(block.getWorld().getUID(),block.getX(),block.getY(),block.getZ(),front);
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
                if(block.getType()==Material.BARRIER||block.getType()==Material.IRON_BLOCK||block.getType()==Material.VAULT)block.setType(Material.AIR,false);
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
        turnWheel();
        statement(event.getPlayer(),0,BankLedger.Filter.ALL);
        Bukkit.getScheduler().runTaskLater(plugin,()->{if(!closed&&pad!=null)furniture.standIn(block.getLocation(),blockLook());},2L);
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
        if(door!=null){door.remove();door=null;}
        furniture.remove(MODEL_KEY);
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
                display.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(),new org.joml.Quaternionf(),
                        new org.joml.Vector3f(.8f,.8f,.8f),new org.joml.Quaternionf()));
            });
        }
        ensureDoor(at);
        showModel(at);
        long now=System.currentTimeMillis();
        String balance=bank<0?"&#A8B7C9sprawdzam…":"&#FFE47A&l"+EconomyManager.format(bank)+" $";
        var status=coinflip.status();
        String tables=status.tables()==0?"&#BBC8D7brak":"&#89E5B0"+status.tables();
        String body="\n"+balance+
                "\n&#BBC8D7Otwarte stoły Coinflip: "+tables+
                "\n&#BBC8D7Rozliczenie "+BankSchedule.left(nextAt-now)+
                "\n&#70D6E8Kliknij sejf, aby zobaczyć historię";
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

    /** Players with the pack see the model; the others see an iron block with an iron door. */
    private void showModel(Location centre){
        Location block=centre.getBlock().getLocation();
        furniture.show(MODEL_KEY,block,MODEL);
        furniture.standIn(block,blockLook());
        var display=furniture.display(MODEL_KEY);
        if(display!=null){
            placeWheel(0);
            furniture.turn(MODEL_KEY,switch(pad.face()){case SOUTH->0f;case WEST->90f;case NORTH->180f;default->-90f;});
        }
        if(door!=null)for(Player viewer:centre.getWorld().getPlayers()){
            if(viewer.getLocation().distanceSquared(centre)>64*64)continue;
            if(modelAudience.test(viewer))viewer.hideEntity(plugin,door);else viewer.showEntity(plugin,door);
        }
    }

    /** The wheel is a model of its own, drawn around its axis, in front of the round door. */
    private void placeWheel(int ticks){
        var part=furniture.extra(MODEL_KEY,"wheel",WHEEL,false);
        if(part==null||ticks==0&&part.getTransformation().getTranslation().lengthSquared()>0f)return;
        part.setInterpolationDelay(0);part.setInterpolationDuration(ticks);
        part.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(0f,.6f/16f,9.2f/16f),
                new org.joml.Quaternionf().rotateZ((float)Math.toRadians(wheel)),new org.joml.Vector3f(1,1,1),new org.joml.Quaternionf()));
    }
    /** One full turn, in three steps because a display always takes the shorter way round. */
    private void turnWheel(){
        if(wheelTurning||furniture.display(MODEL_KEY)==null)return;
        wheelTurning=true;
        for(int step=0;step<3;step++)Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(closed)return;
            wheel=(wheel-120f)%360f;placeWheel(6);
        },step*6L);
        Bukkit.getScheduler().runTaskLater(plugin,()->wheelTurning=false,20L);
        Location at=location();
        if(at!=null)at.getWorld().playSound(at,Sound.BLOCK_IRON_TRAPDOOR_OPEN,.35f,1.5f);
    }

    /**
     * The door of the safe: a closed iron trapdoor stood upright on the face that looks at the builder (a block display,
     * nothing is saved in the world). The rotation is built around the centre of the block, then moved out by the thickness
     * of the trapdoor so it sits on the outside of the iron block.
     */
    private void ensureDoor(Location centre){
        if(door!=null&&door.isValid()&&door.getWorld()==centre.getWorld())return;
        if(door!=null)door.remove();
        BlockFace face=pad.face();
        float turn=0f;
        for(int quarter=0;quarter<4;quarter++){
            org.joml.Vector3f probe=new org.joml.Vector3f(0,0,-1).rotateY(quarter*(float)(Math.PI/2));
            if(Math.abs(probe.x-face.getModX())<.01f&&Math.abs(probe.z-face.getModZ())<.01f){turn=quarter*(float)(Math.PI/2);break;}
        }
        org.joml.Quaternionf spin=new org.joml.Quaternionf().rotateY(turn);
        org.joml.Quaternionf lay=new org.joml.Quaternionf().rotateY(turn).rotateX((float)(Math.PI/2));
        org.joml.Vector3f middle=new org.joml.Vector3f(.5f,.5f,.5f);
        org.joml.Vector3f moved=lay.transform(new org.joml.Vector3f(middle));
        org.joml.Vector3f outward=spin.transform(new org.joml.Vector3f(0,0,-0.1895f));
        org.joml.Vector3f shift=new org.joml.Vector3f(middle).add(outward).sub(moved);
        Location corner=centre.clone().add(-.5,-.5,-.5);
        door=centre.getWorld().spawn(corner,BlockDisplay.class,display->{
            display.setPersistent(false);
            display.setVisibleByDefault(false);
            display.setBlock(Material.IRON_TRAPDOOR.createBlockData("[half=bottom,open=false,facing=north]"));
            display.setTransformation(new org.bukkit.util.Transformation(shift,lay,new org.joml.Vector3f(1,1,1),new org.joml.Quaternionf()));
            display.setViewRange(.6f);
        });
    }

    // ---- statement: incomes and expenses of the bank, for every player ----
    private static final int[] ENTRY_SLOTS={19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    /** Icon from the resource pack for players who have it; the others see the plain material. */
    private ItemStack icon(Player viewer,Material material,String model,String title,String... lines){
        ItemStack item=GuiTheme.button(material,title,lines);
        if(modelAudience.test(viewer))item.editMeta(meta->meta.setItemModel(NamespacedKey.fromString(model)));
        return item;
    }

    public void statement(Player viewer,int page,BankLedger.Filter filter){
        Screen screen=new Screen(viewer.getUniqueId(),true);
        var list=ledger.list(filter);
        int pages=BankLedger.pages(list.size(),ENTRY_SLOTS.length);
        int shown=Math.max(0,Math.min(page,pages-1));
        Inventory inv=Bukkit.createInventory(screen,54,Colors.guiTitle(GuiTheme.title("BANK SERWERA")));
        screen.inventory=inv;
        ProfileGuiStyle.fill(inv);
        long now=System.currentTimeMillis();
        String balance=bank<0?"&#A8B7C9sprawdzam…":"&#FFE47A"+EconomyManager.format(bank)+" $";
        filter(screen,inv,viewer,2,BankLedger.Filter.INCOME,filter,Material.EMERALD,"core:bank_in","&#89E5B0Przychody",
                "&#E8EEF6Razem: &#89E5B0+"+EconomyManager.format(ledger.total(true))+" $","&#BBC8D75% z gier, przegrane z bankiem, opłaty rynku i serwer.");
        filter(screen,inv,viewer,4,BankLedger.Filter.ALL,filter,Material.IRON_BLOCK,MODEL,"&#FFE47ASejf banku",
                "&#E8EEF6W środku: "+balance,"&#E8EEF6Rozliczenie: &#FFE47A"+BankSchedule.left(nextAt-now)+" &#BBC8D7("+BankSchedule.forecast(bank)+")",
                "&#BBC8D7Z tych pieniędzy wypłacamy wygrane z bankiem.");
        filter(screen,inv,viewer,6,BankLedger.Filter.EXPENSE,filter,Material.REDSTONE,"core:bank_out","&#FF727FWydatki",
                "&#E8EEF6Razem: &#FF727F-"+EconomyManager.format(ledger.total(false))+" $","&#BBC8D7Wygrane graczy i nadwyżka dla Skarbonki.");
        if(list.isEmpty()){
            inv.setItem(31,GuiTheme.button(Material.PAPER,"&#BBC8D7Brak wpisów",
                    "&#BBC8D7Pierwszy pojawi się po grze lub wpłacie serwera."));
        }
        for(int i=0;i<ENTRY_SLOTS.length;i++){
            int index=shown*ENTRY_SLOTS.length+i;
            if(index>=list.size())break;
            var entry=list.get(index);
            boolean gift=entry.income()&&entry.text().startsWith("Zasilenie");
            String amount=EconomyManager.format(entry.cents());
            inv.setItem(ENTRY_SLOTS[i],icon(viewer,gift?Material.GOLD_INGOT:entry.income()?Material.EMERALD:Material.REDSTONE,
                    gift?"core:bank_top":entry.income()?"core:bank_in":"core:bank_out",
                    entry.income()?"&#89E5B0+"+amount+" $":"&#FF727F-"+amount+" $",
                    "&#E8EEF6"+entry.text().replace(" • ",": "),"&#BBC8D7"+BankLedger.date(entry.at())));
        }
        if(shown>0){
            inv.setItem(45,GuiTheme.action(Material.ARROW,"&#70D6E8← Nowsze wpisy","&#BBC8D7Strona "+shown+" z "+pages));
            screen.actions.put(45,()->statement(viewer,shown-1,filter));
        }
        inv.setItem(47,GuiTheme.button(Material.BOOK,"&#9CF2FFJak działa bank?",
                "&#89E5B0Rośnie: &#BBC8D75% z każdej gry, przegrane z bankiem","&#BBC8D7i 1% ze sprzedaży na rynku.",
                "&#FF727FMaleje: &#BBC8D7gdy gracz wygra z bankiem.",
                "&#E8EEF6Codziennie o 18:00:","&#BBC8D7• poniżej "+EconomyManager.format(CoinflipRules.RESERVE)+" $ serwer dokłada brakującą część,",
                "&#BBC8D7• powyżej "+EconomyManager.format(CoinflipRules.SURPLUS)+" $ nadwyżka idzie do Skarbonki","&#BBC8D7i ktoś z graczy ją wygrywa o 20:00.","&#BBC8D7Widać ostatnie "+BankLedger.MAX+" wpisów."));
        inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF727FZamknij"));
        screen.actions.put(49,viewer::closeInventory);
        inv.setItem(51,GuiTheme.action(Material.GOLD_NUGGET,"&#FFE47AZagraj w Coinflip","&#BBC8D7Z innym graczem albo z bankiem.",
                "&#70D6E8Kliknij, aby zagrać"));
        screen.actions.put(51,()->coinflip.open(viewer));
        if(shown+1<pages){
            inv.setItem(53,GuiTheme.action(Material.ARROW,"&#70D6E8Starsze wpisy →","&#BBC8D7Strona "+(shown+2)+" z "+pages));
            screen.actions.put(53,()->statement(viewer,shown+1,filter));
        }
        viewer.openInventory(inv);
        pl.lokos.core.gui.GuiSoundService.play(viewer,pl.lokos.core.gui.GuiSoundService.Cue.OPEN);
        bankReadAt=0L;
    }

    /** A tile that also chooses which entries are listed. */
    private void filter(Screen screen,Inventory inv,Player viewer,int slot,BankLedger.Filter own,BankLedger.Filter now,Material material,String model,String title,String... lines){
        var lore=new ArrayList<>(List.of(lines));
        lore.add(own==now?"&#89E5B0✔ To teraz oglądasz":own==BankLedger.Filter.ALL?"&#70D6E8Kliknij, aby pokazać wszystkie wpisy":"&#70D6E8Kliknij, aby pokazać tylko te wpisy");
        inv.setItem(slot,icon(viewer,material,model,title,lore.toArray(String[]::new)));
        if(own!=now)screen.actions.put(slot,()->statement(viewer,0,own));
    }

    // ---- /bank stworz ----
    public void open(Player viewer){
        if(!admin.test(viewer)){Messages.unknown(viewer);return;}
        Screen screen=new Screen(viewer.getUniqueId(),false);
        Inventory inv=Bukkit.createInventory(screen,27,Colors.guiTitle(GuiTheme.title("BANK SERWERA • SEJF")));
        screen.inventory=inv;
        ProfileGuiStyle.fill(inv);
        long now=System.currentTimeMillis();
        String balance=bank<0?"&#A8B7C9sprawdzam…":"&#FFE47A"+EconomyManager.format(bank)+" $";
        inv.setItem(4,GuiTheme.button(Material.NETHER_STAR,"&#3FD6C6&lBANK SERWERA",
                "&#E8EEF6Aktualny status banku: "+balance,
                "&#E8EEF6Rozliczenie: &#FFE47A"+BankSchedule.left(nextAt-now)+" &#A8B7C9("+BankSchedule.at(nextAt)+")",
                "&#A8B7C9Wtedy: &#FFE47A"+BankSchedule.forecast(bank)+"&#A8B7C9.",
                "&#A8B7C9Z banku Coinflipa korzystają gracze (/coinflip)."));
        if(pad==null){
            inv.setItem(11,icon(viewer,Material.IRON_BLOCK,MODEL,"&#FFE47A&lODBIERZ SEJF",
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
        calendar.add("&#687A8CSerwer dokłada tylko, gdy bank ma mniej niż "+EconomyManager.format(CoinflipRules.RESERVE)+" $.");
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
        if(action==null||!screen.everyone&&!admin.test(player))return;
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
        furniture.close();
    }
}
