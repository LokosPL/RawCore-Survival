package pl.lokos.core.gui.guide;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.registry.CommandCatalog;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Read-only command reference. No card dispatches a game command or transaction. */
public final class CommandHelpMenu implements Listener {
    private static final int[] CONTENT={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    private static final int[] CARDS={10,13,16,28,31,34};
    private final JavaPlugin plugin;
    private final CommandCatalog catalog;
    private final Predicate<Player> allowed;
    private Consumer<Player> home=p->{};
    private static final class View implements InventoryHolder {
        final UUID owner;
        final Map<Integer,Consumer<Player>> actions=new HashMap<>();
        Inventory inventory;
        boolean opening=true;
        BukkitTask animation;
        View(UUID owner){this.owner=owner;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private record Card(String title,List<String> lines){}
    public CommandHelpMenu(JavaPlugin plugin,CommandCatalog catalog,Predicate<Player> allowed){
        this.plugin=Objects.requireNonNull(plugin);
        this.catalog=Objects.requireNonNull(catalog);
        this.allowed=Objects.requireNonNull(allowed);
    }
    public void setHome(Consumer<Player> home){this.home=Objects.requireNonNull(home);}
    private boolean usable(Player p){return plugin.isEnabled()&&p.isOnline()&&allowed.test(p);}
    private List<CommandDocs.Doc> visible(Player p){
        return catalog.registeredIdentifiers().stream().filter(id->catalog.documentedFor(p,id))
                .map(id->catalog.docFor(p,id)).filter(Objects::nonNull)
                .sorted(Comparator.comparing(CommandDocs.Doc::group).thenComparing(CommandDocs.Doc::id)).toList();
    }
    private View view(Player p,String caption){
        View v=new View(p.getUniqueId());
        v.inventory=Bukkit.createInventory(v,54,HelpStyle.title(caption));
        ProfileGuiStyle.fill(v.inventory);
        return v;
    }
    private void show(Player p,View v,boolean firstOpening){
        v.animation=HelpAnimation.open(plugin,p,v.inventory,firstOpening,()->usable(p),()->v.opening=false);
    }
    private void button(View v,int slot,Material icon,String title,String hint,Consumer<Player> action,String... lines){
        button(v,slot,icon,title,hint,action,HelpStyle.lore(lines));
    }
    private void button(View v,int slot,Material icon,String title,String hint,Consumer<Player> action,List<Component> lines){
        if(HelpCards.navigation(icon,title)){v.inventory.setItem(slot,HelpCards.nav(icon,title));v.actions.put(slot,action);return;}
        List<Component> lore=new ArrayList<>(lines);
        if(!lore.isEmpty())lore.add(Component.empty());
        lore.add(HelpStyle.actionHint(hint));
        v.inventory.setItem(slot,HelpCards.card(icon,title,lore));v.actions.put(slot,action);
    }
    public void open(Player p){
        if(!usable(p))return;
        View v=view(p,"Pomoc • komendy");
        var docs=visible(p);
        v.inventory.setItem(4,HelpCards.card(Material.WRITABLE_BOOK,"Komendy według tematu",
                "Wybierz dział i komendę. Każda karta wyjaśnia użycie, argumenty i warunki.",
                "",
                "Pokazujemy polecenia zarejestrowane na tym serwerze i dostępne dla Twojego konta.",
                "",
                "Przeglądanie opisów niczego nie kupuje ani nie wykonuje."));
        List<String> groups=docs.stream().map(CommandDocs.Doc::group).distinct().toList();
        int pos=0;
        for(String group:groups){
            long count=docs.stream().filter(d->d.group().equals(group)).count();
            int slot=CONTENT[pos++];
            List<Component> lore=new ArrayList<>();
            lore.add(HelpStyle.stat("Dostępne komendy",count));
            lore.add(Component.empty());
            lore.addAll(HelpStyle.lore("Składnia, przykłady i szczegółowe wyjaśnienia."));
            button(v,slot,Material.BOOK,group,"Otwórz dział",player->group(player,group,0),lore);
        }
        button(v,45,Material.ARROW,"Wróć do pomocy","Wróć",home,"Wszystkie tematy poradnika.");
        button(v,49,Material.BARRIER,"Zamknij","Zamknij",Player::closeInventory,"Do opisów wrócisz przez /pomoc komendy.");
        show(p,v,true);
    }
    private void group(Player p,String group,int requested){
        if(!usable(p))return;
        var docs=visible(p).stream().filter(d->d.group().equals(group)).toList();
        int pages=Math.max(1,(docs.size()+CONTENT.length-1)/CONTENT.length);
        int page=Math.clamp(requested,0,pages-1);
        View v=view(p,"Komendy • "+group);
        List<Component> header=new ArrayList<>();
        header.add(HelpStyle.stat("Strona",(page+1)+" / "+pages));
        header.add(Component.empty());
        header.addAll(HelpStyle.lore("Wybierz komendę, aby przeczytać pełny opis."));
        v.inventory.setItem(4,HelpCards.card(Material.BOOK,group,header));
        for(int i=page*CONTENT.length;i<Math.min(docs.size(),(page+1)*CONTENT.length);i++){
            var doc=docs.get(i);var definition=catalog.get(doc.id());
            List<String> lines=new ArrayList<>();
            lines.add(definition.description());
            lines.add("");
            lines.add(doc.usage().isEmpty()?"/"+doc.id():doc.usage().getFirst());
            if(!definition.aliases().isEmpty())lines.add("Aliasy: "+String.join(", ",definition.aliases().stream().map(s->"/"+s).toList()));
            button(v,CONTENT[i-page*CONTENT.length],Material.PAPER,"/"+definition.name(),"Otwórz opis",
                    player->detail(player,doc.id(),page,0),lines.toArray(String[]::new));
        }
        button(v,45,Material.ARROW,"Wróć do kategorii","Wróć",this::open);
        if(page>0)button(v,48,Material.ARROW,"Poprzednia strona","Wstecz",player->group(player,group,page-1));
        if(page+1<pages)button(v,50,Material.ARROW,"Następna strona","Dalej",player->group(player,group,page+1));
        button(v,53,Material.BOOK,"Spis treści pomocy","Wróć",home);
        button(v,49,Material.BARRIER,"Zamknij","Zamknij",Player::closeInventory);
        show(p,v,false);
    }
    private static void addCards(List<Card> cards,String title,List<String> lines,int size){
        for(int i=0;i<lines.size();i+=size)cards.add(new Card(title+(lines.size()>size?" • "+(i/size+1):""),
                List.copyOf(lines.subList(i,Math.min(lines.size(),i+size)))));
    }
    private void detail(Player p,String id,int groupPage,int requested){
        if(!usable(p)||!catalog.documentedFor(p,id))return;
        var doc=catalog.docFor(p,id);if(doc==null)return;
        var definition=catalog.get(id);
        List<Card> cards=new ArrayList<>();
        addCards(cards,"Składnia i argumenty",doc.usage(),4);
        addCards(cards,"Przykłady",doc.examples(),3);
        addCards(cards,"Działanie i warunki",doc.details(),4);
        List<String> access=new ArrayList<>();
        access.add("Nawiasy <...> oznaczają wymagany argument, a [...] opcjonalny. Nie wpisuj nawiasów.");
        access.add("");
        access.add("Uprawnienie: "+definition.permission());
        access.add("Dostęp i warunki są ponownie sprawdzane przy wykonaniu polecenia.");
        if(!definition.aliases().isEmpty()){
            access.add("");
            access.add("Aliasy: "+String.join(", ",definition.aliases().stream().map(s->"/"+s).toList()));
        }
        cards.add(new Card("Dostęp i aliasy",access));
        int pages=Math.max(1,(cards.size()+CARDS.length-1)/CARDS.length);
        int page=Math.clamp(requested,0,pages-1);
        View v=view(p,"Pomoc • /"+definition.name());
        List<Component> header=new ArrayList<>(HelpStyle.lore(definition.description(),""));
        header.add(Component.empty());
        header.add(HelpStyle.stat("Strona opisu",(page+1)+" / "+pages));
        header.add(Component.empty());
        header.addAll(HelpStyle.lore("To instrukcja. Żadna karta nie uruchamia komendy."));
        v.inventory.setItem(4,HelpCards.card(Material.WRITABLE_BOOK,"/"+definition.name(),header));
        for(int i=page*CARDS.length;i<Math.min(cards.size(),(page+1)*CARDS.length);i++){
            Card card=cards.get(i);v.inventory.setItem(CARDS[i-page*CARDS.length],
                    HelpCards.card(Material.PAPER,card.title(),card.lines().toArray(String[]::new)));
        }
        button(v,45,Material.ARROW,"Wróć do listy komend","Wróć",player->group(player,doc.group(),groupPage));
        if(page>0)button(v,48,Material.ARROW,"Poprzednia strona","Wstecz",player->detail(player,id,groupPage,page-1));
        if(page+1<pages)button(v,50,Material.ARROW,"Następna strona","Dalej",player->detail(player,id,groupPage,page+1));
        button(v,53,Material.BOOK,"Spis treści pomocy","Wróć",home);
        button(v,49,Material.BARRIER,"Zamknij","Zamknij",Player::closeInventory);
        show(p,v,false);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof View v))return;
        e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!v.owner.equals(p.getUniqueId())||!usable(p)||v.opening
                ||!GuiInteractionPolicy.action(e.getRawSlot(),v.inventory.getSize(),e.getClick(),e.getCursor().getType().isAir()))return;
        var action=v.actions.get(e.getRawSlot());if(action==null)return;
        if(!HelpMenu.isBack(e.getCurrentItem()))pl.lokos.core.gui.GuiSoundService.play(p,pl.lokos.core.gui.GuiSoundService.Cue.NAVIGATE);
        Bukkit.getScheduler().runTask(plugin,()->{
            if(usable(p)&&!v.opening&&p.getOpenInventory().getTopInventory()==v.inventory)action.accept(p);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)
    public void drag(InventoryDragEvent e){
        if(e.getView().getTopInventory().getHolder() instanceof View)e.setCancelled(true);
    }
    @EventHandler
    public void close(InventoryCloseEvent e){
        if(e.getInventory().getHolder() instanceof View v&&v.animation!=null)v.animation.cancel();
    }
}

