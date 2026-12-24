package pl.lokos.core.journey;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

public final class WorldCampaignService implements Listener,AutoCloseable {
    private java.util.function.Consumer<Player> finale;
    public void setFinale(java.util.function.Consumer<Player> opener){finale=opener;}
    private java.util.function.Predicate<UUID> notificationAudience=id->false;
    public void setNotificationAudience(java.util.function.Predicate<UUID> audience){notificationAudience=Objects.requireNonNull(audience);}
    private final JavaPlugin plugin;private final WorldCampaignRepository repository;private final EconomyManager economy;
    private final SurvivalProgressService journey;private final CombatManager combat;private final Predicate<UUID> blocked;private final BooleanSupplier ready;
    private final Set<String> paying=new HashSet<>();private final Map<String,Long> retry=new HashMap<>();
    private WorldCampaign current;private boolean closed,loading,claiming;private long seconds;
    private static final class Menu implements InventoryHolder{
        public String guideActivity(){return "visit_campaign";}final UUID owner;Inventory inventory;Menu(UUID id){owner=id;}public Inventory getInventory(){return inventory;}}
    public WorldCampaignService(JavaPlugin plugin,DatabaseExecutor db,EconomyManager economy,SurvivalProgressService journey,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready){this.plugin=plugin;repository=new WorldCampaignRepository(db);this.economy=economy;this.journey=journey;this.combat=combat;this.blocked=blocked;this.ready=ready;}
    public CompletableFuture<Void> ready(){return repository.ready();}
    public int energy(int base){return current!=null&&current.benefit(System.currentTimeMillis())?WorldCampaign.discountedEnergy(base):base;}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
    private boolean calm(Player p){return allowed(p)&&!p.isDead()&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    private void main(Runnable r){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)r.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    public void tick(){
        if(closed||!ready.getAsBoolean())return;seconds++;
        if(!loading&&(current==null||seconds%15==0)){
            loading=true;int online=(int)Bukkit.getOnlinePlayers().stream().filter(p->allowed(p)&&pl.lokos.core.security.GameplayAccess.allModes(p)).count();
            repository.tick(System.currentTimeMillis(),online).whenComplete((value,error)->main(()->{
                loading=false;if(error!=null){plugin.getLogger().warning("Kampania czeka na SQL: "+error);return;}
                WorldCampaign previous=current;current=value;
                if(previous!=null&&(!previous.id().equals(value.id())||previous.phase()!=value.phase()))for(Player p:Bukkit.getOnlinePlayers())if(calm(p)&&notificationAudience.test(p.getUniqueId()))p.sendMessage(pl.lokos.core.helpers.ChatCard.titled("Nowy rozdział kampanii").icon(p,"[event]")
                        .line("&#FFE47A"+value.title()).line("Otwórz działkę → Technologie i rozwój → Kampania świata.").command("/dzialka").build());
            }));
        }
        if(seconds%3600==0){long now=System.currentTimeMillis();retry.entrySet().removeIf(e->e.getValue()<now);}
    }
    private void pay(WorldCampaignRepository.Claim claim){
        String key=claim.campaign()+":"+claim.phase()+":"+claim.player();long now=System.currentTimeMillis();
        if(retry.getOrDefault(key,0L)>now||!paying.add(key))return;
        String tx="journey:campaign:"+UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        economy.journeyTransaction(claim.player(),claim.name(),WorldCampaignRepository.REWARD,tx,repository.reward(claim,now)).whenComplete((result,error)->main(()->{
            paying.remove(key);if(error!=null){retry.put(key,System.currentTimeMillis()+300_000);return;}
            Player p=Bukkit.getPlayer(claim.player());if(p!=null&&allowed(p)&&result.changed())Messages.success(p,"Nagroda za kampanię: +500 $. Nowe cele: /dzialka → Technologie i rozwój.");
        }));
    }
    public void open(Player p){
        if(!calm(p))return;WorldCampaign value=current;if(value==null){Messages.info(p,"Wczytuję kampanię świata.");return;}
        Inventory previous=p.getOpenInventory().getTopInventory();
        repository.contribution(value.id(),value.phase(),p.getUniqueId()).whenComplete((points,error)->main(()->{
            if(!calm(p)||p.getOpenInventory().getTopInventory()!=previous)return;if(error!=null){Messages.error(p,"Nie udało się wczytać kampanii. Spróbuj za chwilę.");return;}
            Menu m=new Menu(p.getUniqueId());Inventory inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("KAMPANIA ŚWIATA")));m.inventory=inv;ProfileGuiStyle.fill(inv);
            long hours=Math.max(0,(value.ends()-System.currentTimeMillis()+3_599_999)/3_600_000);
            inv.setItem(4,GuiTheme.button(Material.NETHER_STAR,"&#B58AFF"+value.title(),"&#BBC8D7Rozdział "+(value.phase()+1)+"/4 • pozostało około "+hours+" h.","&#BBC8D7Wspólny postęp: "+value.progress()+" / "+value.target()+" ("+Math.min(100,100L*value.progress()/Math.max(1,value.target()))+"%)","&#FFE47ATwoje punkty w tym rozdziale: "+points+" • nagroda od 30."));
            inv.setItem(20,GuiTheme.button(Material.COMPASS,"&#70D6E8I. Ślady Komety • 24 h","&#BBC8D7Odkryty sektor: 5 pkt, rdzeń meteorytu: 20 pkt.","&#BBC8D7Wyrób z warsztatu lub kontrakt: 10 pkt.","&#BBC8D7Z wydarzeń: pisanka 1, wielkie jajko 8, skarb 10, okaz 1."));
            inv.setItem(22,GuiTheme.button(Material.IRON_SWORD,"&#FF737FII. Nosiciele • 48 h","&#BBC8D7Potwór: 1 pkt, Tytan: 40 pkt.","&#BBC8D7Wyrób z warsztatu lub kontrakt: 10 pkt.","&#BBC8D7Z wydarzeń: ołtarz 15, dynia 5, pole 10, walka PvP 5."));
            inv.setItem(24,GuiTheme.button(Material.ECHO_SHARD,"&#B58AFFIII. Pieczęcie • 48 h","&#BBC8D7Przeciwnik Otchłani: 20 pkt, udana wyprawa: 30 pkt.","&#BBC8D7Wyrób z warsztatu lub kontrakt: 10 pkt.","&#BBC8D7Z wydarzeń: plon 1, obronione pole 10, ołtarz 10."));
            inv.setItem(31,GuiTheme.button(Material.ANVIL,"&#FFE47AIV. Następstwa • 48 h","&#BBC8D7Udały się trzy rozdziały? Wtedy przez 48 godzin","&#71DC93warsztat zużywa o 10% mniej energii.","&#BBC8D7Nie udały się: gramy dalej bez tej premii.","&#BBC8D7Ukończone rozdziały: "+Integer.bitCount(value.successes())+"/3.","&#BBC8D7Po sukcesie czeka finał: Przebudzenie Komety."));
            inv.setItem(40,GuiTheme.button(Material.EMERALD,"&#71DC93Nagroda za udział","&#BBC8D7Zdobądź 30 punktów w rozdziale, a dostaniesz 500 $.","&#BBC8D7Gdy rozdział się skończy, kliknij tutaj.","&#BBC8D7Serwer wypłaca najwyżej 50 000 $ dziennie.","&#BBC8D7Zabrakło na dziś? Nagroda poczeka do jutra."));
            if(finale!=null)inv.setItem(42,GuiTheme.action(Material.AMETHYST_SHARD,"&#B58AFFPrzebudzenie Komety","&#BBC8D7Walka finałowa ze Strażnikiem Komety."));
            String next=switch(value.phase()){case 0->"TERAZ: odkrywaj sektory dziczy, szukaj meteorytów lub wykonuj kontrakty.";case 1->"TERAZ: poluj na naturalne potwory i Tytanów lub wykonuj kontrakty.";case 2->"TERAZ: walcz w Otchłani, kończ wyprawy lub wykonuj kontrakty.";default->"Kampania się skończyła. Nowa ruszy sama.";};
            SystemPanels.explain(inv,"campaign",next);
            int activeSlot=switch(value.phase()){case 0->20;case 1->22;case 2->24;default->31;};
            var activeIcon=inv.getItem(activeSlot);if(activeIcon!=null){var meta=activeIcon.getItemMeta();meta.setEnchantmentGlintOverride(true);activeIcon.setItemMeta(meta);}
            inv.setItem(45,GuiTheme.action(Material.COMPASS,"&#70D6E8Rozwój działki"));inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));p.openInventory(inv);
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!calm(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();main(()->{
            if(!calm(p)||p.getOpenInventory().getTopInventory()!=m.inventory)return;
            if(slot==49)p.closeInventory();else if(slot==45)journey.open(p);else if(slot==42&&finale!=null)finale.accept(p);
            else if(slot==40&&!claiming){claiming=true;repository.claims(p.getUniqueId()).whenComplete((claims,error)->main(()->{claiming=false;if(error!=null){Messages.error(p,"Nie udało się wczytać nagród. Spróbuj za chwilę.");return;}if(claims.isEmpty())Messages.info(p,"Nie masz jeszcze nagrody. Zdobądź 30 punktów i poczekaj na koniec rozdziału.");for(var claim:claims)pay(claim);}));}
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    public void close(){closed=true;paying.clear();retry.clear();}
}
