package pl.lokos.core.anticheat;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BundleContents;
import io.papermc.paper.datacomponent.item.ItemContainerContents;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.items.SpecialItemService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Things of the staff have no number at all: an administrator takes, copies and hands out items on purpose, so nothing is ever
 * taken from him. The number is given once the item is with a player, and from then on it is guarded like any other.
 *
 * Ochrona przed kopiowaniem przedmiotów specjalnych Core.
 * Każdy poprawnie podpisany przedmiot specjalny dostaje unikalny numer (core:item_uid). Co kilka sekund sprawdzamy
 * ekwipunki, kursor, skrzynie Endu, otwarte pojemniki oraz wnętrza shulkerów i sakiew. Ten sam numer w dwóch miejscach
 * to kopia: zostaje jedna, reszta jest usuwana, a staff dostaje alert. Pamiętamy też, w której skrzyni przedmiot leżał:
 * gdy ma go już gracz, a skrzynia dalej ma „ten sam”, kopia wychodzi na jaw bez otwierania skrzyni. Voucher ma własny
 * numer (voucher_id), a baza i tak pozwala użyć go tylko raz, więc jego kopie są tylko zgłaszane. Zwykłych przedmiotów
 * z gry nie ruszamy.
 */
public final class DupeGuard implements Listener {
    /** Ender chests hold the most shulkers, so their insides are read less often. */
    private static final int ENDER_INSIDE_EVERY=6,CHEST_CHECKS=24;
    private final JavaPlugin plugin;
    private final SpecialItemService items;
    private final AntiCheatManager ac;
    private final NamespacedKey special,uidKey,voucherKey;
    private final DupeRegistry registry=new DupeRegistry();
    private final Map<String,Location> chests=new HashMap<>();
    private java.util.function.Predicate<Player> staff=player->player.isOp()||player.getGameMode()==org.bukkit.GameMode.CREATIVE;
    /** Who may copy items on purpose. Creative mode always counts. */
    public DupeGuard staff(java.util.function.Predicate<Player> who){staff=player->player.isOp()||player.getGameMode()==org.bukkit.GameMode.CREATIVE||who.test(player);return this;}
    private int task=-1,round;
    public DupeGuard(JavaPlugin plugin,SpecialItemService items,AntiCheatManager ac){
        this.plugin=plugin;this.items=items;this.ac=ac;
        special=new NamespacedKey("core","special_item");
        uidKey=new NamespacedKey("core","item_uid");
        voucherKey=new NamespacedKey(plugin,"voucher_id");
    }
    public void start(){
        if(task!=-1)return;
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::scanAll,200L,100L).getTaskId();
    }
    public void stop(){if(task!=-1){Bukkit.getScheduler().cancelTask(task);task=-1;}registry.clear();chests.clear();}
    /** What a member of the staff throws on the ground is a new item for whoever picks it up. */
    @EventHandler(priority=org.bukkit.event.EventPriority.HIGH,ignoreCancelled=true) public void drop(org.bukkit.event.player.PlayerDropItemEvent e){
        if(!staff.test(e.getPlayer()))return;
        ItemStack item=e.getItemDrop().getItemStack(),clean=unnumbered(item);
        if(clean!=null)e.getItemDrop().setItemStack(clean);
    }
    /** The creative window sends whole items, also many copies of one. */
    @EventHandler(priority=org.bukkit.event.EventPriority.HIGH,ignoreCancelled=true) public void creative(org.bukkit.event.inventory.InventoryCreativeEvent e){
        ItemStack clean=unnumbered(e.getCursor());
        if(clean!=null)e.setCursor(clean);
    }
    /** The same item without its number, also inside of a shulker or a bundle; null when there is nothing to remove. */
    private ItemStack unnumbered(ItemStack item){
        if(item==null||item.isEmpty())return null;
        var held=new ItemStack[]{item.clone()};
        return clear(new Spot(){
            @Override public ItemStack get(){return held[0];}
            @Override public void set(ItemStack changed){held[0]=changed;}
        },true)?held[0]:null;
    }
    private boolean clear(Spot spot,boolean inside){
        ItemStack item=spot.get();
        if(item==null||item.isEmpty())return false;
        boolean changed=false;
        if(item.getPersistentDataContainer().has(uidKey)){
            ItemStack clean=item.clone();
            clean.editPersistentDataContainer(data->data.remove(uidKey));
            spot.set(clean);changed=true;
        }
        if(!inside)return changed;
        boolean bundle=item.hasData(DataComponentTypes.BUNDLE_CONTENTS);
        if(!bundle&&!item.hasData(DataComponentTypes.CONTAINER))return changed;
        for(int i=0,size=Inside.contents(item,bundle).size();i<size;i++)changed|=clear(new Inside(spot,i,bundle),!bundle);
        return changed;
    }
    private void clear(Inventory inventory){for(int i=0,size=inventory.getSize();i<size;i++)clear(new Slot(inventory,i),true);}

    @EventHandler public void quit(PlayerQuitEvent e){registry.forget(e.getPlayer().getUniqueId());}

    /** One place an item can lie in: a slot, the cursor, or a slot inside a shulker or a bundle. */
    private interface Spot { ItemStack get(); void set(ItemStack item); }
    private record Slot(Inventory inventory,int index) implements Spot {
        @Override public ItemStack get(){return inventory.getItem(index);}
        @Override public void set(ItemStack item){inventory.setItem(index,item);}
    }
    private record Cursor(Player player) implements Spot {
        @Override public ItemStack get(){return player.getItemOnCursor();}
        @Override public void set(ItemStack item){player.setItemOnCursor(item);}
    }
    private record Inside(Spot box,int index,boolean bundle) implements Spot {
        private static List<ItemStack> contents(ItemStack item,boolean bundle){
            if(item==null)return List.of();
            if(bundle){var data=item.getData(DataComponentTypes.BUNDLE_CONTENTS);return data==null?List.of():data.contents();}
            var data=item.getData(DataComponentTypes.CONTAINER);return data==null?List.of():data.contents();
        }
        @Override public ItemStack get(){
            var all=contents(box.get(),bundle);
            return index<all.size()?all.get(index):null;
        }
        @Override public void set(ItemStack changed){
            ItemStack item=box.get();var all=new ArrayList<>(contents(item,bundle));
            if(index>=all.size())return;
            item=item.clone();boolean empty=changed==null||changed.isEmpty();
            if(bundle){
                if(empty)all.remove(index);else all.set(index,changed);
                item.setData(DataComponentTypes.BUNDLE_CONTENTS,BundleContents.bundleContents(all));
            }else{
                all.set(index,empty?ItemStack.empty():changed);
                item.setData(DataComponentTypes.CONTAINER,ItemContainerContents.containerContents(all));
            }
            box.set(item);
        }
    }
    private record Found(Spot spot,boolean voucher,Location chest,String where) {}

    /** Numer przedmiotu albo null; przedmiotom specjalnym bez numeru nadaje go (tylko jeśli podpis jest poprawny). */
    private String uidOf(Spot spot,ItemStack item,boolean stamp){
        var data=item.getPersistentDataContainer();
        if(data.isEmpty())return null;
        String voucherId=data.get(voucherKey,PersistentDataType.STRING);
        if(voucherId!=null)return "v:"+voucherId;
        String id=data.get(special,PersistentDataType.STRING);
        if(id==null)return null;
        String uid=data.get(uidKey,PersistentDataType.STRING);
        if(uid!=null)return "s:"+uid;
        // Numer dostają tylko przedmioty niestackowalne: przy dzieleniu stosu ten sam numer dawałby fałszywe alarmy.
        if(!stamp||item.getMaxStackSize()!=1||item.getAmount()!=1)return null;
        if(!items.ready().isDone()||items.ready().isCompletedExceptionally()||!items.isSpecial(item.clone(),id))return null;
        // Nadajemy numer: podpis przedmiotu zależy od jego typu, nie od dodatkowego tagu.
        String fresh=UUID.randomUUID().toString();
        ItemStack stamped=item.clone();
        ItemMeta stampedMeta=stamped.getItemMeta();
        stampedMeta.getPersistentDataContainer().set(uidKey,PersistentDataType.STRING,fresh);
        stamped.setItemMeta(stampedMeta);
        if(!items.isSpecial(stamped.clone(),id))return null; // wersja z numerem nie przechodzi weryfikacji, więc jej nie używamy
        spot.set(stamped);
        return "s:"+fresh;
    }

    private void scanAll(){
        if(!items.ready().isDone()||items.ready().isCompletedExceptionally())return;
        round++;
        try{
            List<DupeRegistry.Held> all=new ArrayList<>();
            Map<String,Found> where=new HashMap<>();
            Set<String> opened=new HashSet<>();
            for(Player p:Bukkit.getOnlinePlayers()){
                if(!p.isOnline()||p.isDead())continue;
                if(staff.test(p)){
                    clear(p.getInventory());clear(new Cursor(p),true);
                    if(round%ENDER_INSIDE_EVERY==0)clear(p.getEnderChest());
                    continue;
                }
                collect(p,p.getInventory(),"INV","ekwipunek",null,true,all,where);
                look(p,new Cursor(p),"CURSOR","kursor",null,true,all,where);
                collect(p,p.getEnderChest(),"ENDER","skrzynia Endu",null,round%ENDER_INSIDE_EVERY==0,all,where);
                Inventory top=p.getOpenInventory().getTopInventory();Location at=storage(top);
                if(at!=null&&opened.add(key(at)))collect(p,top,"CHEST:"+key(at),"skrzynia "+key(at),at,true,all,where);
            }
            for(DupeRegistry.Held dupe:registry.scan(all))remove(dupe.player(),dupe.uid(),where.get(dupe.player()+"|"+dupe.place()));
            leftBehind(all,where);
        }catch(RuntimeException failure){
            plugin.getLogger().log(Level.WARNING,"DupeGuard: skan przerwany",failure);
        }
    }
    /** A real chest-like block of the world; windows of the plugin and other players' inventories are not storage. */
    private static Location storage(Inventory top){
        var holder=top.getHolder(false);
        return holder instanceof Container||holder instanceof DoubleChest?top.getLocation():null;
    }
    private static String key(Location at){
        return at.getWorld().getName()+" "+at.getBlockX()+" "+at.getBlockY()+" "+at.getBlockZ();
    }
    /** The item left a chest: is it really gone from there? */
    private void leftBehind(List<DupeRegistry.Held> all,Map<String,Found> where){
        int checks=0;
        for(var held:all){
            Found found=where.get(held.player()+"|"+held.place());
            if(found==null||found.voucher())continue;
            if(found.chest()!=null){
                if(chests.size()<20_000||chests.containsKey(held.uid()))chests.put(held.uid(),found.chest());
                continue;
            }
            Location chest=chests.get(held.uid());
            if(chest==null||checks>=CHEST_CHECKS)continue;
            if(!held.uid().equals(number(found.spot().get())))continue; // this copy was just taken away: the one in the chest stays
            if(!chest.isWorldLoaded()){chests.remove(held.uid());continue;}
            if(!chest.getWorld().isChunkLoaded(chest.getBlockX()>>4,chest.getBlockZ()>>4))continue; // asked again when somebody is near
            checks++;chests.remove(held.uid());
            if(!(chest.getBlock().getState(false) instanceof Container box))continue;
            List<DupeRegistry.Held> inside=new ArrayList<>();Map<String,Found> spots=new HashMap<>();
            Player holder=Bukkit.getPlayer(held.player());if(holder==null)continue;
            collect(holder,box.getInventory(),"CHEST","skrzynia "+key(chest),chest,true,inside,spots);
            for(var copy:inside)if(copy.uid().equals(held.uid()))remove(held.player(),copy.uid(),spots.get(copy.player()+"|"+copy.place()));
        }
    }
    private void remove(UUID player,String uid,Found found){
        Player holder=Bukkit.getPlayer(player);
        if(found==null||holder==null)return;
        if(found.voucher()){
            // Voucher wykorzysta się tylko raz w bazie, więc tylko zgłaszamy.
            ac.flag(holder,"Dupe / Voucher","kopia vouchera ("+found.where()+")");
            return;
        }
        ItemStack now=found.spot().get();
        if(now==null||now.isEmpty())return;
        if(!uid.equals(number(now)))return;
        String id=now.getPersistentDataContainer().get(special,PersistentDataType.STRING);
        found.spot().set(null);
        ac.flag(holder,"Dupe / PrzedmiotSpecjalny","kopia "+id+" ("+found.where()+") usunięta, oryginał zostaje");
    }
    private String number(ItemStack item){
        String seen=item==null||item.isEmpty()?null:item.getPersistentDataContainer().get(uidKey,PersistentDataType.STRING);
        return seen==null?null:"s:"+seen;
    }
    private void collect(Player p,Inventory inv,String place,String name,Location chest,boolean inside,List<DupeRegistry.Held> out,Map<String,Found> where){
        for(int i=0,size=inv.getSize();i<size;i++)look(p,new Slot(inv,i),place+":"+i,name,chest,inside,out,where);
    }
    private void look(Player p,Spot spot,String place,String name,Location chest,boolean inside,List<DupeRegistry.Held> out,Map<String,Found> where){
        ItemStack item=spot.get();
        if(item==null||item.isEmpty())return;
        String uid=uidOf(spot,item,true);
        if(uid!=null){
            out.add(new DupeRegistry.Held(p.getUniqueId(),place,uid));
            where.put(p.getUniqueId()+"|"+place,new Found(spot,uid.startsWith("v:"),chest,name));
            return;
        }
        if(!inside)return;
        // Shulkers and bundles, one level down: neither can hold a second one of its own kind with items worth hiding.
        boolean bundle=item.hasData(DataComponentTypes.BUNDLE_CONTENTS);
        if(!bundle&&!item.hasData(DataComponentTypes.CONTAINER))return;
        var contents=Inside.contents(item,bundle);
        for(int i=0;i<contents.size();i++){
            if(contents.get(i)==null||contents.get(i).isEmpty())continue;
            look(p,new Inside(spot,i,bundle),place+"/"+i,name+", w środku",chest,!bundle,out,where);
        }
    }
}
