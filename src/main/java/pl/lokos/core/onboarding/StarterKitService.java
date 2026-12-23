package pl.lokos.core.onboarding;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.edition.EditionService;
import pl.lokos.core.helpers.Colors;

/**
 * Wooden pickaxe, wooden axe and four apples for the first accepted entry of a new player. The edition number is written
 * into the player's own saved data together with the items: after a crash either both are there or neither, so the kit is
 * neither lost nor given twice.
 */
public final class StarterKitService {
    private static final NamespacedKey RECEIVED=new NamespacedKey("core","starter_kit_edition");
    private final JavaPlugin plugin;
    private final StarterKitRepository repository;
    private final Supplier<EditionService> edition;
    private final Predicate<UUID> authenticated;

    public StarterKitService(JavaPlugin plugin,DatabaseExecutor database,Supplier<EditionService> edition,Predicate<UUID> authenticated){
        this.plugin=plugin;this.repository=new StarterKitRepository(database);this.edition=edition;this.authenticated=authenticated;
    }
    static List<ItemStack> items(){
        return List.of(new ItemStack(Material.WOODEN_PICKAXE),new ItemStack(Material.WOODEN_AXE),new ItemStack(Material.APPLE,4));
    }
    /** Called after the network session of the player was accepted. */
    public void admitted(Player player){
        EditionService editions=edition.get();
        if(editions==null||!editions.ready())return;
        int number=editions.snapshot().edition();
        if(received(player)==number)return;
        UUID id=player.getUniqueId();
        long firstPlayed=player.hasPlayedBefore()?Math.max(1,player.getFirstPlayed()):0;
        repository.claim(id,number,firstPlayed,System.currentTimeMillis()).whenComplete((state,error)->{
            if(error!=null){plugin.getLogger().log(Level.WARNING,"Zestaw startowy: sprawdzę ponownie przy następnym wejściu "+id,error);return;}
            if(state!=StarterKitRepository.State.PENDING||!plugin.isEnabled())return;
            // A moment later the welcome screen and the resource pack no longer cover the message.
            Bukkit.getScheduler().runTaskLater(plugin,()->give(id,number),40L);
        });
    }
    private static int received(Player player){
        Integer value=player.getPersistentDataContainer().get(RECEIVED,PersistentDataType.INTEGER);
        return value==null?-1:value;
    }
    private void give(UUID id,int number){
        Player player=Bukkit.getPlayer(id);
        // Gone, dead or logged out again: the row stays PENDING and the next entry delivers it.
        if(player==null||player.isDead()||!authenticated.test(id))return;
        if(received(player)==number){confirm(id,number);return;}
        for(ItemStack item:items())for(ItemStack extra:player.getInventory().addItem(item).values())
            player.getWorld().dropItem(player.getLocation(),extra).setOwner(id);
        player.getPersistentDataContainer().set(RECEIVED,PersistentDataType.INTEGER,number);
        player.saveData();
        confirm(id,number);
        player.sendMessage(Colors.color("&r"));
        player.sendMessage(Colors.color("&#FFE47A&lWitaj na RawCraft, "+player.getName()+"!"));
        player.sendMessage(Colors.color("&#E8EEF6Na dobry początek dostajesz:"));
        player.sendMessage(Colors.color("&#89E5B0  • drewniany kilof   • drewnianą siekierę   • 4 jabłka"));
        player.sendMessage(Colors.color("&#BBC8D7Nie wiesz, od czego zacząć? Wpisz &#70D6E8/pomoc&#BBC8D7."));
        player.sendMessage(Colors.color("&r"));
        player.playSound(player.getLocation(),Sound.ENTITY_PLAYER_LEVELUP,.6f,1.4f);
    }
    private void confirm(UUID id,int number){
        repository.delivered(id,number,System.currentTimeMillis()).exceptionally(error->{
            // The mark in the player's data already prevents a second kit; the row is confirmed at the next entry.
            plugin.getLogger().log(Level.FINE,"Zestaw startowy: potwierdzenie "+id,error);return null;
        });
    }
}
