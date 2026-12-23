package pl.lokos.core.quests;

import io.papermc.paper.command.brigadier.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import pl.lokos.core.helpers.Colors;

public final class AnglerAlbum implements Listener,BasicCommand {
    private static final NamespacedKey RECORDS=new NamespacedKey("core","angler_records");
    private static final NamespacedKey CATCH=new NamespacedKey("core","angler_catch");
    private final JavaPlugin plugin;
    public AnglerAlbum(JavaPlugin plugin){this.plugin=plugin;}
    static int grams(ItemStack stack){
        if(!stack.hasItemMeta())return 0;
        int[] data=stack.getItemMeta().getPersistentDataContainer().get(CATCH,PersistentDataType.INTEGER_ARRAY);
        if(data==null||data.length!=2||data[0]<0||data[0]>=AnglerSpecies.ALL.size())return 0;
        int max=AnglerSpecies.ALL.get(data[0]).maximum();
        return data[1]>=max/5&&data[1]<=max?data[1]:0;
    }
    private static int[] records(Player player){
        int[] saved=player.getPersistentDataContainer().get(RECORDS,PersistentDataType.INTEGER_ARRAY);
        return saved==null?new int[AnglerSpecies.ALL.size()]:Arrays.copyOf(saved,AnglerSpecies.ALL.size());
    }
    static int weigh(Player player,Item item){
        ItemStack stack=item.getItemStack();
        if(stack.hasItemMeta()||stack.getAmount()!=1)return 0;
        var rng=ThreadLocalRandom.current();
        int i=AnglerSpecies.draw(rng);
        var species=AnglerSpecies.ALL.get(i);
        int grams=species.weigh(rng);
        var meta=stack.getItemMeta();
        meta.displayName(Colors.color("&#9CF2FF"+species.name()+" &#687A8C• &#FFE47A"+AnglerSpecies.weight(grams)));
        meta.lore(List.of(Colors.color(AnglerSpecies.rarity(i)+" &#687A8C• &#BBC8D7Gatunek "+(i+1)+"/120"),
                Colors.color("&#BBC8D7Album Wędkarza &#70D6E8/klaster")));
        meta.getPersistentDataContainer().set(CATCH,PersistentDataType.INTEGER_ARRAY,new int[]{i,grams});
        stack.setItemMeta(meta);item.setItemStack(stack);
        int[] history=records(player);
        if(grams>history[i]){
            boolean first=history[i]==0;
            history[i]=grams;
            player.getPersistentDataContainer().set(RECORDS,PersistentDataType.INTEGER_ARRAY,history);
            player.sendMessage(Colors.color((first?"&#89E5B0✦ Nowy gatunek":"&#FFE47A★ Nowy rekord")+
                    " &#687A8C• &#FAFAF7"+species.name()+" &#FFE47A"+AnglerSpecies.weight(grams)+" &#687A8C• &#70D6E8/klaster"));
        }
        return grams;
    }
    private static final class Page implements InventoryHolder {
        final Inventory inv;
        final int index;
        Page(int index){
            this.index=index;
            inv=Bukkit.createInventory(this,54,Colors.color("&#FFE47AAlbum ryb &#687A8C• "+AnglerSpecies.rarity(index*30)));
        }
        public Inventory getInventory(){return inv;}
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        if(source.getSender() instanceof Player p)open(p,0);
    }
    private static ItemStack icon(Material type,String name,String detail){
        var stack=new ItemStack(type);
        var meta=stack.getItemMeta();meta.displayName(Colors.color(name));
        meta.lore(List.of(Colors.color(detail)));stack.setItemMeta(meta);return stack;
    }
    private void open(Player player,int group){
        var page=new Page(group);
        var best=records(player);
        for(int j=0;j<30;j++){
            int i=group*30+j;
            var fish=AnglerSpecies.ALL.get(i);
            page.inv.setItem(10+j/7*9+j%7,icon(best[i]==0?Material.GRAY_DYE:Material.TROPICAL_FISH,
                    "&#FAFAF7"+fish.name(),best[i]==0?"&#A8B7C9Jeszcze nie złowiono":"&#89E5B0Rekord • "+AnglerSpecies.weight(best[i])));
        }
        page.inv.setItem(4,icon(Material.FISHING_ROD,"&#FFE47AOdkryte • "+Arrays.stream(best).filter(v->v>0).count()+"/120",
                "&#BBC8D7Dołącz do Wędkarza i łów poza wydarzeniem."));
        for(int i=0;i<4;i++)page.inv.setItem(49+i,icon(i==group?Material.NETHER_STAR:Material.BOOK,
                AnglerSpecies.rarity(i*30),"&#A8B7C9Kliknij, aby przejrzeć gatunki"));
        player.openInventory(page.inv);
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Page page))return;
        e.setCancelled(true);
        int group=e.getRawSlot()-49;
        if(group>=0&&group<4&&e.getWhoClicked() instanceof Player p)
            Bukkit.getScheduler().runTask(plugin,()->{if(p.isOnline()&&p.getOpenInventory().getTopInventory()==page.inv)open(p,group);});
    }
    @EventHandler public void drag(InventoryDragEvent e){
        if(e.getView().getTopInventory().getHolder() instanceof Page)e.setCancelled(true);
    }
}
