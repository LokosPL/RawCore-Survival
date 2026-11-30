package pl.lokos.core.anticheat;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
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
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Ochrona przed kopiowaniem przedmiotów specjalnych Core.
 * Każdy poprawnie podpisany przedmiot specjalny dostaje unikalny numer (core:item_uid). Co kilka sekund sprawdzamy
 * ekwipunki i skrzynie Endu graczy online. Ten sam numer w dwóch miejscach to kopia: zostaje jedna, reszta jest
 * usuwana, a staff dostaje alert. Voucher ma własny numer (voucher_id), a baza i tak pozwala użyć go tylko raz,
 * więc jego kopie są tylko zgłaszane. Zwykłych przedmiotów z gry nie ruszamy.
 */
public final class DupeGuard implements Listener {
    private final JavaPlugin plugin;
    private final SpecialItemService items;
    private final AntiCheatManager ac;
    private final NamespacedKey special,uidKey,voucherKey;
    private final DupeRegistry registry=new DupeRegistry();
    private int task=-1;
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
    public void stop(){if(task!=-1){Bukkit.getScheduler().cancelTask(task);task=-1;}registry.clear();}
    @EventHandler public void quit(PlayerQuitEvent e){registry.forget(e.getPlayer().getUniqueId());}

    private record Slot(Inventory inventory,int index,boolean voucher) {}

    /** Numer przedmiotu albo null; przedmiotom specjalnym bez numeru nadaje go (tylko jeśli podpis jest poprawny). */
    private String uidOf(Inventory inv,int index,ItemStack item,boolean[] voucher){
        if(item==null||item.getType().isAir()||!item.hasItemMeta())return null;
        ItemMeta meta=item.getItemMeta();
        var data=meta.getPersistentDataContainer();
        String voucherId=data.get(voucherKey,PersistentDataType.STRING);
        if(voucherId!=null){voucher[0]=true;return "v:"+voucherId;}
        String id=data.get(special,PersistentDataType.STRING);
        if(id==null)return null;
        String uid=data.get(uidKey,PersistentDataType.STRING);
        if(uid!=null)return "s:"+uid;
        // Numer dostają tylko przedmioty niestackowalne: przy dzieleniu stosu ten sam numer dawałby fałszywe alarmy.
        if(item.getMaxStackSize()!=1||item.getAmount()!=1)return null;
        if(!items.ready().isDone()||items.ready().isCompletedExceptionally()||!items.isSpecial(item,id))return null;
        // Nadajemy numer: podpis przedmiotu zależy od jego typu, nie od dodatkowego tagu.
        String fresh=UUID.randomUUID().toString();
        ItemStack stamped=item.clone();
        ItemMeta stampedMeta=stamped.getItemMeta();
        stampedMeta.getPersistentDataContainer().set(uidKey,PersistentDataType.STRING,fresh);
        stamped.setItemMeta(stampedMeta);
        if(!items.isSpecial(stamped,id))return null; // wersja z numerem nie przechodzi weryfikacji, więc jej nie używamy
        inv.setItem(index,stamped);
        return "s:"+fresh;
    }

    private void scanAll(){
        if(!items.ready().isDone()||items.ready().isCompletedExceptionally())return;
        try{
            List<DupeRegistry.Held> all=new ArrayList<>();
            java.util.Map<String,Slot> where=new java.util.HashMap<>();
            for(Player p:Bukkit.getOnlinePlayers()){
                if(!p.isOnline()||p.isDead())continue;
                collect(p,p.getInventory(),"INV",all,where);
                collect(p,p.getEnderChest(),"ENDER",all,where);
            }
            for(DupeRegistry.Held dupe:registry.scan(all)){
                Slot slot=where.get(dupe.player()+"|"+dupe.place());
                Player holder=Bukkit.getPlayer(dupe.player());
                if(slot==null||holder==null)continue;
                String details=(slot.voucher()?"kopia vouchera":"kopia przedmiotu specjalnego")+" ("+dupe.place()+")";
                if(slot.voucher()){
                    // Voucher wykorzysta się tylko raz w bazie, więc tylko zgłaszamy.
                    ac.flag(holder,"Dupe / Voucher",details);
                    continue;
                }
                ItemStack now=slot.inventory().getItem(slot.index());
                String uid=now==null||!now.hasItemMeta()?null:now.getItemMeta().getPersistentDataContainer().get(uidKey,PersistentDataType.STRING);
                if(uid!=null&&("s:"+uid).equals(dupe.uid())){
                    slot.inventory().setItem(slot.index(),null);
                    ac.flag(holder,"Dupe / PrzedmiotSpecjalny",details+"; kopia usunięta, oryginał zostaje");
                }
            }
        }catch(RuntimeException failure){
            plugin.getLogger().log(Level.WARNING,"DupeGuard: skan przerwany",failure);
        }
    }
    private void collect(Player p,Inventory inv,String name,List<DupeRegistry.Held> out,java.util.Map<String,Slot> where){
        boolean[] voucher=new boolean[1];
        int size=inv.getSize();
        for(int i=0;i<size;i++){
            voucher[0]=false;
            String uid=uidOf(inv,i,inv.getItem(i),voucher);
            if(uid==null)continue;
            String place=name+":"+i;
            out.add(new DupeRegistry.Held(p.getUniqueId(),place,uid));
            where.put(p.getUniqueId()+"|"+place,new Slot(inv,i,voucher[0]));
        }
    }
}
