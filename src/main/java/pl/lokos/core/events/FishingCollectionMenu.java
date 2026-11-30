package pl.lokos.core.events;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import net.kyori.adventure.text.Component;
import pl.lokos.core.helpers.Colors;
import java.util.*;

/** Six collectible species plus current event TOP 3; entirely server-side. */
public final class FishingCollectionMenu implements Listener {
    private static final class Holder implements InventoryHolder {
        final UUID owner;
        private Inventory inventory;
        Holder(UUID owner){this.owner=owner;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final EventManager events;
    public FishingCollectionMenu(EventManager events){this.events=events;}
    private static ItemStack item(Material type,String name,String...lore){
        ItemStack stack=new ItemStack(type);
        ItemMeta meta=stack.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(pl.lokos.core.helpers.ProfileGuiStyle.itemName(name)));
        List<Component> lines=new ArrayList<>();
        for(String text:lore)lines.add(Colors.color(pl.lokos.core.helpers.ProfileGuiStyle.recolor(text)));
        meta.lore(pl.lokos.core.helpers.GuiLore.components(lines));stack.setItemMeta(meta);return stack;
    }
    public void open(Player player){
        var fishing=events.fishingDepths();
        var owned=fishing.lifetimeCollection(player.getUniqueId());
        var during=fishing.collection(player.getUniqueId());
        boolean running=events.active()==EventType.WEDKOWANIE;
        Holder holder=new Holder(player.getUniqueId());
        Inventory gui=Bukkit.createInventory(holder,36,Colors.guiTitle(pl.lokos.core.helpers.ProfileGuiStyle.title("Atlas Tajemnic Głębin")));
        holder.inventory=gui;
        pl.lokos.core.helpers.ProfileGuiStyle.fill(gui);
        gui.setItem(4,item(Material.FISHING_ROD,"&#58B8FFTwój trwały atlas",
                "&#FAFAF7Odkryte wszech czasów: "+owned.size()+"/"+FishingDepths.speciesCount(),
                "&#BBC8D7Bieżąca / ostatnia edycja: "+during.size()+"/"+FishingDepths.speciesCount(),
                owned.size()==FishingDepths.speciesCount()?
                    "&#89E5B0✦ MISTRZ ATLASU — ukończona kolekcja!":
                    "&#FFE47AOdkryj wszystkie sześć gatunków.",
                running?"&#58B8FFTrwa wyścig połowów.":
                    "&#BBC8D7Atlas możesz oglądać również poza eventem."));
        int[] slots={10,11,12,14,15,16};
        Material[] icons={Material.COD,Material.SALMON,Material.TROPICAL_FISH,
                Material.PUFFERFISH,Material.PRISMARINE_CRYSTALS,Material.HEART_OF_THE_SEA};
        for(int i=0;i<FishingDepths.speciesCount();i++){
            boolean unlocked=owned.contains(i);
            gui.setItem(slots[i],item(unlocked?icons[i]:Material.GRAY_DYE,
                    (unlocked?"&#89E5B0✔ ":"&#687A8C✘ ")+FishingDepths.species(i),
                    unlocked?"&#FFE47ARekord wszech czasów: "+
                            String.format(Locale.ROOT,"%.2f",fishing.lifetimeBest(player.getUniqueId(),i))+" kg":
                            "&#BBC8D7Nieodkryty gatunek",
                    during.contains(i)?"&#89E5B0W tej edycji: "+
                            String.format(Locale.ROOT,"%.2f",fishing.best(player.getUniqueId(),i))+" kg":
                            "&#BBC8D7Brak połowu w ostatniej edycji.",
                    "&#BBC8D7Łów w aktywnych łowiskach całej mapy."));
        }
        gui.setItem(22,item(Material.NETHER_STAR,"&#FFE47A🏆 Wyścig najcięższych ryb",
                running?"&#BBC8D7TOP 3 aktualnie trwającej edycji.":
                    "&#BBC8D7Wyniki ostatniej zakończonej edycji."));
        List<FishingDepths.Ranking> leaders=fishing.leaders();
        for(int i=0;i<3;i++){
            String who=i<leaders.size()?leaders.get(i).nick():"Brak wyniku";
            String kg=i<leaders.size()?String.format(Locale.ROOT,"%.2f kg",leaders.get(i).kilograms()):"—";
            gui.setItem(29+i,item(Material.GOLD_NUGGET,"&#FFE47A"+(i+1)+". "+who,
                    "&#FAFAF7"+kg));
        }
        gui.setItem(35,item(Material.ARROW,"&#BBC8D7Zamknij"));
        player.openInventory(gui);
        pl.lokos.core.gui.GuiSoundService.play(player,pl.lokos.core.gui.GuiSoundService.Cue.OPEN);
    }
    @EventHandler
    public void drag(InventoryDragEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder))return;
        int size=event.getView().getTopInventory().getSize();
        if(event.getRawSlots().stream().anyMatch(slot->slot<size))
            event.setCancelled(true);
    }
    @EventHandler
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||
                !holder.owner.equals(player.getUniqueId()))return;
        if(event.getRawSlot()==35&&
                pl.lokos.core.security.GuiInteractionPolicy.action(
                        event.getRawSlot(),holder.inventory.getSize(),event.getClick(),
                        event.getCursor()==null||event.getCursor().getType().isAir()))
            player.closeInventory();
    }
}