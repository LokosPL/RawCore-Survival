package pl.lokos.core.edition;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import java.util.*;

/** 3 safe mode cards. 'New edition' opens a DRY-RUN plan, never a world wipe. */
public final class EditionMenu implements Listener {
    private final JavaPlugin plugin;
    private final EditionService editions;
    private final BetaProgramRepository betaProgram;
    public EditionMenu(JavaPlugin plugin,EditionService editions,BetaProgramRepository betaProgram){
        this.plugin=plugin;this.editions=editions;
        this.betaProgram=Objects.requireNonNull(betaProgram);
    }
    private static final class Holder implements InventoryHolder {
        final UUID owner;
        final boolean plan;
        Inventory inventory;
        Holder(UUID owner){this(owner,false);}
        Holder(UUID owner,boolean plan){this.owner=owner;this.plan=plan;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private static ItemStack icon(Material material,String title,String... description){
        if(pl.lokos.core.helpers.GuiTheme.isBack(title))return pl.lokos.core.helpers.GuiTheme.back(title);
        ItemStack item=new ItemStack(material);
        var meta=item.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(title.isBlank()?title:
                pl.lokos.core.helpers.ProfileGuiStyle.itemName(title)));
        meta.lore(pl.lokos.core.helpers.GuiTheme.lore(description));
        item.setItemMeta(meta);return item;
    }
    public void open(Player player){
        if(!player.isOp()&&!editions.owner(player))return;
        Holder holder=new Holder(player.getUniqueId());
        Inventory inventory=Bukkit.createInventory(holder,27,Colors.guiTitle(pl.lokos.core.helpers.ProfileGuiStyle.title("Zarządzanie edycją")));
        holder.inventory=inventory;
        pl.lokos.core.helpers.ProfileGuiStyle.fill(inventory);
        inventory.setItem(10,icon(Material.BRICKS,"&#FFE47A&lBUDOWA",
                "&#BBC8D7Serwer dostępny dla ekipy.",
                "&#A8B7C9Społeczność na Discordzie pozostaje otwarta.",
                "&#89E5B0Kliknij, aby przełączyć tryb (bez resetu)."));
        inventory.setItem(13,icon(Material.SPYGLASS,"&#58B8FF&lBETA-TESTY",
                "&#BBC8D7Wpływa tylko na dostęp do Minecraft.",
                "&#A8B7C9Zgłoszenia oczekujące zostaną przyjęte automatycznie.",
                "&#89E5B0Kliknij, aby przełączyć tryb (bez resetu)."));
        inventory.setItem(16,icon(Material.NETHER_STAR,"&#FFE47A&lNOWA EDYCJA • PLAN",
                "&#BBC8D7Przygotowanie i kontrola przed startem.",
                "&#FF0055To nie jest przycisk kasowania światów.",
                "&#FFE47AKliknij, aby zobaczyć pełny plan w GUI."));
        inventory.setItem(22,icon(Material.CLOCK,"&#FFE47AAktualnie: &f"+
                editions.snapshot().phase().publicLabel(),
                "&#A8B7C9Numer edycji: &#FFE47A"+editions.snapshot().edition(),
                "&#A8B7C9Backup i reset: konsola /core edycja nowa."));
        inventory.setItem(24,icon(Material.BOOK,"&#9CF2FF&lPODANIA BETA",
                "&#BBC8D7Zobacz zgłoszenia testerów z Discorda.",
                "&#BBC8D7Nowych graczy dodasz również komendą:",
                "&#FFE47A/core edycja tester dodaj <nick>",
                "&#89E5B0Kliknij, aby przejrzeć zgłoszenia."));
        player.openInventory(inventory);
    }
    private void openNewEditionPlan(Player player){
        Holder holder=new Holder(player.getUniqueId(),true);
        Inventory inv=Bukkit.createInventory(holder,27,
                Colors.guiTitle(pl.lokos.core.helpers.ProfileGuiStyle.title("Nowa edycja • plan")));
        holder.inventory=inv;
        pl.lokos.core.helpers.ProfileGuiStyle.fill(inv);
        var steps=editions.resetPlan();
        int[] slots={10,11,12,13,14,15,16,19,20,21};
        for(int i=0;i<Math.min(slots.length,steps.size());i++)
            inv.setItem(slots[i],icon(Material.PAPER,
                    "&#FFE47AKrok "+(i+1),
                    "&#BBC8D7"+steps.get(i)));
        inv.setItem(22,icon(Material.BARRIER,"&#FF0055&lRESET SQL Z KONSOLI",
                "&#BBC8D7Podgląd nie usuwa światów ani kont.",
                "&#BBC8D7/core edycja nowa • backup i potwierdzenie."));
        inv.setItem(26,icon(Material.ARROW,"&#FFE47A← Powrót do edycji",
                "&#BBC8D7Wróć do panelu zarządzania."));
        player.openInventory(inv);
    }

    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)
                ||!player.getUniqueId().equals(holder.owner)||(!player.isOp()&&!editions.owner(player)))return;
        if(event.getRawSlot()<0||event.getRawSlot()>=27)return;
        int slot=event.getRawSlot();
        if(holder.plan){
            if(slot==26)open(player);
            return;
        }
        if(slot==16){
            openNewEditionPlan(player);
            return;
        }
        if(slot==24){
            player.closeInventory();
            player.performCommand("core edycja beta podania");
            return;
        }
        EditionService.Phase next=slot==10?EditionService.Phase.BUILD:
                slot==13?EditionService.Phase.BETA:null;
        if(next==null)return;
        player.closeInventory();
        java.util.concurrent.CompletableFuture<EditionService.Snapshot> transition=
                next==EditionService.Phase.BETA?
                    editions.startBeta(betaProgram,player.getUniqueId().toString())
                            .thenApply(ignored->editions.snapshot()):
                    editions.changePhase(next,player.getUniqueId().toString());
        transition.whenComplete((value,error)->Bukkit.getScheduler().runTask(plugin,()->{
                    if(!player.isOnline())return;
                    if(error!=null)player.sendMessage(Colors.color(
                            pl.lokos.core.helpers.ServerStyle.RED+" • "+
                            pl.lokos.core.helpers.ServerStyle.TEXT+
                            "Nie zapisano zmiany trybu. Spróbuj ponownie."));
                    else player.sendMessage(Colors.color(
                            "&#89E5B0✔ Tryb: &#FFE47A"+value.phase().publicLabel()+
                            "&#BBC8D7. Żadne światy ani konta nie zostały usunięte."));
                }));
    }
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
}
