package pl.lokos.core.rtp;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.helpers.UiTextFormatter;
import pl.lokos.core.manager.RankManager;

import java.util.*;

/**
 * Owner-only GUI. A selected display block is NEVER taken from GUI contents:
 * clicking requests a fresh owner-bound HMAC-signed item from the issuer.
 */
public final class RtpAdminMenu implements Listener {
    private static final int PAGE_SIZE=45;
    private static final int HOME=-1;
    private static final class Holder implements InventoryHolder {
        final UUID viewer;
        final int page;
        final List<RtpPadRepository.Pad> pads;
        Inventory inventory;
        Holder(UUID viewer,int page,List<RtpPadRepository.Pad> pads){
            this.viewer=viewer;this.page=page;this.pads=List.copyOf(pads);
        }
        @Override public Inventory getInventory(){return inventory;}
    }
    private final JavaPlugin plugin;
    private final RtpPadRepository repo;
    private final RankManager ranks;
    private RtpPadItemService issuer;

    public RtpAdminMenu(JavaPlugin plugin,RtpPadRepository repo,RankManager ranks){
        this.plugin=Objects.requireNonNull(plugin);
        this.repo=Objects.requireNonNull(repo);
        this.ranks=Objects.requireNonNull(ranks);
    }
    /** Inject after reading the HMAC key. Never issue unsigned fallback pads. */
    public void setIssuer(RtpPadItemService issuer){
        this.issuer=Objects.requireNonNull(issuer);
    }
    public boolean allowed(Player player){
        return plugin.isEnabled()&&pl.lokos.core.security.CoreAccess.allowed(player,ranks,"core.admin",true);
    }
    private void onMain(Runnable r){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,r);
    }

    /** /rtp gui: the owner takes a real signed SOLO/GROUP block by clicking. */
    public void open(Player player){
        if(!allowed(player)){Messages.unknown(player);return;}
        Holder holder=new Holder(player.getUniqueId(),HOME,List.of());
        Inventory inv=Bukkit.createInventory(holder,27,
                Colors.guiTitle(GuiTheme.title("Losowy teleport")));
        holder.inventory=inv;
        ProfileGuiStyle.fill(inv);
        inv.setItem(4,GuiTheme.button(Material.ENDER_PEARL,
                "&#D4AF37&lLOSOWY TELEPORT",
                "&#A8B7C9Wybierz pad i postaw go tylko raz.",
                "&#89E5B0Po zapisaniu blok teleportu aktywuje się automatycznie.",
                "&#687A8CPrzypisany do Twojego konta."));
        inv.setItem(11,GuiTheme.button(
                issuer==null?Material.BARRIER:RtpPadMaterial.CURRENT,
                "&#FFE47A&lLOSOWY TELEPORT SOLO",
                "&#E5EAF0Jedna osoba • jedno bezpieczne lądowanie.",
                "&#A8B7C9Automatyczne wyszukiwanie terenu poza regionami.",
                "&#89E5B0Kliknij, aby odebrać podpisany pad."));
        inv.setItem(15,GuiTheme.button(
                issuer==null?Material.BARRIER:RtpPadMaterial.CURRENT,
                "&#9CF2FF&lLOSOWY TELEPORT GRUPOWY",
                "&#E5EAF0Do 25 osób • wspólny kierunek.",
                "&#A8B7C9Każda osoba ląduje na oddzielnym polu.",
                "&#A8B7C9Wystarczą 2 osoby w obszarze • start automatyczny.",
                "&#89E5B0Kliknij, aby odebrać podpisany pad."));
        inv.setItem(22,GuiTheme.button(Material.COMPASS,
                "&#D4AF37&lZARZĄDZANIE TELEPORTAMI",
                "&#A8B7C9Przegląd zapisanych padów i lokalizacji.",
                "&#89E5B0Kliknij, aby przejść do rejestru."));
        inv.setItem(26,GuiTheme.action(Material.BARRIER,
                "&#FF727FZamknij menu"));
        if(issuer==null)inv.setItem(13,GuiTheme.button(Material.REDSTONE_BLOCK,
                "&#FF727FWydawanie wyłączone",
                "&#B9C5D2Nie można odczytać klucza podpisu.",
                "&#B9C5D2Sprawdź dziennik serwera."));
        player.openInventory(inv);
    }

    public void list(Player player){
        if(!allowed(player)){Messages.unknown(player);return;}
        repo.active().whenComplete((pads,error)->onMain(()->{
            if(!player.isOnline()||!allowed(player))return;
            if(error!=null){Messages.error(player,"Nie można odczytać rejestru teleportów.");return;}
            showPage(player,0,pads);
        }));
    }
    private void showPage(Player player,int page,List<RtpPadRepository.Pad> pads){
        if(!allowed(player)||page<0||page>Math.max(0,(pads.size()-1)/PAGE_SIZE))return;
        Holder holder=new Holder(player.getUniqueId(),page,pads);
        Inventory inv=Bukkit.createInventory(holder,54,
                Colors.guiTitle(GuiTheme.title("Twoje losowe teleporty")));
        holder.inventory=inv;
        ProfileGuiStyle.fill(inv);
        for(int i=0;i<PAGE_SIZE&&page*PAGE_SIZE+i<pads.size();i++){
            var pad=pads.get(page*PAGE_SIZE+i);
            boolean group=pad.mode()==RtpPadRepository.Mode.GROUP;
            inv.setItem(i,GuiTheme.button(
                    RtpPadMaterial.CURRENT,
                    group?"&#9CF2FF&lLOSOWY TELEPORT GRUPOWY":
                            "&#FFE47A&lLOSOWY TELEPORT SOLO",
                    "&#E8EEF6Pozycja: &#E5EAF0"+pad.x()+", "+pad.y()+", "+pad.z(),
                    "&#E8EEF6Świat: &#E5EAF0"+
                            (Bukkit.getWorld(pad.world())==null?"Niezaładowany":
                                    Bukkit.getWorld(pad.world()).getName()),
                    "&#89E5B0Teleport jest aktywny",
                    "&#687A8CUsuń podpisany blok zwykłym zniszczeniem."));
        }
        if(pads.isEmpty())inv.setItem(22,GuiTheme.action(
                Material.BOOK,"&#58B8FF&lBRAK POSTAWIONYCH BLOKÓW",
                "&#B9C5D2Wróć i odbierz pierwszy blok teleportu."));
        if(page>0)inv.setItem(45,GuiTheme.action(Material.ARROW,"&#FFE47A← Poprzednia"));
        if((page+1)*PAGE_SIZE<pads.size())
            inv.setItem(53,GuiTheme.action(Material.ARROW,"&#FFE47ANastępna →"));
        inv.setItem(49,GuiTheme.button(Material.COMPASS,
                "&#D4AF37&lODBIERZ KOLEJNY BLOK",
                "&#FFE47A» KLIKNIJ, ABY WRÓCIĆ"));
        player.openInventory(inv);
    }
    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||
                !holder.viewer.equals(player.getUniqueId())||!allowed(player)||
                event.getClickedInventory()!=holder.inventory||
                event.isShiftClick()||
                !(event.getClick().isLeftClick()||event.getClick().isRightClick())||
                event.getCursor()!=null&&!event.getCursor().getType().isAir())return;
        int slot=event.getRawSlot();
        if(holder.page==HOME){
            if(slot==11||slot==15){
                if(issuer==null){Messages.error(player,"Wydawanie bloków jest wyłączone.");return;}
                RtpPadRepository.Mode mode=slot==11?RtpPadRepository.Mode.SOLO:
                        RtpPadRepository.Mode.GROUP;
                player.closeInventory();
                issuer.issue(player,mode);
            }else if(slot==22)list(player);
            else if(slot==26)player.closeInventory();
            return;
        }
        if(slot==49)open(player);
        else if(slot==45&&holder.page>0)showPage(player,holder.page-1,holder.pads);
        else if(slot==53&&(holder.page+1)*PAGE_SIZE<holder.pads.size())
            showPage(player,holder.page+1,holder.pads);
    }
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
}
