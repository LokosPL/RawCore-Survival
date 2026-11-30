package pl.lokos.core.premium;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.rewards.KeyInbox;
import pl.lokos.core.helpers.*;
import pl.lokos.core.security.*;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * /premium: the three paid ranks side by side with the same descriptions as the ItemShop (PremiumDescriptions),
 * the player's current rank and shortcuts to every benefit. Entitlements stay SQL-authoritative elsewhere.
 */
public final class PremiumMenu implements Listener {
 private final JavaPlugin plugin;private final RankManager ranks;private final KeyInbox inbox;private final Predicate<Player> allowed;
 /** Opens the ItemShop on a rank (wired to NpcShop.openRank). */
 private BiConsumer<Player,PremiumTier> shop=(player,tier)->player.performCommand("itemshop");
 public void setShop(BiConsumer<Player,PremiumTier> opener){shop=Objects.requireNonNull(opener);}
 private static final class Menu implements InventoryHolder{final UUID owner;final Map<Integer,Runnable> actions=new HashMap<>();Inventory inv;Menu(UUID owner){this.owner=owner;}public Inventory getInventory(){return inv;}}
 private static final java.time.format.DateTimeFormatter DATE=java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(java.time.ZoneId.of("Europe/Warsaw"));
 public PremiumMenu(JavaPlugin plugin,RankManager ranks,KeyInbox inbox,Predicate<Player> allowed){this.plugin=plugin;this.ranks=ranks;this.inbox=inbox;this.allowed=allowed;}

 private static Material icon(PremiumTier tier){
  return switch(tier){
   case PREMIUM->Material.GOLDEN_HELMET;
   case PLUS->Optional.ofNullable(Material.matchMaterial("COPPER_HELMET")).orElse(Material.CHAINMAIL_HELMET);
   case PRO->Material.NETHERITE_HELMET;
   case NONE->Material.LEATHER_HELMET;
  };
 }
 private static void put(Menu m,int slot,ItemStack item,Runnable action){m.inv.setItem(slot,item);if(action!=null)m.actions.put(slot,action);}

