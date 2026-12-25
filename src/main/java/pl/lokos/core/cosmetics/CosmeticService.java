package pl.lokos.core.cosmetics;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.cosmetics.CosmeticCatalog.Cosmetic;
import pl.lokos.core.cosmetics.CosmeticCatalog.Slot;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.vouchers.VoucherRepository;

/**
 * Czysto wizualne kosmetyki. Czapki i skrzydła to ItemDisplay jako pasażer gracza (bez dotykania ekwipunku),
 * zbroja Disco to pakiety wyglądu wysyłane obserwatorom (serwerowy ekwipunek się nie zmienia).
 * Wszystko jest czyszczone przy wyjściu, śmierci, teleporcie i wyłączeniu pluginu.
 */
public final class CosmeticService implements Listener {
    private static final int DISCO_RANGE_SQ=48*48;
    private final JavaPlugin plugin;
    private final VoucherRepository repo;
    private final NamespacedKey displayKey;
    private final Map<UUID,Map<Slot,String>> equipped=new ConcurrentHashMap<>();
    private final Map<UUID,List<ItemDisplay>> displays=new HashMap<>();
    private final Map<UUID,Float> bodyYaw=new HashMap<>();
    /** Ostatnia wysłana poza wyświetlacza {yaw, pitch}: nie wysyłamy pakietów, gdy nic się nie zmieniło. */
    private final Map<UUID,float[]> poses=new HashMap<>();
    /** WINGS_TAG: jeden wyświetlacz z całą parą (zapasowy, gdy paczki nie ma); RIGHT/LEFT: połówki machające wokół barku. */
    private static final byte HAT_TAG=1,WINGS_TAG=2,RIGHT_TAG=3,LEFT_TAG=4,OWN_RIGHT_TAG=5,OWN_LEFT_TAG=6,CAPE_TAG=7;
    private final ArmorCapes capes;
    private final Map<UUID,Location> lastPos=new HashMap<>();
    /** Players whose cosmetics are switched off for a moment because they are in water or lava. */
    private final Set<UUID> liquidHidden=new HashSet<>();
    private static final float VIEW_RANGE=0.7f;
    /**
     * Own cosmetics on F5. The server cannot tell first person from F5, so the owner never gets the displays everybody else sees.
     * Instead: the hat (and Disco armour) goes into an empty armour slot of the owner's client only, which the game draws on the
     * body and never in first person, and the wings are two extra displays kept strictly behind the owner's eyes.
     * On by default; the player's data holds only the wish to switch it off.
     */
    private final NamespacedKey f5OffKey;
    private boolean selfView(Player p){return modelsReady()&&!p.getPersistentDataContainer().has(f5OffKey,PersistentDataType.BYTE);}
    private void toggleSelfView(Player p){
        if(!p.getPersistentDataContainer().has(f5OffKey,PersistentDataType.BYTE))p.getPersistentDataContainer().set(f5OffKey,PersistentDataType.BYTE,(byte)1);
        else p.getPersistentDataContainer().remove(f5OffKey);
        refresh(p);
        if(!selfView(p))dropOwnLook(p);
    }
    /** Armour slots of the owner's client that hold a drawn item instead of nothing. */
    private final Map<UUID,Set<EquipmentSlot>> ownLook=new HashMap<>();
    private static final EquipmentSlot[] ARMOR={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    private java.util.function.Predicate<UUID> fighting=id->false;
    /** In a fight the owner's own wings disappear for the owner: a fast turn must never show them. */
    public void setFighting(java.util.function.Predicate<UUID> check){fighting=java.util.Objects.requireNonNull(check);}
    private final Map<UUID,Long> turningUntil=new HashMap<>();
    private CosmeticPreview preview;
    public void setPreview(CosmeticPreview film){preview=film;}
    /** What the owner sees in own empty armour slots: the hat, then Disco armour. */
    private Map<EquipmentSlot,ItemStack> ownParts(Player p){
        Map<EquipmentSlot,ItemStack> look=new EnumMap<>(EquipmentSlot.class);
        if(!selfView(p)||p.getGameMode()==org.bukkit.GameMode.SPECTATOR||hiddenByVanish.contains(p.getUniqueId())
                ||tick<creativePause.getOrDefault(p.getUniqueId(),0L)
                ||!pl.lokos.core.gui.CoreSounds.packLoaded(p))return look;
        Map<Slot,String> state=equipped.getOrDefault(p.getUniqueId(),Map.of());
        if(state.containsKey(Slot.DISCO_ARMOR))look.putAll(discoLook());
        Cosmetic hat=CosmeticCatalog.get(state.get(Slot.HAT));
        if(hat!=null){
            ItemStack drawn=iconItem(hat);
            ItemMeta meta=drawn.getItemMeta();
            meta.displayName(text("&"+hat.color()+hat.title()));
            meta.lore(List.of(text("&#BBC8D7Twój kosmetyk. Tylko wygląd."),text("&#BBC8D7Zdejmiesz go w /profil.")));
            drawn.setItemMeta(meta);
            look.put(EquipmentSlot.HEAD,drawn);
        }
        var inv=p.getInventory();
        ItemStack helmet=inv.getHelmet();
        // A creative client could move the drawn helmet and lose the real one, so there only empty slots are drawn.
        if(hat!=null&&helmet!=null&&!helmet.getType().isAir()&&p.getGameMode()!=org.bukkit.GameMode.CREATIVE){
            ItemStack worn=hatOver(helmet,look.get(EquipmentSlot.HEAD));
            look.keySet().removeIf(slot->{ItemStack real=inv.getItem(slot);return real!=null&&!real.getType().isAir();});
            look.put(EquipmentSlot.HEAD,worn);
        }else look.keySet().removeIf(slot->{ItemStack real=inv.getItem(slot);return real!=null&&!real.getType().isAir();});
        for(ItemStack drawn:look.values())drawn.editPersistentDataContainer(data->data.set(drawnKey,PersistentDataType.BYTE,(byte)1));
        return look;
    }
    /** The real helmet with everything it does, drawn as the hat: others see the hat on the helmet too. */
    private ItemStack hatOver(ItemStack helmet,ItemStack hat){
        ItemStack worn=helmet.clone();
        ItemMeta meta=worn.getItemMeta(),look=hat.getItemMeta();
        if(look.hasItemModel())meta.setItemModel(look.getItemModel());
        else return helmet.clone();
        var equippable=meta.getEquippable();
        equippable.setSlot(EquipmentSlot.HEAD);equippable.setModel(null);
        meta.setEquippable(equippable);
        List<Component> lore=meta.lore()==null?new ArrayList<>():new ArrayList<>(meta.lore());
        lore.add(text("&#BBC8D7Twój hełm działa normalnie."));
        lore.add(text("&#BBC8D7Czapka z garderoby zasłania tylko jego wygląd."));
        meta.lore(lore);
        worn.setItemMeta(meta);
        return worn;
    }
    /** Marks everything that exists only on the owner's screen. */
    private final NamespacedKey drawnKey;
    /** The creative window is open somewhere: the drawn hat waits, so that it does not blink in the armour slot. */
    private final Map<UUID,Long> creativePause=new HashMap<>();
    private boolean drawn(ItemStack item){return item!=null&&!item.isEmpty()&&item.getPersistentDataContainer().has(drawnKey,PersistentDataType.BYTE);}
    /** A creative client writes its whole inventory to the server when the window opens. The drawn hat must never become a real item. */
    @EventHandler(priority=org.bukkit.event.EventPriority.LOWEST) public void creative(org.bukkit.event.inventory.InventoryCreativeEvent e){
        if(!drawn(e.getCursor()))return;
        e.setCancelled(true);
        creativePause.put(e.getWhoClicked().getUniqueId(),tick+100);
    }
    private void dropDrawn(Player p){
        var inv=p.getInventory();
        for(int i=0;i<inv.getSize();i++)if(drawn(inv.getItem(i)))inv.setItem(i,null);
    }
    private void showOwnLook(Player p){
        Map<EquipmentSlot,ItemStack> look=ownParts(p);
        Set<EquipmentSlot> before=ownLook.getOrDefault(p.getUniqueId(),Set.of());
        if(!look.keySet().containsAll(before))dropOwnLook(p);
        if(look.isEmpty())return;
        ownLook.put(p.getUniqueId(),new HashSet<>(look.keySet()));
        p.sendEquipmentChange(p,look);
    }
    private void dropOwnLook(Player p){
        if(ownLook.remove(p.getUniqueId())!=null&&plugin.isEnabled())p.updateInventory();
    }
    /** Ostatnio znane czasy wygaśnięcia (0 = na stałe) do wyświetlania i zdejmowania wygasłych kosmetyków. */
    private final Map<UUID,Map<String,Long>> expiries=new ConcurrentHashMap<>();
    private java.util.function.Consumer<Player> backOpener=null;
    /** Przycisk powrotu w menu kosmetyków (np. do /profil). */
    public void setBackOpener(java.util.function.Consumer<Player> opener){backOpener=opener;}
    private BukkitTask task;
    private final CosmeticEffects fx;
    private Runnable onChange=()->{};
    /** Wywoływane po zmianie założonych kosmetyków (np. odświeżenie nameplate Disco). */
    /**
     * Vanished players (vanish or spectator) wear no cosmetics at all: hats and wings are removed, Disco armour and
     * its notes stop, so nothing floats in the air or flashes where an invisible staff member stands. Everything
     * comes back by itself when vanish ends.
     */
    private java.util.function.Predicate<Player> concealed=p->false;
    private final java.util.Set<UUID> hiddenByVanish=new java.util.HashSet<>();
    public void setConcealed(java.util.function.Predicate<Player> vanished){concealed=vanished==null?p->false:vanished;}
    private boolean concealed(Player p){try{return concealed.test(p);}catch(RuntimeException unknown){return false;}}
    public void setOnChange(Runnable hook){onChange=java.util.Objects.requireNonNull(hook);}
    /** Stałe kosmetyki za rangę: każdy dostaje je raz, bez vouchera. Nazwa rangi -> id kosmetyków z katalogu. */
    public static final Map<String,List<String>> RANK_REWARDS=Map.of(
            "premium",List.of("hat_cat_ears"),"vip",List.of("hat_wizard"),"svip",List.of("hat_viking"),
            "media",List.of("wings_butterfly"),"pomocnik",List.of("hat_halo"),"pomocnikplus",List.of("hat_halo"),
            "premiumplus",List.of("hat_cat_ears"),"premiumpro",List.of("hat_cat_ears"),
            "admin",List.of("wings_angel","wings_rawcraft"),"wlasciciel",List.of("hat_crown","wings_rawcraft"));
    private java.util.function.Function<UUID,String> rankName=id->null;
    public void setRankProvider(java.util.function.Function<UUID,String> provider){rankName=java.util.Objects.requireNonNull(provider);}
    private void grantRankReward(Player p){
        String rank=rankName.apply(p.getUniqueId());
        List<String> rewards=rank==null?null:RANK_REWARDS.get(rank.toLowerCase(java.util.Locale.ROOT));
        if(rewards==null)return;
        for(String reward:rewards){
            if(!CosmeticCatalog.known(reward))continue;
            repo.unlock(p.getUniqueId(),reward).whenComplete((added,error)->{
                if(error!=null)plugin.getLogger().log(Level.WARNING,"Rank cosmetic unlock failed",error);
                else if(Boolean.TRUE.equals(added))Bukkit.getScheduler().runTask(plugin,()->{
                    if(p.isOnline())p.sendMessage(pl.lokos.core.helpers.Colors.color(
                            "&#C77DFFOtrzymano kosmetykę za rangę: &f"+CosmeticCatalog.get(reward).title()+" &#BBC8D7— załóż w /profil"));});
            });
        }
    }
    private long tick;


    public CosmeticService(JavaPlugin plugin,VoucherRepository repo){
        this.plugin=plugin;this.repo=repo;
        displayKey=new NamespacedKey(plugin,"cosmetic_display");
        f5OffKey=new NamespacedKey(plugin,"cosmetic_f5_off");
        drawnKey=new NamespacedKey(plugin,"cosmetic_drawn");
        fx=new CosmeticEffects(plugin);
        capes=new ArmorCapes(plugin,displayKey,CAPE_TAG,p->concealed(p)||has(p.getUniqueId(),Slot.DISCO_ARMOR),this::selfView);
    }
    /** Czy paczka z modelami kosmetyków (assets/core/items/cosmetic_*.json) jest już wgrana. Config: cosmetics.models-ready (domyślnie tak). */
    private boolean modelsReady(){return plugin.getConfig().getBoolean("cosmetics.models-ready",true);}

    public void start(){
        // Every tick: wings and hats turn together with the player (one server tick, interpolated by the client in 1 tick).
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,20L,1L);
        for(org.bukkit.World w:Bukkit.getWorlds())for(Entity e:w.getEntitiesByClass(ItemDisplay.class))cleanOrphan(e);
        for(Player p:Bukkit.getOnlinePlayers())load(p);
    }
    public void close(){
        if(task!=null)task.cancel();
        capes.close();
        for(UUID id:new ArrayList<>(displays.keySet()))removeDisplays(id);
        for(Player p:Bukkit.getOnlinePlayers())restoreArmor(p);
    }
    // ---- stan ----
    public double nameplateClearance(UUID id){
        Map<Slot,String> worn=equipped.getOrDefault(id,Map.of());
        Cosmetic hat=CosmeticCatalog.get(worn.get(Slot.HAT));
        Cosmetic wings=CosmeticCatalog.get(worn.get(Slot.WINGS));
        // Real top of every hat model. The name stands just above it; low hats leave the name where it always is.
        double hatSpace=hat==null?0:CosmeticCatalog.nameLift(hat.id());
        double wingSpace=wings==null?0:Math.max(0,wings.offsetY()+wings.scale()*.5-.40);
        return Math.max(hatSpace,wingSpace);
    }

