package pl.lokos.core.gui.ranks;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.PermissionCatalog;
import pl.lokos.core.registry.CommandCatalog;
import pl.lokos.core.manager.*;
import java.util.*;

/** Bezpieczne GUI rang, uprawnienia z serwera oraz wbudowane uprawnienia Core. */
public final class RankMenuFactory implements pl.lokos.core.commands.admin.RankCommand.Menus {
    public enum View { LIST, DETAILS, PERMISSIONS }
    public static final class Holder implements InventoryHolder {
        private final UUID owner;
        private final String rank;
        private final View view;
        private final int page;
        private Inventory inventory;
        Holder(UUID owner,String rank,View view,int page) {
            this.owner=owner;this.rank=rank;this.view=view;this.page=page;
        }
        public UUID owner(){return owner;}
        public String rank(){return rank;}
        public View view(){return view;}
        public int page(){return page;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private final NamespacedKey key;
    private final RankManager ranks;
    private final PermissionCatalog catalog;
    public RankMenuFactory(NamespacedKey key, RankManager ranks, CommandCatalog commands){
        this(key,ranks,commands,null);
    }
    public RankMenuFactory(NamespacedKey key, RankManager ranks, CommandCatalog commands,
                           pl.lokos.core.registry.CommandCatalog modules){
        this.key=key;this.ranks=ranks;this.catalog=new PermissionCatalog(commands,modules);
    }

    private static String gt(String fallback,String name,String value){
        return fallback.replace("{"+name+"}",value);
    }
    private ItemStack item(Material type,String name,String action,String... lore) {
        ItemStack item=GuiTheme.isBack(name)?GuiTheme.back(name):new ItemStack(type);
        ItemMeta meta=item.getItemMeta();
        if(!GuiTheme.isBack(name))meta.displayName(pl.lokos.core.helpers.ItemStyle.name(GuiTheme.itemTitle(name)));
        if(!GuiTheme.isBack(name))meta.lore(GuiTheme.lore(GuiTheme.actionLore(name,lore)));
        meta.getPersistentDataContainer().set(key,PersistentDataType.STRING,action);
        item.setItemMeta(meta);
        return item;
    }
    public String action(ItemStack item) {
        if(item==null||!item.hasItemMeta())return null;
        return item.getItemMeta().getPersistentDataContainer().get(key,PersistentDataType.STRING);
    }
    private Inventory inventory(Player p,View view,String name,int page,String title) {
        Holder holder=new Holder(p.getUniqueId(),name,view,page);
        Inventory inv=Bukkit.createInventory(holder,54,Colors.guiTitle(GuiTheme.title(title)));
        holder.inventory=inv;
        pl.lokos.core.helpers.ProfileGuiStyle.fill(inv);
        p.openInventory(inv);
        return inv;
    }
    public void list(Player p,int page){
        List<RankSnapshot.Rank> all=ranks.snapshot().ranks().values().stream()
                .sorted(Comparator.comparingInt((RankSnapshot.Rank r)->r.position()==null?9999:r.position())
                        .thenComparing(RankSnapshot.Rank::name)).toList();
        int max=Math.max(0,(all.size()-1)/36),current=Math.min(Math.max(0,page),max);
        Inventory inv=inventory(p,View.LIST,null,current,gt("Rangi: strona {page}","page",String.valueOf(current+1)));
        for(int i=current*36;i<Math.min(all.size(),(current+1)*36);i++){
            var r=all.get(i);
            inv.setItem(i-current*36+9,item(r.name().equals("gracz")?org.bukkit.Material.BOOK:
                            org.bukkit.Material.NAME_TAG,
                    gt("&#FFE47A{rank}","rank",r.name()),"rank:"+r.name(),
                    "&8──────────────────────",
                    gt("&#E8EEF6Priorytet: &#FFE47A{position}","position",r.position()==null?"nieustawiony":String.valueOf(r.position())),
                    gt("&#E8EEF6Własne uprawnienia: &#89E5B0{count}","count",String.valueOf(ranks.snapshot().permissions().getOrDefault(r.name(),Set.of()).size())),
                    r.name().equals("gracz")?"&7Ranga podstawowa, nieusuwalna"
                            :"&7Możesz nią zarządzać",
                    "&8 ",
                    "&#89E5B0Kliknij, aby otworzyć"));
        }
        footer(inv,current,max,gt("Liczba rang: {count}","count",String.valueOf(all.size())));
    }
    public void details(Player p,String name){
        RankSnapshot.Rank r=ranks.snapshot().ranks().get(name);
        if(r==null)return;
        Inventory inv=inventory(p,View.DETAILS,name,0,gt("Ranga: {rank}","rank",name));
        inv.setItem(11,item(Material.ENCHANTED_BOOK,"&#FFE47A&lUPRAWNIENIA","perms",
                "&#A8B7C9Uprawnienia własne i dziedziczone.",
                "&#A8B7C9Dziedziczone są widoczne na niebiesko.",
                " ",
                "&#89E5B0Kliknij, aby zarządzać."));
        inv.setItem(13,item(Material.NAME_TAG,"&#9CF2FF&lDANE RANGI","noop",
                "&#E8EEF6Nazwa: &#E5EAF0"+name,
                "&#E8EEF6Prefix: &#E5EAF0"+r.prefix(),
                "&#E8EEF6Suffix: &#E5EAF0"+r.suffix(),
                "&#E8EEF6Pozycja: &#FFE47A"+(r.position()==null?"brak":r.position()),
                "&#9CF2FFNiższe rangi przekazują swoje uprawnienia."));
        inv.setItem(15,item(Material.BOOK,"&#FFE47A&lUSTAWIENIA","noop",
                "&#A8B7C9Edycja nazwy i wyglądu: /ranga edytuj",
                "&#A8B7C9Kolejność rang: /ranga pozycja"));
        inv.setItem(31,item(Material.BARRIER,"&#FF727F&lUSUWANIE","noop",
                name.equals("gracz")?"&#FF727FRangi Gracz nie można usunąć.":
                        "&#A8B7C9Usuń rangę komendą /ranga usun "+name));
        inv.setItem(48,item(org.bukkit.Material.OAK_DOOR,"&#A8B7C9Wróć","back"));
    }
    public List<String> permissions(){return catalog.suggestions();}

    /**
     * A node inherited from a lower position is effective, but is not an
     * editable direct grant. Prevent a misleading RED "disabled" icon and
     * prevent an ineffective click that would toggle only the higher rank.
     */
    public static String inheritedFrom(RankSnapshot snapshot,String rankName,String node){
        RankSnapshot.Rank rank=snapshot.ranks().get(rankName);
        if(rank==null||rank.position()==null||node==null)return null;
        return snapshot.ranks().values().stream()
                .filter(lower->lower.position()!=null
                        &&lower.position()>rank.position())
                .sorted(Comparator.comparingInt(RankSnapshot.Rank::position).reversed())
                .filter(lower->{
                    Set<String> assigned=snapshot.permissions().getOrDefault(lower.name(),Set.of());
                    if(assigned.isEmpty())return false;
                    var inheritable=new HashSet<>(assigned);
                    inheritable.remove("*"); // never inherit full administrator bypass
                    return PermissionCatalog.granted(inheritable,false,node);
                })
                .map(RankSnapshot.Rank::name).findFirst().orElse(null);
    }
    public void permissions(Player p,String name,int page) {
        if(!ranks.snapshot().ranks().containsKey(name))return;
        List<PermissionCatalog.Feature> entries=catalog.features();
        int max=Math.max(0,(entries.size()-1)/36),current=Math.min(Math.max(0,page),max);
        Inventory inv=inventory(p,View.PERMISSIONS,name,current,gt("Uprawnienia: {rank}","rank",name));
        RankSnapshot snapshot=ranks.snapshot();
        Set<String> granted=snapshot.permissions().getOrDefault(name,Set.of());
        for(int i=current*36;i<Math.min(entries.size(),(current+1)*36);i++){
            PermissionCatalog.Feature feature=entries.get(i);
            String permission=feature.permission();
            boolean direct=PermissionCatalog.granted(granted,false,permission);
            String inherited=inheritedFrom(snapshot,name,permission);
            boolean active=direct||inherited!=null;
            List<String> tooltip=new ArrayList<>();
            tooltip.add(GuiTheme.RULE);
            tooltip.add("&#9CF2FFKategoria: &#E5EAF0"+feature.category());
            tooltip.add("&#E8EEF6Stan: "+(direct?"&#89E5B0Włączone bezpośrednio"
                    :inherited!=null?"&#9CF2FFDziedziczone z "+inherited
                    :"&#FF727FWyłączone"));
            tooltip.add("&8 ");
            tooltip.add("&#9CF2FF✦ CO UMOŻLIWIA?");
            for(String line:wrap(feature.description(),42))tooltip.add("&7"+line);
            for(String line:wrap(feature.details(),42))tooltip.add("&7"+line);
            tooltip.add("&8 ");
            tooltip.add("&#E8EEF6Uprawnienie: &#E5EAF0"+permission);
            tooltip.add(" ");
            tooltip.add(inherited!=null&&!direct
                    ?"&#9CF2FFAby zmienić dostęp, edytuj rangę "+inherited+"."
                    :"&#89E5B0Kliknij, aby przełączyć dostęp.");
            inv.setItem(9+i-current*36,item(
                    inherited!=null&&!direct?Material.LIGHT_BLUE_DYE:
                    direct?Material.LIME_DYE:Material.RED_DYE,
                    (active?"&#89E5B0":"&#FF727F")+feature.name(),
                    inherited!=null&&!direct?"noop":"toggle:"+permission,
                    tooltip.toArray(String[]::new)));
        }
        footer(inv,current,max,gt("Dostępne uprawnienia: {count}","count",String.valueOf(entries.size())));
        inv.setItem(48,item(org.bukkit.Material.OAK_DOOR,"&#A8B7C9Wróć","back"));
    }
    private static List<String> wrap(String value,int limit) {
        List<String> out=new ArrayList<>();
        StringBuilder line=new StringBuilder();
        for(String word:value.split("\\s+")){
            if(line.length()>0 && line.length()+1+word.length()>limit){
                out.add(line.toString());
                line.setLength(0);
            }
            if(line.length()>0)line.append(' ');
            line.append(word);
        }
        if(!line.isEmpty())out.add(line.toString());
        return out;
    }

    private void footer(Inventory inv,int current,int max,String label){
        if(current>0)inv.setItem(45,item(org.bukkit.Material.ARROW,"&#FFE47A← Poprzednia strona","page:"+(current-1)));
        if(current<max)inv.setItem(53,item(org.bukkit.Material.ARROW,"&#FFE47ANastępna strona →","page:"+(current+1)));
        inv.setItem(49,item(org.bukkit.Material.BOOK,
                "&#FFE47A"+label,"noop","&#A8B7C9Strona: &#FFE47A{page}&#687A8C/&#FFE47A{pages}"
                        .replace("{page}",String.valueOf(current+1))
                        .replace("{pages}",String.valueOf(max+1))));
    }
}