 public void open(Player p){
  if(!allowed.test(p))return;
  Menu m=new Menu(p.getUniqueId());
  m.inv=Bukkit.createInventory(m,54,Colors.guiTitle(GuiTheme.title("Rangi Premium")));
  ProfileGuiStyle.fill(m.inv);
  PremiumTier current=PremiumBenefits.tier(p,ranks);
  var grant=ranks.snapshot().grants().get(p.getUniqueId());
  String until=grant!=null&&grant.expiresAt()!=null&&grant.active(System.currentTimeMillis())
    ?"do "+DATE.format(java.time.Instant.ofEpochMilli(grant.expiresAt())):current.paid()?"do końca edycji":"";
  put(m,4,GuiTheme.button(Material.NETHER_STAR,"&#FFE47A&lTWOJA RANGA",
    "&#BBC8D7Teraz: "+current.badge()+(until.isEmpty()?"":" &#687A8C("+until+")"),
    current.paid()?"&#89E5B0Twoje korzyści są poniżej (kliknij, aby użyć).":"&#A8B7C9Porównaj rangi i wybierz najlepszą dla siebie.",
    "&#A8B7C9Korzyści działają do końca rangi.",
    "&#A8B7C9Disco nick i zbroja zostają na swój czas."),null);

  // the four ranks side by side
  put(m,10,GuiTheme.button(icon(PremiumTier.NONE),"&#A8B7C9&lGRACZ",
    lines(PremiumDescriptions.playerLore(),current==PremiumTier.NONE?"&#89E5B0✔ Twoja obecna ranga.":"")),null);
  int[] slots={12,14,16};
  var tiers=PremiumTier.paidTiers();
  for(int i=0;i<tiers.size();i++){
   PremiumTier t=tiers.get(i);
   List<String> lore=new ArrayList<>(PremiumDescriptions.lore(t,true));
   lore.add(" ");
   lore.add(t==current?"&#89E5B0✔ Twoja obecna ranga.":t.ordinal()<current.ordinal()?"&#687A8CMasz wyższą rangę.":"&#D4AF37▶ Kliknij, aby kupić w ItemShopie.");
   ItemStack card=GuiTheme.button(icon(t),PremiumDescriptions.name(t),lore.toArray(String[]::new));
   if(t==current){var meta=card.getItemMeta();meta.setEnchantmentGlintOverride(true);card.setItemMeta(meta);}
   put(m,slots[i],card,()->{p.closeInventory();shop.accept(p,t);});
  }

  // what the current rank gives right now
  String need="&#FF727FWymaga rangi Premium (/premium).";
  put(m,28,GuiTheme.action(Material.TRIPWIRE_HOOK,"&#FFBB58Klucz Premium"+(current.paid()?" co "+current.keyLabel():""),
    current.paid()?"&#BBC8D7Darmowy klucz Premium co "+current.keyLabel()+".":need,
    "&#A8B7C9Premium 24 h • Plus 12 h • Pro 6 h.",
    current.paid()?"&#D4AF37▶ Kliknij, aby odebrać do /odbierz.":""),current.paid()?()->inbox.claimPremiumFor(p):null);
  put(m,29,GuiTheme.action(Material.EXPERIENCE_BOTTLE,"&#C78BFAKarnet "+PremiumTier.multiplier(current.passPercent()),
    "&#BBC8D7Punkty karnetu z gry: "+PremiumTier.multiplier(current.passPercent())+".",
    current.passIncluded()?"&#89E5B0Karnet Premium w zestawie (na czas rangi).":
      current.paid()?"&#BBC8D7Karnet Premium taniej o "+current.passDiscount()+"%.":"&#A8B7C9Premium ×1,5 • Plus ×2 • Pro ×2,3.",
    "&#D4AF37▶ Kliknij, aby otworzyć karnet."),()->{p.closeInventory();p.performCommand("karnet");});
  put(m,30,GuiTheme.action(Material.WRITABLE_BOOK,"&#89E5B0Zlecenia "+PremiumTier.multiplier(current.questPercent()),
    "&#BBC8D7Nagrody za zlecenia u każdego NPC: "+PremiumTier.multiplier(current.questPercent())+".",
    "&#A8B7C9Premium Plus ×1,5 • Premium Pro ×2.",
    "&#A8B7C9Zlecenia biorą farmer, kowal, drwal, górnik i inni."),null);
  put(m,31,GuiTheme.action(Material.CHEST,"&#FFE47ARynek • "+current.marketLimit()+" ofert",
    "&#BBC8D7Wystawiasz do "+current.marketLimit()+" ofert naraz.",
    "&#A8B7C9Gracz 4 • Premium 8 • Plus 16 • Pro 24.",
    "&#D4AF37▶ Kliknij, aby otworzyć rynek."),()->{p.closeInventory();p.performCommand("market");});
  put(m,32,GuiTheme.action(Material.RED_BED,"&#FF8FC7Domy • "+current.homes(),
    "&#BBC8D7Zapisane domy pod /ustawdom: "+current.homes()+".",
    "&#A8B7C9Gracz 1 • Premium 2 • Plus i Pro 3.",
    "&#D4AF37▶ Kliknij, aby wybrać dom."),()->{p.closeInventory();p.performCommand("dom");});
  put(m,33,GuiTheme.action(Material.LODESTONE,"&#70D6E8Działka",
    current.paid()?"&#BBC8D7Teren co najmniej "+current.plotSize()+"×"+current.plotSize()+", 2 serca i zaplecze wypraw 1/5.":need,
    "&#A8B7C9Premium i Plus 45×45 • Pro 50×50.",
    "&#A8B7C9Działa też na Twojej obecnej działce.",
    "&#D4AF37▶ Kliknij, aby otworzyć działkę."),()->{p.closeInventory();p.performCommand("dzialka");});
  put(m,34,GuiTheme.action(Material.GLOW_INK_SAC,"&#FFD166Kolor nicku i kosmetyki",
    current.nickColor()?"&#BBC8D7Kolor nicku zmienisz w /profil.":"&#A8B7C9Kolor nicku: każda ranga Premium albo ItemShop.",
    current.rankWings()?"&#E0B3FFSkrzydła Premium Pro czekają w /profil • kosmetyki.":"&#A8B7C9Premium Pro: unikalne skrzydła na czas rangi.",
    "&#D4AF37▶ Kliknij, aby otworzyć profil."),()->{p.closeInventory();p.performCommand("profil");});
  put(m,40,GuiTheme.action(Material.ENDER_CHEST,"&#FF6EC7Disco nick i zbroja",
    "&#BBC8D7Każdy zakup rangi dodaje Disco do /odbierz:",
    "&#A8B7C9Premium: nick 7 dni, zbroja 3 dni.",
    "&#A8B7C9Plus: nick 2 tygodnie, zbroja 7 dni.",
    "&#A8B7C9Pro: nick 4 tygodnie, zbroja 2 tygodnie.",
    "&#D4AF37▶ Kliknij, aby otworzyć /odbierz."),()->{p.closeInventory();p.performCommand("odbierz");});
  put(m,49,GuiTheme.action(Material.EMERALD,"&#89E5B0&lKUP RANGĘ W ITEMSHOPIE",
    "&#A8B7C9Na tydzień albo na całą edycję.",
    "&#A8B7C9Kod rabatowy: /kod <nazwa>.",
    "&#D4AF37▶ Kliknij, aby otworzyć sklep z rangami."),()->{p.closeInventory();shop.accept(p,current.paid()?current:PremiumTier.PREMIUM);});
  p.openInventory(m.inv);pl.lokos.core.gui.GuiSoundService.play(p,pl.lokos.core.gui.GuiSoundService.Cue.OPEN);
 }
 private static String[] lines(List<String> base,String extra){
  List<String> out=new ArrayList<>(base);
  if(extra!=null&&!extra.isEmpty()){out.add(" ");out.add(extra);}
  return out.toArray(String[]::new);
 }
 @EventHandler(priority=EventPriority.HIGHEST)public void click(InventoryClickEvent e){
  if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
  if(!(e.getWhoClicked() instanceof Player p)||!m.owner.equals(p.getUniqueId())||e.getClickedInventory()!=m.inv||!GuiInteractionPolicy.action(e.getRawSlot(),m.inv.getSize(),e.getClick(),e.getCursor()==null||e.getCursor().getType().isAir()))return;
  Runnable action=m.actions.get(e.getRawSlot());
  if(action==null)return;
  Bukkit.getScheduler().runTask(plugin,()->{if(!p.isOnline()||p.getOpenInventory().getTopInventory()!=m.inv||!allowed.test(p))return;action.run();});
 }
 @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
}
