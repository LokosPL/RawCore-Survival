package pl.lokos.core.gui.npc;

import pl.lokos.core.commands.admin.NpcCommand;

import pl.lokos.core.npc.NpcAnimation;
import pl.lokos.core.npc.NpcAppearance;
import pl.lokos.core.npc.NpcDefinition;
import pl.lokos.core.npc.NpcEquipmentPolicy;
import pl.lokos.core.npc.NpcService;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;

import java.util.*;
import java.util.logging.Level;

/**
 * Creative-style mannequin equipment editor. It copies *only* the material
 * from the administrator's cursor; no item is taken, given or stored with NBT.
 * Every visual change is committed to SQL before touching the live entity.
 */
public final class NpcEquipmentMenu implements Listener {

    private static final int[] EQUIPMENT={10,19,28,37,15,24};
    private static final String[] NAMES={"Hełm","Napierśnik","Spodnie","Buty",
            "Prawa ręka","Lewa ręka"};
    private static final String[] EQUIPMENT_LABELS={
            "helmetSlotLabel","chestplateSlotLabel","leggingsSlotLabel",
            "bootsSlotLabel","mainHandSlotLabel","offHandSlotLabel"};
    private static final int[] ANIMATION_SLOTS={39,40,41,42,43};
    private static final NpcAnimation[] ANIMATIONS={
            NpcAnimation.NONE,NpcAnimation.IDLE,NpcAnimation.SNEAK,
            NpcAnimation.WALK,NpcAnimation.IDLE
    };

