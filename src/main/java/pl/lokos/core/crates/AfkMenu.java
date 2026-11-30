package pl.lokos.core.crates;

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
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;

/** Main-thread-only AFK dashboard; settings survive relogs and server restarts. */
public final class AfkMenu implements Listener {
    private static final int[] MUSIC_SLOTS={11,13,15};
    private final JavaPlugin plugin;
    private final CrateManager crates;
    public AfkMenu(JavaPlugin plugin,CrateManager crates){
        this.plugin=Objects.requireNonNull(plugin);
        this.crates=Objects.requireNonNull(crates);
    }
    private static final class Holder implements InventoryHolder {
        final UUID player;
        Inventory inventory;
        Holder(UUID player){this.player=player;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private static ItemStack item(Material material,String name,String... lore){
        ItemStack result=new ItemStack(material);
        var meta=result.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(ProfileGuiStyle.itemName(name)));
        meta.lore(pl.lokos.core.helpers.GuiTheme.lore(lore));
        result.setItemMeta(meta);
        return result;
    }
    public boolean allowedAt(org.bukkit.Location target){return crates.inAfkRegion(target);}
    public boolean allowedHere(Player player){
        return player!=null&&crates.afkStats(player).inside();
    }
    public void open(Player player){
        if(!allowedHere(player)){
            pl.lokos.core.helpers.Messages.error(player,
                    "Panel AFK otworzysz tylko w strefie AFK.");
            return;
        }
        if(!player.isOnline())return;
        var stats=crates.afkStats(player);
        var mode=AfkMusicPreference.get(player);
        Holder holder=new Holder(player.getUniqueId());
        Inventory inv=Bukkit.createInventory(holder,36,Colors.guiTitle(ProfileGuiStyle.title("Strefa AFK")));
        holder.inventory=inv;
        ProfileGuiStyle.fill(inv);
        inv.setItem(4,item(Material.CLOCK,"&#D4AF37&lTWOJA STREFA AFK",
                "&#A8B7C9Status: "+(stats.inside()?"&#89E5B0Jesteś w strefie":"&#FF8888Poza strefą"),
                "&#A8B7C9Łączny czas AFK: &#FFE47A"+(stats.lifetimeSeconds()/3600)+"h "+((stats.lifetimeSeconds()%3600)/60)+"m",
                "&#A8B7C9Czas tej serii: &#FFE47A"+AfkStayTracker.countdown((int)Math.min(Integer.MAX_VALUE,stats.seconds())), 
                "&#A8B7C9Minuty do klucza: &#FFE47A"+stats.progress()+"/"+stats.required(),
                "&#A8B7C9Nagroda: &#FFE47A1 klucz za godzinę, maks. "+stats.dailyLimit()+" dziennie.",
                stats.nextKeys()>0?"&#A8B7C9Kolejny za: &#FFE47A"+AfkStayTracker.countdown(stats.remainingSeconds())
                        :"&#89E5B0Limit na dziś wykorzystany. Odnowienie o północy.",
                "&#A8B7C9Klucze dzisiaj: &#FFE47A"+stats.dailyKeys()+"/"+stats.dailyLimit(),
                "&#A8B7C9W strefie AFK nie liczy się czas gry ani pieniądze.",
                "&#A8B7C9Klucze z tej serii: &#FFE47A"+stats.keys()));
        AfkMusicPreference.Mode[] modes=AfkMusicPreference.Mode.values();
        Material[] icons={Material.MUSIC_DISC_LAVA_CHICKEN,Material.MUSIC_DISC_BOUNCE,Material.BARRIER};
        for(int i=0;i<modes.length;i++){
            boolean active=mode==modes[i];
            inv.setItem(MUSIC_SLOTS[i],item(icons[i],
                    (active?"&#89E5B0✔ ":"&#D4AF37♪ ")+modes[i].title(),
                    active?"&#89E5B0Aktualnie wybrana":"&#BBC8D7Kliknij, aby wybrać",
                    "&#A8B7C9"+modes[i].genre(),
                    crates.musicSupported(player,modes[i])?"&#A8B7C9Słyszysz ją wyłącznie Ty, w strefie AFK.":"&#FF8888Ta płyta wymaga nowszej wersji klienta.",
                    "&#A8B7C9Wybór zapisuje się automatycznie."));
        }
        inv.setItem(31,item(Material.OAK_DOOR,"&#FF8888Zamknij"));
        GuiSoundService.play(player,GuiSoundService.Cue.OPEN);
        player.openInventory(inv);
    }
    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)
                ||!holder.player.equals(player.getUniqueId())
                ||!GuiInteractionPolicy.action(event.getRawSlot(),event.getView().getTopInventory().getSize(),
                        event.getClick(),event.getCursor()==null
                                ||event.getCursor().getType().isAir()))return;
        int slot=event.getRawSlot();
        if(slot==31){player.closeInventory();return;}
        for(int i=0;i<MUSIC_SLOTS.length;i++)if(slot==MUSIC_SLOTS[i]){
            var selected=AfkMusicPreference.Mode.values()[i];
            if(!crates.musicSupported(player,selected)){pl.lokos.core.helpers.Messages.error(player,"Ta płyta wymaga nowszej wersji Minecrafta.");return;}
            crates.musicChanged(player);AfkMusicPreference.set(player,selected);
            Bukkit.getScheduler().runTask(plugin,()->open(player));
            return;
        }
    }
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)event.setCancelled(true);
    }
}