    public boolean has(UUID id,Slot slot){return equipped.getOrDefault(id,Map.of()).containsKey(slot);}
    public boolean discoNick(UUID id){return has(id,Slot.DISCO_NICK);}
    /** Zdejmuje Nick Disco (wołane z /profil, gdy gracz wybiera zwykły kolor nicku). Zwraca true, jeśli coś zdjęto. */
    public java.util.concurrent.CompletableFuture<Boolean> disableDiscoNick(Player p){
        UUID id=p.getUniqueId();
        if(!has(id,Slot.DISCO_NICK))return java.util.concurrent.CompletableFuture.completedFuture(false);
        java.util.concurrent.CompletableFuture<Boolean> out=new java.util.concurrent.CompletableFuture<>();
        repo.setEquipped(id,Slot.DISCO_NICK.name(),null).whenComplete((ok,error)->{
            try{
                Bukkit.getScheduler().runTask(plugin,()->{
                    if(error!=null||!Boolean.TRUE.equals(ok)){out.complete(false);return;}
                    Map<Slot,String> state=equipped.get(id);
                    if(state!=null)state.remove(Slot.DISCO_NICK);
                    if(p.isOnline())refresh(p);
                    onChange.run();
                    out.complete(true);
                });
            }catch(org.bukkit.plugin.IllegalPluginAccessException closing){out.complete(false);}
        });
        return out;
    }
    /** Cosmetic ids a player may wear only while holding a rank (Premium Pro wings); wired by CorePlugin. */
    private java.util.function.Function<UUID,java.util.Set<String>> rankBound=id->java.util.Set.of();
    public void setRankBound(java.util.function.Function<UUID,java.util.Set<String>> provider){rankBound=java.util.Objects.requireNonNull(provider);}
    /** Marker expiry of a rank-bound cosmetic in the owned map ("na czas rangi"). */
    static final long RANK_BOUND=-1L;
    private Map<String,Long> withRank(UUID id,Map<String,Long> owned){
        java.util.Set<String> bound;
        try{bound=rankBound.apply(id);}catch(RuntimeException unavailable){bound=java.util.Set.of();}
        if(bound==null||bound.isEmpty())return owned;
        Map<String,Long> out=new java.util.LinkedHashMap<>(owned);
        for(String cosmetic:bound)if(CosmeticCatalog.known(cosmetic))out.putIfAbsent(cosmetic,RANK_BOUND);
        return out;
    }
    /** Re-reads equipped cosmetics and unlocks (after a /odbierz Disco claim). */
    public void reload(Player p){if(p!=null&&p.isOnline())load(p);}
    /** Takes off what the player no longer owns or no longer has the rank for (after a rank change). */
    public void recheck(Player p){if(p!=null&&p.isOnline())sweep(p);}
    private void load(Player p){
        UUID id=p.getUniqueId();
        repo.equipped(id).whenComplete((map,error)->Bukkit.getScheduler().runTask(plugin,()->{
            if(error!=null||!p.isOnline())return;
            Map<Slot,String> state=new EnumMap<>(Slot.class);
            map.forEach((slot,cosmetic)->{
                try{
                    Slot s=Slot.valueOf(slot);
                    if(CosmeticCatalog.known(cosmetic))state.put(s,cosmetic);
                }catch(IllegalArgumentException ignored){}
            });
            equipped.put(id,state);
            refresh(p);
            onChange.run();
            grantRankReward(p);
            sweep(p);
        }));
    }
    @EventHandler public void onJoin(PlayerJoinEvent e){
        Bukkit.getScheduler().runTaskLater(plugin,()->load(e.getPlayer()),40L);
        Player joined=e.getPlayer();
        // Efekt wejścia: czekamy, aż kosmetyki gracza wczytają się z bazy (do 15 s), potem gramy go raz.
        new org.bukkit.scheduler.BukkitRunnable(){
            int waited=0;
            @Override public void run(){
                waited+=10;
                if(!joined.isOnline()){cancel();return;}
                if(waited<60)return;
                var state=equipped.get(joined.getUniqueId());
                if(state==null&&waited<300)return;
                cancel();
                if(state==null||concealed(joined))return;
                Cosmetic c=CosmeticCatalog.get(state.get(Slot.JOIN_FX));
                if(c!=null)fx.join(c,joined);
            }
        }.runTaskTimer(plugin,10L,10L);
    }
    @EventHandler(ignoreCancelled=true) public void onKill(org.bukkit.event.entity.EntityDeathEvent e){
        Player killer=e.getEntity().getKiller();
        if(killer==null||killer==e.getEntity()||!killer.isOnline()||concealed(killer))return;
        Cosmetic c=CosmeticCatalog.get(equipped.getOrDefault(killer.getUniqueId(),Map.of()).get(Slot.KILL_FX));
        if(c!=null)fx.kill(c,killer,e.getEntity().getLocation());
    }
    @EventHandler public void onQuit(PlayerQuitEvent e){
        hiddenByVanish.remove(e.getPlayer().getUniqueId());
        UUID id=e.getPlayer().getUniqueId();
        removeDisplays(id);capes.remove(id);covered.remove(id);equipped.remove(id);ownLook.remove(id);creativePause.remove(id);turningUntil.remove(id);bodyYaw.remove(id);lastPos.remove(id);expiries.remove(id);wingMotion.remove(id);healedAt.remove(id);
    }
    @EventHandler public void onDeath(PlayerDeathEvent e){removeDisplays(e.getPlayer().getUniqueId());capes.remove(e.getPlayer().getUniqueId());}
    @EventHandler public void onRespawn(PlayerRespawnEvent e){
        Player p=e.getPlayer();Bukkit.getScheduler().runTaskLater(plugin,()->refresh(p),5L);
    }
    @EventHandler public void onTeleport(PlayerTeleportEvent e){
        Player p=e.getPlayer();
        // teleport zrzuca pasażerów, więc odtwarzamy wyświetlacze chwilę po przeniesieniu
        removeDisplays(p.getUniqueId());capes.pause(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(plugin,()->refresh(p),3L);
    }
    @EventHandler public void onWorld(PlayerChangedWorldEvent e){
        Player p=e.getPlayer();removeDisplays(p.getUniqueId());capes.pause(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(plugin,()->refresh(p),3L);
    }
    @EventHandler public void onEntities(EntitiesLoadEvent e){for(Entity en:e.getEntities())cleanOrphan(en);}
    private void cleanOrphan(Entity e){
        if(e instanceof ItemDisplay d&&d.getPersistentDataContainer().has(displayKey,PersistentDataType.BYTE)
                &&displays.values().stream().noneMatch(l->l.contains(d))&&!capes.ours(d))d.remove();
    }
    // ---- wyświetlacze (czapka, skrzydła) ----
    private ItemStack iconItem(Cosmetic c){return CosmeticIcons.base(c,modelsReady(),tick/48.0);}
    private void removeDisplays(UUID id){
        fx.forget(id);
        liquidHidden.remove(id);
        List<ItemDisplay> list=displays.remove(id);
        if(list!=null)for(ItemDisplay d:list){poses.remove(d.getUniqueId());if(d.isValid())d.remove();}
    }
    private ItemDisplay spawnDisplay(Player p,ItemStack item,byte tag,Transformation start,float startYaw){
        Location origin=p.getLocation();origin.setYaw(0f);origin.setPitch(0f);
        ItemDisplay d=p.getWorld().spawn(origin,ItemDisplay.class,e->{
            e.setPersistent(false);
            e.setItemStack(item);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            boolean own=tag==OWN_RIGHT_TAG||tag==OWN_LEFT_TAG;
            e.setViewRange(own||liquidHidden.contains(p.getUniqueId())?0f:VIEW_RANGE);
            if(own)e.setVisibleByDefault(false);
            e.setTransformation(start);
            e.getPersistentDataContainer().set(displayKey,PersistentDataType.BYTE,tag);
        });
        poses.put(d.getUniqueId(),new float[]{startYaw,0f});
        // The owner's own pair is seen only by the owner, everything else by everybody except the owner.
        if(tag==OWN_RIGHT_TAG||tag==OWN_LEFT_TAG)p.showEntity(plugin,d);else p.hideEntity(plugin,d);
        p.addPassenger(d);
        return d;
    }
    private void refresh(Player p){
        if(!p.isOnline()||p.isDead())return;
        UUID id=p.getUniqueId();
        removeDisplays(id);
        if(concealed(p)){hiddenByVanish.add(id);restoreArmor(p);return;}
        hiddenByVanish.remove(id);
        Map<Slot,String> state=equipped.getOrDefault(id,Map.of());
        List<ItemDisplay> list=new ArrayList<>();
        for(Slot slot:new Slot[]{Slot.HAT,Slot.WINGS}){
            Cosmetic c=CosmeticCatalog.get(state.get(slot));
            if(c==null)continue;
            try{
                // Obrót wyświetlacza idzie WYŁĄCZNIE przez transformację (interpolowaną po stronie klienta),
                // a encja ma stały yaw 0: dawniej setRotation co 2 ticki szarpało pasażerów przy biegu i locie.
                final float startYaw=bodyYaw.getOrDefault(id,p.getLocation().getYaw());
                if(slot==Slot.WINGS&&modelsReady()){
                    // dwie połówki, każda obracana wokół barku: prawdziwe machanie zamiast ściskania całego modelu
                    for(byte tag:new byte[]{RIGHT_TAG,LEFT_TAG})
                        list.add(spawnDisplay(p,CosmeticIcons.half(c,tag==RIGHT_TAG?"r":"l",true),tag,
                                wingPose(c,startYaw,0f,tag==LEFT_TAG,foldAngle(p,0),false,false),startYaw));
                    if(selfView(p))for(byte tag:new byte[]{OWN_RIGHT_TAG,OWN_LEFT_TAG})
                        list.add(spawnDisplay(p,CosmeticIcons.half(c,tag==OWN_RIGHT_TAG?"r":"l",true),tag,
                                wingPose(c,startYaw,0f,tag==OWN_LEFT_TAG,foldAngle(p,0),false,false),startYaw));
                }else{
                    final byte tag=slot==Slot.WINGS?WINGS_TAG:HAT_TAG;
                    list.add(spawnDisplay(p,iconItem(c),tag,slot==Slot.HAT?hatPose(c,startYaw,0f,0f,c.offsetZ(),false,false):pose(c,startYaw,0f,0f,1f,c.offsetZ(),slot==Slot.WINGS?WING_RAISE:0f),startYaw));
                }
            }catch(RuntimeException ex){plugin.getLogger().log(Level.WARNING,"Cosmetic display failed",ex);}
        }
        if(!list.isEmpty())displays.put(id,list);
        if(!state.containsKey(Slot.DISCO_ARMOR))restoreArmor(p);
        Bukkit.getScheduler().runTaskLater(plugin,()->{if(p.isOnline())showOwnLook(p);},2L);
    }
    // ---- cykliczne: skrzydła podążają za ciałem, Disco zmienia kolory ----
    private void tick(){
        tick+=1;
        // Vanish on/off: checked every 5 ticks, without touching anyone who has no cosmetics.
        if(tick%5==0)for(Player p:Bukkit.getOnlinePlayers()){
            UUID id=p.getUniqueId();
            if(!equipped.containsKey(id))continue;
            boolean hide=concealed(p);
            if(hide&&!hiddenByVanish.contains(id)){hiddenByVanish.add(id);removeDisplays(id);restoreArmor(p);}
            else if(!hide&&hiddenByVanish.remove(id))refresh(p);
        }
        for(var entry:displays.entrySet()){
            Player p=Bukkit.getPlayer(entry.getKey());
            if(p==null)continue;
            if(tick%10==0&&needsRespawn(p,entry.getValue())){heal(p);continue;}
            // In water or lava wings and hats just switch off for a moment (view range 0 hides
            // the display for everyone without respawning it) and come back on dry land.
            boolean liquid=p.isInWater()||p.isInLava();
            if(liquid!=liquidHidden.contains(p.getUniqueId())){
                if(liquid)liquidHidden.add(p.getUniqueId());else liquidHidden.remove(p.getUniqueId());
                for(ItemDisplay d:entry.getValue())if(d.isValid())d.setViewRange(liquid||own(tagOf(d))?0f:VIEW_RANGE);
            }
            if(liquid)continue;
            motion(p).advance(p,tick,1);
            Location nowAt=p.getLocation();
            float yaw=nowAt.getYaw();
            float body=bodyYaw.getOrDefault(p.getUniqueId(),yaw);
            Location before=lastPos.put(p.getUniqueId(),nowAt);
            double dx=0,dz=0;
            if(before!=null&&before.getWorld()==nowAt.getWorld()){dx=nowAt.getX()-before.getX();dz=nowAt.getZ()-before.getZ();}
            boolean moving=dx*dx+dz*dz>0.0025; // >0,05 bloku na tick (próg z gry), krok liczymy co tick
            float moveYaw=BodyYaw.moveYaw(dx,dz);
            body=BodyYaw.step(body,yaw,moving,moveYaw);
            bodyYaw.put(p.getUniqueId(),body);
            boolean ownWings=ownWings(p,before,nowAt);
            // Behind the eyes: the owner's pair follows the head and leaves it by 30 degrees at most.
            float ownYaw=yaw+Math.max(-OWN_TURN,Math.min(OWN_TURN,BodyYaw.wrap(body-yaw)));
            for(ItemDisplay d:entry.getValue()){
                if(!d.isValid()){continue;}
                float[] last=poses.computeIfAbsent(d.getUniqueId(),k->new float[]{Float.NaN,Float.NaN});
                byte tag=tagOf(d);
                if(own(tag)&&ownWings!=(d.getViewRange()>0f))d.setViewRange(ownWings?VIEW_RANGE:0f);
                if(tag==WINGS_TAG||tag==RIGHT_TAG||tag==LEFT_TAG||own(tag)){
                    Cosmetic wings=CosmeticCatalog.get(equipped.getOrDefault(p.getUniqueId(),Map.of()).get(Slot.WINGS));
                    if(wings==null)continue;
                    // lot elytrą i pływanie: ciało leży wzdłuż kierunku patrzenia, skrzydła obracają się razem z nim
                    boolean prone=p.isGliding()||p.isSwimming();
                    float poseYaw=prone?yaw:own(tag)?ownYaw:body;
                    float tilt=prone?90f+nowAt.getPitch():0f;
                    boolean turned=Float.isNaN(last[0])||Math.abs(BodyYaw.wrap(poseYaw-last[0]))>0.5f
                            ||Math.abs(tilt-last[1])>0.5f;
                    boolean air=motion(p).air(tick);
                    // Body turn: in the same tick, 1-tick interpolation. Flapping: every 2 ticks in the air, 4 on the ground.
                    if(!turned&&(air?tick%2!=0:tick%4!=0))continue;
                    int duration=turned?1:air?2:4;
                    d.setInterpolationDelay(0);
                    d.setInterpolationDuration(duration);
                    if(tag==WINGS_TAG)d.setTransformation(pose(wings,body,0f,0f,flapWidth(p),wings.offsetZ()-WING_BACK,WING_RAISE));
                    else d.setTransformation(wingPose(wings,poseYaw,prone?nowAt.getPitch():0f,tag==LEFT_TAG||tag==OWN_LEFT_TAG,foldAngle(p,duration),prone,p.isSwimming()));
                    last[0]=poseYaw;last[1]=tilt;
                }else{
                    // czapka trzyma się głowy; korona i aureola dodatkowo się obracają
                    Cosmetic hat=CosmeticCatalog.get(equipped.getOrDefault(p.getUniqueId(),Map.of()).get(Slot.HAT));
                    if(hat==null)continue;
                    boolean halo=hat.id().equals("hat_halo");
                    // lot elytrą i pływanie: ciało leży wzdłuż kierunku patrzenia, więc głowa (i czapka) jest przed środkiem postaci
                    boolean prone=p.isGliding()||p.isSwimming();
                    float pitch=nowAt.getPitch();
                    float tilt=prone?90f+pitch:pitch;
                    boolean headMoved=Float.isNaN(last[0])||Math.abs(BodyYaw.wrap(yaw-last[0]))>0.3f
                            ||Math.abs(tilt-last[1])>0.3f;
                    if(headMoved||halo&&tick%2==0){
                        d.setInterpolationDelay(0);
                        d.setInterpolationDuration(headMoved?1:2);
                        float spin=halo?(float)Math.toRadians((tick*3L)%360L):0f;
                        d.setTransformation(hatPose(hat,yaw,pitch,spin,halo?0f:hat.offsetZ(),prone,p.isSwimming()));
                        last[0]=yaw;last[1]=tilt;
                    }
                }
            }
        }
        capes.tick(tick,this::ownWings);
        if(tick%10==0)for(Player p:Bukkit.getOnlinePlayers())coverHelmet(p,tick%40==0);
        if(tick%6==0)for(Player p:Bukkit.getOnlinePlayers())
            if(has(p.getUniqueId(),Slot.DISCO_ARMOR)&&!hiddenByVanish.contains(p.getUniqueId()))discoFrame(p);
        // The server resends the real inventory now and then; the drawn hat comes back within a second.
        if(tick%20==0)for(Player p:Bukkit.getOnlinePlayers())
            if(ownLook.containsKey(p.getUniqueId())||equipped.containsKey(p.getUniqueId())&&(has(p.getUniqueId(),Slot.HAT)||has(p.getUniqueId(),Slot.DISCO_ARMOR)))showOwnLook(p);
        if(tick%1200==0)for(Player p:Bukkit.getOnlinePlayers())if(equipped.containsKey(p.getUniqueId())){sweep(p);dropDrawn(p);}
    }
    private static boolean own(byte tag){return tag==OWN_RIGHT_TAG||tag==OWN_LEFT_TAG;}
    static final float OWN_TURN=30f;private static final float FAST_TURN=18f;
    /**
     * May the owner see the own wings now. Looking steeply up or down, a quick turn (the display follows a moment later) and a
     * fight could bring them into the first-person view, so they switch off for that time.
     */
    private boolean ownWings(Player p,Location before,Location now){
        UUID id=p.getUniqueId();
        if(before!=null&&Math.abs(BodyYaw.wrap(now.getYaw()-before.getYaw()))>FAST_TURN)turningUntil.put(id,tick+8);
        return now.getPitch()>=-35f&&now.getPitch()<=45f&&tick>=turningUntil.getOrDefault(id,0L)&&!fighting.test(id)
                &&(preview==null||!preview.watching(id));
    }
    /**
     * Poza wyświetlacza: obrót encji (yaw/pitch) zapisany w transformacji, żeby klient sam go interpolował.
     * T*L*S z encją E na wierzchu daje przesunięcie E*t i obrót E*L, stąd przesunięcie też jest obracane.
     * {@code spin} to dodatkowy obrót modelu wokół własnej osi pionowej (aureola).
     */
    private static Transformation pose(Cosmetic c,float yawDeg,float pitchDeg,float spin,float width,float offsetZ){
        return pose(c,yawDeg,pitchDeg,spin,width,offsetZ,0f);
    }
    private static Transformation pose(Cosmetic c,float yawDeg,float pitchDeg,float spin,float width,float offsetZ,float extraY){
        Quaternionf entity=new Quaternionf().rotateY((float)Math.toRadians(-yawDeg)).rotateX((float)Math.toRadians(pitchDeg));
        Vector3f move=new Vector3f(0f,c.offsetY()+extraY,offsetZ).rotate(entity);
        Quaternionf left=new Quaternionf(entity).rotateY(spin);
        float s=c.scale();
        return new Transformation(move,left,new Vector3f(s*width,s,s),new Quaternionf());
    }
    /**
     * Poza czapki. Głowa obraca się wokół szyi, a nie wokół punktu mocowania pasażera (czubek hitboxa, {@value #HITBOX_TOP} nad
     * stopami), więc czapka musi krążyć wokół szyi ({@value #NECK_BELOW} niżej): inaczej przy patrzeniu w dół zostaje nad głową
     * i "wisi z tyłu". W locie elytrą i pływaniu cały model leży wzdłuż kierunku patrzenia i obraca się wokół stóp, a punkt
     * mocowania jest tylko {@value #HITBOX_TOP_PRONE} nad stopami.
     */
    /**
     * Swimming (unlike elytra flight) also shifts the model: vanilla rotates it around a point 1 block above the feet
     * and 0.3 forward, then leaves that point at the feet (PlayerRenderer.setupRotations: rotate, translate(0,-1,0.3)).
     * Without this shift wings and hats floated away from a swimming player.
     */
    private static final Vector3f SWIM_PIVOT=new Vector3f(0f,1f,0.3f);
    static Transformation hatPose(Cosmetic c,float yawDeg,float pitchDeg,float spin,float offsetZ,boolean prone,boolean swim){
        float tilt=prone?90f+pitchDeg:pitchDeg;
        Quaternionf entity=new Quaternionf().rotateY((float)Math.toRadians(-yawDeg)).rotateX((float)Math.toRadians(tilt));
        float lift=c.offsetY()+HAT_RAISE;
        Vector3f move;
        if(prone){
            move=new Vector3f(0f,HITBOX_TOP+lift,offsetZ).sub(swim?SWIM_PIVOT:new Vector3f()).rotate(entity).sub(0f,HITBOX_TOP_PRONE,0f);
        }else{
            move=new Vector3f(0f,NECK_BELOW+lift,offsetZ).rotate(entity).sub(0f,NECK_BELOW,0f);
        }
        Quaternionf left=new Quaternionf(entity).rotateY(spin);
        float s=c.scale();
        return new Transformation(move,left,new Vector3f(s,s,s),new Quaternionf());
    }
    /** Wspólne uniesienie wszystkich czapek (bloki), żeby głowa gracza nie prześwitywała przez wnętrze modelu. */
    private static final float HAT_RAISE=0.05f;
    /** Wysokość punktu mocowania pasażera gracza stojącego (bloki nad stopami). */
    private static final float HITBOX_TOP=1.8f;
    /** To samo dla gracza w locie elytrą / pływającego (hitbox 0,6). */
    private static final float HITBOX_TOP_PRONE=0.6f;
    /** Odległość od punktu mocowania w dół do szyi (oś obrotu głowy), 1,8 - 1,406. */
    private static final float NECK_BELOW=0.39f;
    /**
     * Poza jednej połówki skrzydeł: obrót ciała, lekkie odchylenie do tyłu i składanie wokół pionowej osi barku
     * (czubek skrzydła zakreśla łuk w płaszczyźnie poziomej, jak otwieranie i zamykanie prawdziwych skrzydeł).
     * Połówka modelu (core:cosmetic_&lt;id&gt;_r/_l) ma bark w środku modelu, więc obrót odbywa się wokół barku.
     * {@code left}=true to połówka wystająca w lokalne +x; dodatni {@code foldDeg} składa skrzydło czubkiem do tyłu (znaki ustalone empirycznie w grze).
     * Skrzydła są podniesione o {@link #WING_RAISE} i cofnięte o {@link #WING_BACK}, żeby nie zasłaniały pelerynki.
     */
    static Transformation wingPose(Cosmetic c,float yawDeg,float pitchDeg,boolean left,float foldDeg,boolean prone,boolean swim){
        float tilt=prone?90f+pitchDeg:0f;
        Quaternionf entity=new Quaternionf().rotateY((float)Math.toRadians(-yawDeg)).rotateX((float)Math.toRadians(tilt));
        Vector3f move;
        if(prone){ // cały model obraca się wokół stóp, punkt mocowania jest wtedy tylko 0,6 nad nimi
            move=new Vector3f(0f,HITBOX_TOP+c.offsetY()+WING_RAISE,c.offsetZ()-WING_BACK).sub(swim?SWIM_PIVOT:new Vector3f()).rotate(entity).sub(0f,HITBOX_TOP_PRONE,0f);
        }else{
            move=new Vector3f(0f,c.offsetY()+WING_RAISE,c.offsetZ()-WING_BACK).rotate(entity);
        }
        float angle=(float)Math.toRadians(left?-foldDeg:foldDeg);
        Quaternionf rotation=new Quaternionf(entity).rotateX((float)Math.toRadians(-WING_TILT_DEG)).rotateY(angle);
        float s=c.scale();
        return new Transformation(move,rotation,new Vector3f(s,s,s),new Quaternionf());
    }
    /** Pochylenie skrzydeł do tyłu (czubek płaszczyzny), żeby nie wchodziły w głowę. */
    private static final float WING_TILT_DEG=14f;
    /** Dodatkowe uniesienie skrzydeł ponad bazowy offset z katalogu (bloki) - odstęp od pelerynki. */
    private static final float WING_RAISE=0.14f;
    /** Dodatkowe cofnięcie skrzydeł (bloki) - kolejny odstęp od pelerynki. */
    private static final float WING_BACK=0.06f;
    private final Map<UUID,Long> healedAt=new HashMap<>();
    /** Wyświetlacz zniknął (usunięty przez inny plugin/komendę) albo przestał jechać na graczu (eject przy wsiadaniu, teleporcie). */
    private boolean needsRespawn(Player p,List<ItemDisplay> list){
        for(ItemDisplay d:list)if(!d.isValid()||!p.equals(d.getVehicle()))return true;
        return false;
    }
    private void heal(Player p){
        Long last=healedAt.get(p.getUniqueId());
        if(last!=null&&tick-last<60)return; // nie częściej niż co 3 s
        healedAt.put(p.getUniqueId(),tick);
        refresh(p);
    }
    private int phase(Player p){return Math.floorMod(p.getUniqueId().hashCode(),40);}
    /**
     * Ruch skrzydeł jednego gracza. Faza, środek i amplituda zmieniają się płynnie, więc przejście ziemia/powietrze
     * (schody, plansze, lag) nie powoduje skoku kąta; wcześniej stan "w powietrzu" migał co tick i skrzydła drgały.
     */
    private static final class WingMotion{
        float phase,base=14f,amplitude=8f;
        long airUntil;
        boolean air(long now){return now<airUntil;}
        float period(long now){return air(now)?14f:60f;}
        void advance(Player p,long now,int ticks){
            if(!p.isOnGround()||p.isGliding()||p.isSwimming())airUntil=now+10;
            boolean air=air(now);
            // Sneaking on the ground folds the wings back (as far as the deepest flap in flight) and holds them still.
            boolean tucked=p.isSneaking()&&!air;
            base+=((tucked?52f:air?26f:14f)-base)*0.35f;
            amplitude+=((tucked?2f:air?26f:8f)-amplitude)*0.35f;
            phase=(phase+ticks/period(now))%1f;
        }
        /** Kąt złożenia (0 = rozłożone na boki) za {@code ahead} ticków. */
        float fold(long now,int ahead){
            return base+amplitude*(float)Math.sin(2*Math.PI*(phase+ahead/period(now)));
        }
    }
    private final Map<UUID,WingMotion> wingMotion=new HashMap<>();
    private WingMotion motion(Player p){
        return wingMotion.computeIfAbsent(p.getUniqueId(),k->{
            WingMotion m=new WingMotion();m.phase=phase(p)/40f;return m;
        });
    }
    /** Kąt złożenia skrzydeł w stopniach za {@code ahead} ticków (klient interpoluje do tej chwili). */
    float foldAngle(Player p,int ahead){return motion(p).fold(tick,ahead);}
    private byte tagOf(ItemDisplay d){
        Byte tag=d.getPersistentDataContainer().get(displayKey,PersistentDataType.BYTE);
        return tag==null?0:tag;
    }
    /** Szerokość skrzydeł (1,0 = rozłożone): faluje wolno na ziemi, szybciej i szerzej w powietrzu. Tylko dla modelu zapasowego. */
    private float flapWidth(Player p){
        boolean air=!p.isOnGround()||p.isGliding();
        double speed=air?0.55:0.16;
        double depth=air?0.40:0.14;
        return (float)(1.0-depth*(0.5+0.5*Math.sin(tick*speed)));
    }
    // ---- a hat instead of the helmet ----
    /**
     * A hat is made for a bare head. Our helmets have horns, fins and lamps that would stick out of it, so whoever wears a hat
     * shows only the hat: everybody else is told that the head is empty. The real helmet keeps protecting; without the hat, under
     * water and in Disco armour it is shown again.
     */
    private final Set<UUID> covered=new HashSet<>();
    private boolean hatOnHelmet(Player p){
        UUID id=p.getUniqueId();ItemStack helmet=p.getInventory().getHelmet();
        return helmet!=null&&!helmet.getType().isAir()&&!p.isDead()&&has(id,Slot.HAT)&&!has(id,Slot.DISCO_ARMOR)
                &&displays.containsKey(id)&&!hiddenByVanish.contains(id)&&!liquidHidden.contains(id);
    }
    private void coverHelmet(Player p,boolean again){
        boolean hide=hatOnHelmet(p);
        if(hide?covered.add(p.getUniqueId())||again:covered.remove(p.getUniqueId()))for(Player viewer:p.getTrackedBy())showHead(viewer,p,hide);
    }
    private void showHead(Player viewer,Player owner,boolean hide){
        if(viewer!=owner&&viewer.isOnline()&&viewer.canSee(owner)&&!has(owner.getUniqueId(),Slot.DISCO_ARMOR))
            viewer.sendEquipmentChange(owner,EquipmentSlot.HEAD,hide?new ItemStack(Material.AIR):orAir(owner.getInventory().getHelmet()));
    }
    private void coverSoon(Player owner,Player only){
        if(covered.contains(owner.getUniqueId()))Bukkit.getScheduler().runTaskLater(plugin,()->{
            if(!owner.isOnline()||!covered.contains(owner.getUniqueId()))return;
            if(only!=null)showHead(only,owner,true);else for(Player viewer:owner.getTrackedBy())showHead(viewer,owner,true);
        },1L);
    }
    /** The game sends the real helmet to everybody who comes near and after every hit that wears it down. */
    @EventHandler public void onTracked(io.papermc.paper.event.player.PlayerTrackEntityEvent e){
        if(e.getEntity() instanceof Player owner)coverSoon(owner,e.getPlayer());
    }
    @EventHandler(ignoreCancelled=true,priority=org.bukkit.event.EventPriority.MONITOR) public void onHelmetWorn(org.bukkit.event.player.PlayerItemDamageEvent e){
        if(covered.contains(e.getPlayer().getUniqueId())&&e.getItem().equals(e.getPlayer().getInventory().getHelmet()))coverSoon(e.getPlayer(),null);
    }
    // ---- Disco ----
    private ItemStack dyed(Material m,int rgb){
        ItemStack item=new ItemStack(m);
        LeatherArmorMeta meta=(LeatherArmorMeta)item.getItemMeta();
        meta.setColor(Color.fromRGB(rgb));
        item.setItemMeta(meta);
        return item;
    }
    private void discoFrame(Player p){
        Map<EquipmentSlot,ItemStack> look=discoLook();
        sendLook(p,look);
        // On F5 the owner sees the colours too, wherever no real armour is worn.
        if(ownLook.containsKey(p.getUniqueId()))showOwnLook(p);
        Location l=p.getLocation();
        if(tick%24==0)p.getWorld().spawnParticle(org.bukkit.Particle.NOTE,l.add(0,2.2,0),1,0.3,0.1,0.3,1.0);
    }
    private Map<EquipmentSlot,ItemStack> discoLook(){
        double phase=tick/48.0;
        Map<EquipmentSlot,ItemStack> look=new EnumMap<>(EquipmentSlot.class);
        look.put(EquipmentSlot.HEAD,dyed(Material.LEATHER_HELMET,DiscoNick.rgb(phase)));
        look.put(EquipmentSlot.CHEST,dyed(Material.LEATHER_CHESTPLATE,DiscoNick.rgb(phase+0.12)));
        look.put(EquipmentSlot.LEGS,dyed(Material.LEATHER_LEGGINGS,DiscoNick.rgb(phase+0.24)));
        look.put(EquipmentSlot.FEET,dyed(Material.LEATHER_BOOTS,DiscoNick.rgb(phase+0.36)));
        return look;
    }
    private void restoreArmor(Player p){
        Map<EquipmentSlot,ItemStack> real=new EnumMap<>(EquipmentSlot.class);
        var inv=p.getInventory();
        real.put(EquipmentSlot.HEAD,hatOnHelmet(p)?new ItemStack(Material.AIR):orAir(inv.getHelmet()));
        real.put(EquipmentSlot.CHEST,orAir(inv.getChestplate()));
        real.put(EquipmentSlot.LEGS,orAir(inv.getLeggings()));
        real.put(EquipmentSlot.FEET,orAir(inv.getBoots()));
        sendLook(p,real);
        // klient mógł zachować podróbki Disco w slotach zbroi: odśwież prawdziwy ekwipunek
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,p::updateInventory);
    }
    private static ItemStack orAir(ItemStack s){return s==null?new ItemStack(Material.AIR):s;}
    private void sendLook(Player owner,Map<EquipmentSlot,ItemStack> look){
        for(Player viewer:owner.getWorld().getPlayers()){
            // Własny widok (F5) tylko na życzenie: klient bierze zbroję gracza z jego ekwipunku, więc ten pakiet
            // może pokazać Disco także w oknie ekwipunku. Domyślnie wyłączone (cosmetics.disco-self-view: true włącza).
            if(viewer==owner&&!plugin.getConfig().getBoolean("cosmetics.disco-self-view",false))continue;
            if(viewer.getLocation().distanceSquared(owner.getLocation())>DISCO_RANGE_SQ)continue;
            if(!viewer.canSee(owner))continue;
            viewer.sendEquipmentChange(owner,look);
        }
    }

    /** Zdejmuje kosmetyki, których czas minął (sprawdzane przy wejściu i co minutę). */
    private void sweep(Player p){
        UUID id=p.getUniqueId();
        repo.unlocks(id).thenAccept(stored->Bukkit.getScheduler().runTask(plugin,()->{
            if(!p.isOnline())return;
            Map<String,Long> active=withRank(id,stored);
            expiries.put(id,active);
            Map<Slot,String> state=equipped.get(id);
            if(state==null||state.isEmpty())return;
            boolean changed=false;
            for(var it=state.entrySet().iterator();it.hasNext();){
                var e=it.next();
                if(active.containsKey(e.getValue()))continue;
                Cosmetic c=CosmeticCatalog.get(e.getValue());
                repo.setEquipped(id,e.getKey().name(),null);
                it.remove();changed=true;
                p.sendMessage(Colors.color(c!=null&&c.source()==CosmeticCatalog.Source.RANK
                        ?"&#C77DFF&#D6DEE7Zdjęto &f"+c.title()+"&#D6DEE7: ranga Premium Pro się skończyła."
                        :"&#C77DFF&#D6DEE7Kosmetyk &f"+(c==null?e.getValue():c.title())
                        +" &#D6DEE7wygasł. Wylosujesz go ponownie w skrzyni kosmetycznej."));
            }
            if(changed){refresh(p);restoreArmor(p);onChange.run();}
        })).exceptionally(error->{plugin.getLogger().log(Level.WARNING,"Cosmetic expiry sweep failed",error);return null;});
    }

    // ---- nadawanie i odbieranie (nagrody, administracja) ----
    /**
     * Przyznaje kosmetyk na stałe (event, karnet, edycja, admin). true = coś się zmieniło, false = już był na stałe.
     * Gracz online dostaje wiadomość; bezpieczne do wołania z dowolnego wątku.
     */
    public java.util.concurrent.CompletableFuture<Boolean> grant(UUID id,String cosmeticId,String reason){
        Cosmetic c=CosmeticCatalog.get(cosmeticId);
        if(c==null)return java.util.concurrent.CompletableFuture.completedFuture(false);
        return repo.unlock(id,c.id()).whenComplete((added,error)->{
            if(error!=null){plugin.getLogger().log(Level.WARNING,"Cosmetic grant failed: "+c.id(),error);return;}
            if(!Boolean.TRUE.equals(added)||!plugin.isEnabled())return;
            try{
                Bukkit.getScheduler().runTask(plugin,()->{
                    Player p=Bukkit.getPlayer(id);
                    if(p==null||!p.isOnline())return;
                    p.sendMessage(Colors.color("&#C77DFF&#D6DEE7Nowy kosmetyk: &"+c.color()+c.title()
                            +(reason==null||reason.isBlank()?"":" &#BBC8D7("+reason+")")+" &#D6DEE7— załóż w /profil."));
                    p.playSound(p.getLocation(),org.bukkit.Sound.ENTITY_PLAYER_LEVELUP,0.8f,1.5f);
                });
            }catch(org.bukkit.plugin.IllegalPluginAccessException closing){/* wyłączanie pluginu */}
        });
    }
    /** Aktywne kosmetyki gracza: id -> moment wygaśnięcia (0 = na stałe). */
    public java.util.concurrent.CompletableFuture<Map<String,Long>> unlocks(UUID id){return repo.unlocks(id);}
    /** Odbiera kosmetyk (administracja) i zdejmuje go z gracza. */
    public java.util.concurrent.CompletableFuture<Boolean> revoke(UUID id,String cosmeticId){
        Cosmetic c=CosmeticCatalog.get(cosmeticId);
        if(c==null)return java.util.concurrent.CompletableFuture.completedFuture(false);
        return repo.revoke(id,c.id()).whenComplete((removed,error)->{
            if(error!=null||!Boolean.TRUE.equals(removed)||!plugin.isEnabled())return;
            try{
                Bukkit.getScheduler().runTask(plugin,()->{
                    Map<Slot,String> state=equipped.get(id);
                    Player p=Bukkit.getPlayer(id);
                    if(state!=null&&state.remove(c.slot(),c.id())&&p!=null){refresh(p);restoreArmor(p);onChange.run();}
                });
            }catch(org.bukkit.plugin.IllegalPluginAccessException closing){/* wyłączanie pluginu */}
        });
    }

    // ---- GUI (otwierane z /profil) ----
    private static Component text(String raw){return Colors.color(raw).decoration(TextDecoration.ITALIC,false);}
    private static final int BACK_SLOT=45,PREV_SLOT=48,INFO_SLOT=49,NEXT_SLOT=50,CLEAR_SLOT=53,SELF_SLOT=52;
    private static final int[] ITEM_SLOTS={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    private static final int[] TAB_SLOTS={3,4,5,6};
    private static final Slot[][] TABS={{Slot.HAT},{Slot.WINGS},{Slot.DISCO_ARMOR,Slot.DISCO_NICK},{Slot.KILL_FX,Slot.JOIN_FX}};
    private static final String[] TAB_TITLES={"Czapki","Skrzydła","Disco","Efekty"};
    private static final Material[] TAB_ICONS={Material.GOLDEN_HELMET,Material.ELYTRA,Material.NOTE_BLOCK,Material.FIREWORK_STAR};

    private static final class Holder implements InventoryHolder {
        Inventory inventory;
        int tab,page,pages;
        /** Opened from the NPC: a click shows the film instead of putting the item on. */
        boolean wardrobe;
        final Map<Integer,Cosmetic> slots=new HashMap<>();
        /** Every cosmetic on the page, also locked ones: each has a preview. */
        final Map<Integer,Cosmetic> shown=new HashMap<>();
        @Override public Inventory getInventory(){return inventory;}
    }
    private static List<Cosmetic> inTab(int tab){
        List<Cosmetic> out=new ArrayList<>();
        for(Slot slot:TABS[tab])out.addAll(CosmeticCatalog.inSlot(slot));
        return out;
    }
    public void open(Player player){open(player,0,0);}
    public void open(Player player,int tab,int page){open(player,tab,page,false);}
    /** The wardrobe NPC: every cosmetic can be seen on the player's own figure before getting it. */
    public void openWardrobe(Player player){open(player,0,0,true);}
    private void open(Player player,int tab,int page,boolean wardrobe){
        UUID id=player.getUniqueId();
        repo.unlocks(id).whenComplete((stored,error)->Bukkit.getScheduler().runTask(plugin,()->{
            Map<String,Long> owned=stored==null?null:withRank(id,stored);
            if(!player.isOnline())return;
            if(error!=null){Messages.error(player,"Nie udało się wczytać kosmetyków.");return;}
            expiries.put(id,owned);
            render(player,owned,Math.max(0,Math.min(tab,TABS.length-1)),page,wardrobe);
        }));
    }
    private void render(Player player,Map<String,Long> owned,int tab,int page,boolean wardrobe){
        Holder holder=new Holder();
        holder.wardrobe=wardrobe;
        holder.tab=tab;
        Inventory inv=Bukkit.createInventory(holder,54,Colors.guiTitle(GuiTheme.title(wardrobe?"GARDEROBA":"KOSMETYKI")));
        holder.inventory=inv;
        ProfileGuiStyle.fill(inv);
        int have=0,all=0;
        for(Cosmetic c:CosmeticCatalog.all()){all++;if(owned.containsKey(c.id()))have++;}
        inv.setItem(1,GuiTheme.button(Material.AMETHYST_SHARD,"&#C77DFFTwoje kosmetyki &#FAFAF7"+have+"/"+all,
                "&#BBC8D7Tylko wygląd, zero wpływu na grę.",
                wardrobe?"&#89E5B0Kliknij dowolny, a zobaczysz go na sobie.":"&#89E5B0Prawy przycisk: zobacz go na sobie.",
                "&#BBC8D7Ze skrzyni kosmetycznej: czasowe (od tygodnia",
                "&#BBC8D7do końca edycji), powtórka przedłuża czas.",
                "&#BBC8D7Z wydarzeń, karnetu i rankingów: na stałe."));
        for(int t=0;t<TABS.length;t++){
            int owns=0,total=0;
            for(Cosmetic c:inTab(t)){total++;if(owned.containsKey(c.id()))owns++;}
            boolean active=t==tab;
            ItemStack button=GuiTheme.button(TAB_ICONS[t],(active?"&#FFE47A":"&#BBC8D7")+TAB_TITLES[t]+" &#FAFAF7"+owns+"/"+total,
                    active?"&#89E5B0Oglądasz tę kategorię.":"&#89E5B0Kliknij, aby przełączyć.");
            if(active){ItemMeta meta=button.getItemMeta();meta.setEnchantmentGlintOverride(true);button.setItemMeta(meta);}
            inv.setItem(TAB_SLOTS[t],button);
        }
        // posiadane najpierw, potem zablokowane (w kolejności katalogu)
        List<Cosmetic> list=new ArrayList<>();
        for(Cosmetic c:inTab(tab))if(owned.containsKey(c.id()))list.add(c);
        for(Cosmetic c:inTab(tab))if(!owned.containsKey(c.id()))list.add(c);
        int pages=Math.max(1,(list.size()+ITEM_SLOTS.length-1)/ITEM_SLOTS.length);
        page=Math.max(0,Math.min(page,pages-1));
        holder.page=page;holder.pages=pages;
        long now=System.currentTimeMillis();
        Map<Slot,String> current=equipped.getOrDefault(player.getUniqueId(),Map.of());
        for(int i=0;i<ITEM_SLOTS.length;i++){
            int index=page*ITEM_SLOTS.length+i;
            if(index>=list.size())break;
            Cosmetic c=list.get(index);
            inv.setItem(ITEM_SLOTS[i],icon(c,owned.get(c.id()),c.id().equals(current.get(c.slot())),now,wardrobe));
            holder.shown.put(ITEM_SLOTS[i],c);
            if(owned.containsKey(c.id()))holder.slots.put(ITEM_SLOTS[i],c);
        }
        inv.setItem(CLEAR_SLOT,GuiTheme.button(Material.BARRIER,"&#FF727FZdejmij wszystko","&#BBC8D7Wyłącza wszystkie kosmetyki.","&#89E5B0Kliknij, aby zdjąć."));
        holder.slots.put(CLEAR_SLOT,null);
        boolean own=selfView(player);
        inv.setItem(SELF_SLOT,GuiTheme.button(own?Material.ENDER_EYE:Material.ENDER_PEARL,"&#58B8FFWidok na F5: "+(own?"&#89E5B0włączony":"&#FF727Fwyłączony"),
                "&#BBC8D7Na F5 widzisz swoją czapkę, skrzydła i Disco.",
                "&#BBC8D7W zwykłym widoku niczego nie zasłaniają.",
                "&#BBC8D7Masz hełm? Czapka zasłania jego wygląd, a hełm dalej chroni.",
                "&#89E5B0Kliknij, aby "+(own?"wyłączyć.":"włączyć.")));
        if(backOpener!=null&&!wardrobe)inv.setItem(BACK_SLOT,GuiTheme.back("Wróć do profilu"));
        if(pages>1){
            inv.setItem(INFO_SLOT,GuiTheme.button(Material.PAPER,"&#BBC8D7Strona &#FAFAF7"+(page+1)+"/"+pages));
            if(page>0)inv.setItem(PREV_SLOT,GuiTheme.button(Material.ARROW,"&#58B8FF← Poprzednia strona"));
            if(page+1<pages)inv.setItem(NEXT_SLOT,GuiTheme.button(Material.ARROW,"&#58B8FFNastępna strona →"));
        }
        player.openInventory(inv);
    }
    private ItemStack icon(Cosmetic c,Long until,boolean on,long now,boolean wardrobe){
        boolean has=until!=null;
        ItemStack icon;
        String name;
        List<String> lore=new ArrayList<>();
        lore.add("&#BBC8D7"+c.slot().title()+" &#687A8C• "+c.source().color()+c.source().title());
        if(!has){
            icon=wardrobe?iconItem(c):new ItemStack(Material.GRAY_DYE);
            name=(wardrobe?"&"+c.color():"&#687A8C")+c.title();
            lore.add(wardrobe?"&#BBC8D7Jeszcze go nie masz. Skąd go wziąć:":"&#FF727FZablokowane");
            lore.add("&#A8B7C9"+c.sourceLine());
            if(c.source()==CosmeticCatalog.Source.CRATE)lore.add("&#687A8CWylosuj w skrzyni kosmetycznej.");
        }else{
            icon=iconItem(c);
            name="&"+c.color()+c.title();
            lore.add(until==RANK_BOUND?"&#C77DFFCzas: na czas rangi Premium Pro":until==0L?"&#89E5B0Czas: na stałe":"&#FFE47AZostało: &#FAFAF7"+CosmeticDuration.remaining(until,now));
            lore.add(wardrobe?on?"&#89E5B0Masz go na sobie.":"&#89E5B0Masz ten kosmetyk.":on?"&#89E5B0Założone. Kliknij, aby zdjąć.":"&#89E5B0Kliknij, aby założyć.");
        }
        lore.add(" ");
        if(wardrobe){
            lore.add("&#D4AF37▶ Kliknij, aby zobaczyć go na sobie.");
            if(has)lore.add("&#BBC8D7Prawy przycisk: "+(on?"zdejmij.":"załóż."));
        }else lore.add("&#BBC8D7Prawy przycisk: zobacz na sobie.");
        ItemStack button=GuiTheme.button(icon.getType(),name,lore.toArray(new String[0]));
        ItemMeta meta=button.getItemMeta();
        // zachowaj model/kolor oryginalnej ikony (item_model, barwiona skóra) obok tekstów z motywu
        ItemMeta source=icon.getItemMeta();
        if(source!=null&&source.hasItemModel())meta.setItemModel(source.getItemModel());
        if(source instanceof LeatherArmorMeta leather&&meta instanceof LeatherArmorMeta target)target.setColor(leather.getColor());
        if(on)meta.setEnchantmentGlintOverride(true);
        button.setItemMeta(meta);
        return button;
    }
    @EventHandler public void onDrag(InventoryDragEvent e){if(e.getInventory().getHolder() instanceof Holder)e.setCancelled(true);}
    /** Podczas Disco klient pokazuje podrobioną zbroję w slotach: po każdym kliknięciu w nie odświeżamy prawdziwy ekwipunek. */
    @EventHandler public void onArmorClick(InventoryClickEvent e){
        if(!(e.getWhoClicked() instanceof Player p)||e.getInventory().getHolder() instanceof Holder)return;
        if(e.getSlotType()==org.bukkit.event.inventory.InventoryType.SlotType.ARMOR&&(has(p.getUniqueId(),Slot.DISCO_ARMOR)||ownLook.containsKey(p.getUniqueId())))
            Bukkit.getScheduler().runTask(plugin,p::updateInventory);
    }
    @EventHandler public void onClick(InventoryClickEvent e){
        if(!(e.getInventory().getHolder() instanceof Holder holder)||!(e.getWhoClicked() instanceof Player p))return;
        e.setCancelled(true);
        if(e.getClickedInventory()!=e.getInventory())return;
        int raw=e.getSlot();
        if(raw==BACK_SLOT&&backOpener!=null&&!holder.wardrobe){Bukkit.getScheduler().runTask(plugin,()->backOpener.accept(p));return;}
        for(int t=0;t<TAB_SLOTS.length;t++)if(raw==TAB_SLOTS[t]&&t!=holder.tab){
            final int tab=t;
            Bukkit.getScheduler().runTask(plugin,()->open(p,tab,0,holder.wardrobe));return;
        }
        if(raw==SELF_SLOT){toggleSelfView(p);Bukkit.getScheduler().runTask(plugin,()->open(p,holder.tab,holder.page,holder.wardrobe));return;}
        if(raw==PREV_SLOT&&holder.page>0){Bukkit.getScheduler().runTask(plugin,()->open(p,holder.tab,holder.page-1,holder.wardrobe));return;}
        if(raw==NEXT_SLOT&&holder.page+1<holder.pages){Bukkit.getScheduler().runTask(plugin,()->open(p,holder.tab,holder.page+1,holder.wardrobe));return;}
        Cosmetic seen=holder.shown.get(raw);
        if(seen!=null&&preview!=null&&holder.wardrobe!=e.isRightClick()){
            // The film starts after the window is closed and opens it again at the same page.
            Bukkit.getScheduler().runTask(plugin,()->{if(p.isOnline())preview.start(p,seen,()->open(p,holder.tab,holder.page,holder.wardrobe));});
            return;
        }
        if(!holder.slots.containsKey(raw))return;
        Cosmetic c=holder.slots.get(raw);
        UUID id=p.getUniqueId();
        if(c==null){ // zdejmij wszystko
            for(Slot s:Slot.values())repo.setEquipped(id,s.name(),null);
            equipped.put(id,new EnumMap<>(Slot.class));
            refresh(p);restoreArmor(p);onChange.run();open(p,holder.tab,holder.page,holder.wardrobe);return;
        }
        boolean on=c.id().equals(equipped.getOrDefault(id,Map.of()).get(c.slot()));
        repo.setEquipped(id,c.slot().name(),on?null:c.id()).whenComplete((ok,error)->Bukkit.getScheduler().runTask(plugin,()->{
            if(error!=null||!Boolean.TRUE.equals(ok)||!p.isOnline()){
                if(p.isOnline())Messages.error(p,"Nie możesz założyć tego kosmetyku. Mógł wygasnąć.");
                return;
            }
            Map<Slot,String> state=equipped.computeIfAbsent(id,k->new EnumMap<>(Slot.class));
            if(on)state.remove(c.slot());else state.put(c.slot(),c.id());
            refresh(p);
            if(on&&c.slot()==Slot.DISCO_ARMOR)restoreArmor(p);
            onChange.run();
            open(p,holder.tab,holder.page,holder.wardrobe);
        }));
    }
}