    private static final class Holder implements InventoryHolder {
        final UUID viewer,npc;
        Inventory inventory;
        Holder(UUID viewer,UUID npc){this.viewer=viewer;this.npc=npc;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final JavaPlugin plugin;
    private final NpcService service;
    private final RankManager ranks;
    public NpcEquipmentMenu(JavaPlugin plugin,NpcService service,RankManager ranks){
        this.plugin=Objects.requireNonNull(plugin);
        this.service=Objects.requireNonNull(service);
        this.ranks=Objects.requireNonNull(ranks);
    }
    public void open(Player player,NpcDefinition definition){
        if(!CoreAccess.permitted(player,ranks,NpcCommand.PERMISSION)
                ||!service.ready()||service.get(definition.id())==null)return;
        Holder holder=new Holder(player.getUniqueId(),definition.id());
        Inventory inventory=Bukkit.createInventory(holder,54,Colors.guiTitle(
                pl.lokos.core.helpers.ProfileGuiStyle.title("Edytor NPC")));
        holder.inventory=inventory;
        pl.lokos.core.helpers.ProfileGuiStyle.fill(inventory);
        inventory.setItem(4,info(Material.PLAYER_HEAD,"&#FFE47A"+definition.kind().displayName(),
                "&#A8B7C9Skórka: &#9CF2FF"+definition.skin(),
                "&#A8B7C9Wyposażenie jest dekoracyjne.",
                "&#A8B7C9Przytrzymaj przedmiot na kursorze i kliknij slot.",
                "&#89E5B0Twój przedmiot pozostaje w ekwipunku.",
                "&#FF727FPPM pustym kursorem czyści wybrany slot."));
        inventory.setItem(31,info(org.bukkit.Material.BOOK,"&#9CF2FFZasady bezpieczeństwa",
                "&#A8B7C9NPC nie staje się graczem ani mobem.",
                "&#A8B7C9Niczego nie zabiera ani nie daje.",
                "&#A8B7C9Oryginalny przedmiot i jego cechy pozostają bez zmian.",
                "&#A8B7C9Wyposażenie pozostaje po restarcie serwera."));
        inventory.setItem(49,icon(Material.BARRIER,"&#FF727F✘ Zamknij"));
        inventory.setItem(48,info(Material.GOLD_INGOT,
                "&#FFE47A&lEDYTOR NPC",
                "&#A8B7C9Zmiany wyglądu są dekoracyjne.",
                "&#A8B7C9Ekwipunek gracza pozostaje nienaruszony.",
                "&#9CF2FFWybrane akcje zapisują się w SQL."));
        refresh(inventory,service.appearance(definition.id()));
        player.openInventory(inventory);
    }
    private static void refresh(Inventory inv,NpcAppearance looks){
        String[] ids={looks.helmet(),looks.chestplate(),looks.leggings(),looks.boots(),
                looks.mainHand(),looks.offHand()};
        for(int i=0;i<EQUIPMENT.length;i++){
            Material material=NpcAppearance.material(ids[i]);
            ItemStack slot=info(material==Material.AIR?
                            org.bukkit.Material.LIGHT_GRAY_STAINED_GLASS_PANE
                            :material,
                    "&#FFE47A"+NAMES[i],
                    material==Material.AIR?"&#A8B7C9Pusty slot":"&#89E5B0Założony przedmiot:",
                    "&#FFE47A» LPM z przedmiotem: wybierz jego wygląd.",
                    "&#FF727F» PPM pustym kursorem: usuń z NPC.",
                    "&#A8B7C9Twój przedmiot pozostaje w ekwipunku.");
            if(material!=Material.AIR){
                ItemMeta meta=slot.getItemMeta();
                List<net.kyori.adventure.text.Component> details=new ArrayList<>(meta.lore());
                details.set(0,Colors.color("&#89E5B0Założony przedmiot:"+" ")
                        .append(pl.lokos.core.helpers.ItemNames.name(material)));
                pl.lokos.core.helpers.GuiLore.dress(meta,details);
                slot.setItemMeta(meta);
            }
            inv.setItem(EQUIPMENT[i],slot);
        }
        inv.setItem(39,info(org.bukkit.Material.ARMOR_STAND,"&#9CF2FFBez animacji",
                "&#A8B7C9Zatrzymaj dodatkowy ruch NPC."));
        inv.setItem(40,info(org.bukkit.Material.FEATHER,"&#9CF2FFSpokojny NPC",
                "&#A8B7C9Bez machania ręką i odświeżania wyglądu."));
        inv.setItem(41,info(org.bukkit.Material.LEATHER_BOOTS,"&#9CF2FFKucanie",
                "&#A8B7C9NPC przyjmuje pozycję kucania."));
        inv.setItem(42,info(org.bukkit.Material.COMPASS,"&#9CF2FFChodzenie",
                "&#A8B7C9NPC porusza się w obrębie swojego chunka."));
        inv.setItem(43,info(org.bukkit.Material.PAPER,"&#9CF2FFSpokojnie",
                "&#A8B7C9Bez dodatkowej animacji chodzenia."));
        inv.setItem(47,info(org.bukkit.Material.CLOCK,"&#FFE47AAktualna animacja",
                "&#89E5B0"+looks.animation().name(),
                "&#A8B7C9Kliknij jeden z przycisków z prawej strony."));
    }
    private static ItemStack icon(Material type,String name){
        ItemStack icon=new ItemStack(type);
        ItemMeta meta=icon.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(name));icon.setItemMeta(meta);
        return icon;
    }
    private static ItemStack info(Material type,String name,String... lore){
        return GuiTheme.button(type,name,lore);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        if(!(event.getWhoClicked() instanceof Player player)
                ||!holder.viewer.equals(player.getUniqueId())){
            event.setCancelled(true);return;
        }
        if(event.getClickedInventory()!=holder.inventory){
            // Allow ordinary left/right clicks in the player's OWN inventory so
            // the administrator can pick an item onto the cursor, then place
            // its appearance in the top mannequin slot.
            // Deny shift, number-key, offhand and collect-to-cursor actions.
            boolean safe=event.getClick()==org.bukkit.event.inventory.ClickType.LEFT
                    ||event.getClick()==org.bukkit.event.inventory.ClickType.RIGHT;
            if(!safe||!CoreAccess.permitted(player,ranks,NpcCommand.PERMISSION))
                event.setCancelled(true);
            return;
        }
        // No top-inventory item ever leaves the fake GUI. Cursor-copy
        // remains supported only for plain left/right clicks.
        event.setCancelled(true);
        if(!NpcEquipmentPolicy.editorClick(event.getClick()))return;
        if(!CoreAccess.permitted(player,ranks,NpcCommand.PERMISSION)
                ||service.get(holder.npc)==null||!service.ready())return;
        if(event.getRawSlot()==49){
            Bukkit.getScheduler().runTask(plugin,()->player.closeInventory());return;
        }
        String slot=NpcEquipmentPolicy.slot(event.getRawSlot());
        NpcAnimation nextAnimation=null;
        if(slot==null){
            int index=-1;
            for(int i=0;i<ANIMATION_SLOTS.length;i++)
                if(event.getRawSlot()==ANIMATION_SLOTS[i])index=i;
            if(index==-1)return;
            nextAnimation=ANIMATIONS[index];
        }
        String material=null;
        if(slot!=null){
            ItemStack cursor=event.getCursor();
            if(cursor==null||cursor.getType().isAir()){
                // Deliberate right-click to clear; ordinary left clicks do nothing.
                if(!event.isRightClick())return;
                material="AIR";
            }else{
                if(!event.isLeftClick()||
                        !NpcEquipmentPolicy.allowed(slot,cursor.getType())){
                    Messages.error(player, "Ten przedmiot nie pasuje do slotu " + slot + ".");
                    return;
                }
                material=cursor.getType().name();
            }
        }
        final String selectedSlot=slot,selectedMaterial=material;
        final NpcAnimation animation=nextAnimation;
        service.customize(holder.npc,previous->animation!=null
                ?previous.animated(animation)
                :previous.with(selectedSlot,selectedMaterial))
                .whenComplete((appearance,error)->{
                    if(!plugin.isEnabled())return;
                    Bukkit.getScheduler().runTask(plugin,()->{
                        if(!player.isOnline())return;
                        if(error!=null){
                            plugin.getLogger().log(Level.WARNING,
                                    "NPC editor SQL failed "+holder.npc,error);
                            player.sendMessage(Colors.color("&#FF727F✘ Nie udało się zmienić wyposażenia NPC."));
                            return;
                        }
                        if(player.getOpenInventory().getTopInventory()==holder.inventory)
                            refresh(holder.inventory,appearance);
                        player.sendMessage(Colors.color("&#89E5B0✔ Zapisano wygląd NPC."));
                    });
                });
    }
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
}
