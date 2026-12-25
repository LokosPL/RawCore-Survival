package pl.lokos.core.pass;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.crates.CrateType;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.market.MarketItemCodec;
import pl.lokos.core.rewards.KeyInbox;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Virtual withdraw-only 54-slot chest. Every click is cancelled and turned
 * into a fresh server-side SQL claim; GUI snapshots never mint items.
 */
import static pl.lokos.core.helpers.LoreColors.*;

public final class RewardsInboxMenu implements Listener {
    private static final int PAGE_SIZE=45;
    private final JavaPlugin plugin;
    private pl.lokos.core.daily.DailyRewardService dailyRewards;
    public void setDailyRewards(pl.lokos.core.daily.DailyRewardService daily){dailyRewards=Objects.requireNonNull(daily);}
    /** Disco nick / Disco armor time bought with a Premium rank (RankPerks); claiming refreshes the cosmetics. */
    private pl.lokos.core.premium.RankPerks rankPerks;
    private java.util.function.Consumer<Player> cosmeticsRefresh=player->{};
    private final Set<UUID> claimingPerks=new HashSet<>();
    /** When set, rank cosmetics come out as vouchers (sellable, giftable) instead of being switched on at once. */
    private pl.lokos.core.vouchers.VoucherService vouchers;
    public void setVouchers(pl.lokos.core.vouchers.VoucherService service){vouchers=service;}
    public void setRankPerks(pl.lokos.core.premium.RankPerks perks,java.util.function.Consumer<Player> refresh){
        rankPerks=Objects.requireNonNull(perks);cosmeticsRefresh=Objects.requireNonNull(refresh);
    }
    private java.util.function.Consumer<Player> ghasts;
    public void setGhasts(java.util.function.Consumer<Player> open){ghasts=java.util.Objects.requireNonNull(open);}
    /** /odbierz ghast: the Ghast bag manager (bags themselves are listed in the book). */
    public void openGhasts(Player player){if(ghasts!=null&&allowed(player))ghasts.accept(player);else open(player,0);}
    private java.util.function.Function<Player,CompletableFuture<Void>> preparation=p->CompletableFuture.completedFuture(null);
    public void setPreparation(java.util.function.Function<Player,CompletableFuture<Void>> prepare){preparation=Objects.requireNonNull(prepare);}
    private final KeyInbox keys;
    private final BattlePassService pass;
    private final java.util.function.Predicate<Player> access;

    private record Entry(CrateType key,UUID delivery,boolean held,String label) {
        Entry(CrateType key,UUID delivery,boolean held){this(key,delivery,held,"");}
    }
    private static final class View implements InventoryHolder {
        final UUID player;
        final int page;boolean more;
        final Map<Integer,Entry> actions=new HashMap<>();
        final Map<Integer,UUID> dailyCash=new HashMap<>();
        final Map<Integer,pl.lokos.core.premium.RankPerks.Perk> perks=new HashMap<>();
        Inventory inventory;
        View(UUID player,int page){this.player=player;this.page=page;}
        @Override public Inventory getInventory(){return inventory;}
    }
    public RewardsInboxMenu(JavaPlugin plugin,KeyInbox keys,BattlePassService pass){
        this(plugin,keys,pass,pass::allowed);
    }
    /** Generic reward storage must not require owning or viewing the BattlePass. */
    public RewardsInboxMenu(JavaPlugin plugin,KeyInbox keys,BattlePassService pass,
                            java.util.function.Predicate<Player> access){
        this.plugin=Objects.requireNonNull(plugin);
        this.keys=Objects.requireNonNull(keys);
        this.pass=Objects.requireNonNull(pass);
        this.access=Objects.requireNonNull(access);
    }
    private boolean allowed(Player player){return player.isOnline()&&access.test(player);}
    private ItemStack icon(Material material,String name,String... lore){
        ItemStack stack=new ItemStack(material);
        ItemMeta meta=stack.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(pl.lokos.core.helpers.ProfileGuiStyle.itemName(name)));
        meta.lore(pl.lokos.core.helpers.GuiTheme.lore(lore));
        stack.setItemMeta(meta);
        return stack;
    }
    private record Load(Player player,Inventory previous,int page,GuiSoundService.Cue sound){}
    private final InboxLoadQueue<Load> loads=new InboxLoadQueue<>();
    private final Map<UUID,CompletableFuture<Void>> preparing=new HashMap<>();
    private final Map<UUID,Object> sessions=new HashMap<>();
    /** Show saved rewards immediately; slower legacy/Ghast preparation refreshes the same session. */
    public void open(Player player,int page){
        if(!allowed(player))return;
        UUID id=player.getUniqueId();Object session=new Object();sessions.put(id,session);
        View shell=new View(id,page);shell.inventory=Bukkit.createInventory(shell,54,Colors.guiTitle("MAGAZYN NAGRÓD"));
        shell.inventory.setItem(22,icon(Material.CLOCK,"&#FFE47AWczytywanie przesyłek…"));
        player.openInventory(shell.inventory);GuiSoundService.play(player,GuiSoundService.Cue.INBOX_OPEN);
        if(vouchers!=null)vouchers.claimPending(player,true);
        pass.notifyDeliveryProblems(player);
        render(player,page);
        CompletableFuture<Void> work=preparing.get(id);
        if(work==null){
            CompletableFuture<Void> bags;
            try{bags=Objects.requireNonNull(preparation.apply(player));}
            catch(RuntimeException failure){bags=CompletableFuture.failedFuture(failure);}
            work=CompletableFuture.allOf(keys.prepareInboxAsync(player),bags);preparing.put(id,work);
            CompletableFuture<Void> exact=work;
            work.whenComplete((v,error)->pass.main(()->preparing.remove(id,exact)));
        }
        work.whenComplete((v,error)->pass.main(()->{
            if(sessions.get(id)!=session||!allowed(player)||Bukkit.getPlayer(id)!=player
                    ||!(player.getOpenInventory().getTopInventory().getHolder() instanceof View view))return;
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,"Nie odświeżono wszystkich źródeł przesyłek "+id,error);
                Messages.error(player,"Część przesyłek jeszcze się wczytuje. Otwórz /odbierz ponownie za chwilę.");
            }
            loads.invalidate(id);render(player,view.page);
        }));
    }

    private void render(Player player,int page){
        render(player,page,null);
    }
    private void render(Player player,int requestedPage,GuiSoundService.Cue sound){
        if(!allowed(player))return;
        Inventory previous=player.getOpenInventory().getTopInventory();
        UUID id=player.getUniqueId();
        if(!loads.offer(id,new Load(player,previous,requestedPage,sound)))return;
        CompletableFuture<List<KeyInbox.Pending>> keyFuture=keys.pending(id);
        CompletableFuture<List<BattlePassRepository.Delivery>> itemFuture=pass.pendingItems(id);
        CompletableFuture<List<pl.lokos.core.daily.DailyRewardRepository.Cash>> dailyFuture=dailyRewards==null
                ?CompletableFuture.completedFuture(List.of()):dailyRewards.pendingCash(id);
        CompletableFuture<List<pl.lokos.core.premium.RankPerks.Perk>> perkFuture=rankPerks==null
                ?CompletableFuture.completedFuture(List.of()):rankPerks.pending(id);
        CompletableFuture.allOf(keyFuture,itemFuture,dailyFuture,perkFuture).whenComplete((ignored,error)->pass.main(()->{
            boolean reload=loads.needsReload(id);
            Load latest=loads.complete(id);
            if(latest==null||latest.player()!=player||!allowed(player)||Bukkit.getPlayer(id)!=player
                    ||player.getOpenInventory().getTopInventory()!=latest.previous())return;
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,"Nie odczytano magazynu nagród: "+id,error);
                Messages.error(player,"Nie udało się odczytać przesyłek. Spróbuj ponownie.");return;
            }
            if(reload){render(player,latest.page(),latest.sound());return;}
            // Already completed; joining cannot block the Paper main thread.
            display(player,latest.page(),keyFuture.join(),itemFuture.join(),dailyFuture.join(),perkFuture.join(),latest.sound());
        }));
    }
    private void display(Player player,int requestedPage,List<KeyInbox.Pending> pending,
                         List<BattlePassRepository.Delivery> deliveries,
                         List<pl.lokos.core.daily.DailyRewardRepository.Cash> daily,
                         List<pl.lokos.core.premium.RankPerks.Perk> perks,GuiSoundService.Cue sound){
        List<Object> entries=new ArrayList<>(pending.size()+deliveries.size()+perks.size());
        entries.addAll(perks);
        entries.addAll(pending);
        entries.addAll(daily);
        entries.addAll(deliveries);
        int maxPage=Math.max(0,(entries.size()-1)/PAGE_SIZE);
        int page=Math.clamp(requestedPage,0,maxPage);
        View view=new View(player.getUniqueId(),page);view.more=page<maxPage;
        Map<UUID,String> names=new HashMap<>();

        Inventory inv=Bukkit.createInventory(view,54,Colors.guiTitle(pl.lokos.core.helpers.ProfileGuiStyle.title("Do odebrania", (page+1)+"/"+(maxPage+1))));
        view.inventory=inv;
        pl.lokos.core.helpers.ProfileGuiStyle.fill(inv);
        int start=page*PAGE_SIZE;
        for(int slot=0;slot<PAGE_SIZE&&start+slot<entries.size();slot++){
            Object entry=entries.get(start+slot);
            if(entry instanceof pl.lokos.core.premium.RankPerks.Perk perk){
                boolean nick=perk.cosmetic().equals(pl.lokos.core.premium.RankPerks.DISCO_NICK);
                inv.setItem(slot,icon(nick?Material.NAME_TAG:Material.LEATHER_CHESTPLATE,
                        "&#FF6EC7&l"+perk.title().toUpperCase(java.util.Locale.ROOT),
                        M+"Dodatek do zakupionej rangi Premium",
                        " ",
                        T+"Wychodzi jako "+V+"voucher"+T+" do ekwipunku",
                        T+"Kliknij go prawym: czas doliczy się do "+V+(nick?"Disco nicku":"Disco zbroi"),
                        T+"Możesz go też sprzedać na "+V+"/rynek"+T+" lub podarować",
                        " ",
                        "&eKliknij, aby odebrać voucher."));
                view.perks.put(slot,perk);
            }else if(entry instanceof pl.lokos.core.daily.DailyRewardRepository.Cash cash){
                inv.setItem(slot,icon(Material.GOLD_NUGGET,"&#FFE47A&l"+pl.lokos.core.economy.EconomyManager.format(cash.cents())+" $",
                        M+"Codzienna nagroda, dzień "+cash.day(),
                        " ",
                        T+"Trafi prosto na Twoje konto",
                        T+"Nie zajmuje miejsca w ekwipunku",
                        " ",
                        "&eKliknij, aby dostać pieniądze."));
                view.dailyCash.put(slot,cash.id());
            }else if(entry instanceof KeyInbox.Pending key){
                int count=Math.min(64,key.amount());
                ItemStack stack=icon(Material.TRIPWIRE_HOOK,"&#FFE47A&lKLUCZ "+key.type().title().toUpperCase(java.util.Locale.ROOT),
                        M+"Z ItemShopu, eventów, karnetu lub nagród dziennych",
                        " ",
                        T+"Czeka na Ciebie: "+V+key.amount()+" szt.",
                        T+"Wyjmiesz teraz: "+V+count+" szt.",
                        M+"Reszta zostaje tutaj, nic nie przepada",
                        " ",
                        key.reserved()>0?B+"Poprzedni odbiór czeka na sprawdzenie.":
                                "&eKliknij, aby wyjąć klucze.");
                pl.lokos.core.items.CoreItemModels.apply(stack,"crate_key_"+key.type().id());
                stack.setAmount(count);
                inv.setItem(slot,stack);
                view.actions.put(slot,new Entry(key.type(),null,false));
            }else if(entry instanceof BattlePassRepository.Delivery item){
                try{
                    ItemStack preview;
                    try{preview=pass.decodeDelivery(item);}
                    catch(pl.lokos.core.rewards.InvalidRewardPayload bad){
                        if(item.state()==0){
                            inv.setItem(slot,icon(Material.BARRIER,"&#FF727FBłędna przesyłka",M+"Tej przesyłki nie można teraz odebrać"," ",T+"Przedmiot: "+V+item.displayLabel(),T+"Zgłosimy ją administracji",M+"Numer: "+item.id()));
                            pass.quarantineDelivery(player,item,bad,()->{if(allowed(player)&&player.getOpenInventory().getTopInventory().getHolder()==view)render(player,page);});
                        }else{
                            inv.setItem(slot,icon(Material.BARRIER,"&#FF727FPrzesyłka do sprawdzenia",M+"Ostatni odbiór został przerwany"," ",T+"Przedmiot: "+V+item.displayLabel(),T+"Podaj administracji numer: "+V+item.id()));
                            view.actions.put(slot,new Entry(null,item.id(),true,item.displayLabel()));
                        }
                        continue;
                    }
                    pass.confirmHeldBag(player,item,preview,()->{if(allowed(player)&&player.getOpenInventory().getTopInventory().getHolder()==view)render(player,page);});
                    String itemName=pl.lokos.core.rewards.RewardNames.of(preview);
                    if(item.label().isBlank()&&item.state()==0)names.put(item.id(),itemName);
                    var meta=preview.getItemMeta();
                    List<net.kyori.adventure.text.Component> lore=new ArrayList<>();
                    if(meta.hasLore()&&meta.lore()!=null)lore.addAll(meta.lore());
                    // GUI preview is not an issued item. Never expose genuine Core
                    // HMAC/PDC special-item signatures in a cosmetic inventory.
                    meta.getPersistentDataContainer().remove(new NamespacedKey("core","special_item"));
                    meta.getPersistentDataContainer().remove(new NamespacedKey("core","special_signature"));
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastTokens.TOKEN);
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastTokens.SEAL);
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastTokens.STACK);
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastBagItem.PET);
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastBagItem.OWNER);
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastBagItem.TOKEN);
                    meta.getPersistentDataContainer().remove(pl.lokos.core.ghast.GhastBagItem.SEAL);
                    lore.add(Colors.color(" "));
                    String track=item.track();
                    String[] about=track.equals("REFUND")?new String[]{"zwrot przedmiotów","Wracają do Ciebie za darmo"}:
                            track.equals("DAILY")?new String[]{"codzienne nagrody, dzień "+item.level(),"Nagroda z Twojego kalendarza"}:
                            track.equals("TIMBER")?new String[]{"Wędrowiec Tartaku","Już zapłacone"}:
                            track.equals("ADMIN")?new String[]{"administracja","Przesyłka od administracji"}:
                            track.equals("GHAST")?new String[]{"System Ghastów","Sakiewka z Ghastem lub przedmiot opieki"}:
                            track.equals("QUEST")?new String[]{"mistrzostwo NPC 50/50","Twoje osobiste trofeum mistrza"}:
                            track.equals("GUIDE")?new String[]{"pamiątka sprzed aktualizacji","Zdobyta wcześniej pamiątka"}:
                            track.equals("EXCHANGE")?new String[]{"NPC Wymiana czasu","Już zapłacone"}:
                            track.equals("JOURNEY")?new String[]{"warsztat i wyprawy","Wytworzony przedmiot lub zwrot materiałów"}:
                            track.equals("LOST")||track.startsWith("LOST_")?new String[]{"Zaginione Skarby Spawna","Zabrane ze wspólnej skrzyni na spawnie"}:
                            new String[]{"karnet, poziom "+item.level(),track.equals("PREMIUM")?"Ścieżka Premium":"Ścieżka darmowa"};
                    lore.add(Colors.color(T+"Źródło: "+V+about[0]));
                    lore.add(Colors.color(M+about[1]));
                    lore.add(Colors.color(" "));
                    lore.add(Colors.color(item.state()==1
                            ?B+"Odbiór czeka na sprawdzenie przez administrację."
                            :"&eKliknij, aby przenieść do ekwipunku."));
                    pl.lokos.core.helpers.GuiLore.dress(meta,lore);
                    preview.setItemMeta(meta);
                    inv.setItem(slot,preview);
                    view.actions.put(slot,new Entry(null,item.id(),item.state()==1,itemName));
                }catch(RuntimeException bad){
                    inv.setItem(slot,icon(Material.BARRIER,"&#FF727FNie można pokazać przesyłki",
                            M+"Przesyłka jest bezpieczna"," ",T+"Przedmiot: "+V+item.displayLabel(),T+"Podaj administracji numer: "+V+item.id()));
                    plugin.getLogger().log(Level.WARNING,"Nie wyświetlono przedmiotu magazynu "+item.id()+"; nie usuwam danych.",bad);
                }
            }
        }
        // No buttons: only the rewards. Arrows appear only when there is more than one page.
        if(entries.isEmpty())
            inv.setItem(22,icon(Material.BARRIER,"&#FF727FBrak przedmiotów do odebrania",
                    M+"Nagrody z karnetu, ItemShopu i eventów"," ",T+"Gdy coś zdobędziesz, pojawi się tutaj"));
        if(page>0)inv.setItem(48,icon(Material.ARROW,"&#FFE47A← Strona "+page+" z "+(maxPage+1)));
        if(page<maxPage)inv.setItem(50,icon(Material.ARROW,"&#FFE47AStrona "+(page+2)+" z "+(maxPage+1)+" →"));
        if(!names.isEmpty())pass.rememberDeliveryNames(player,names);
        player.openInventory(inv);
        if(sound!=null)GuiSoundService.play(player,sound);
    }
    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof View view))return;
        event.setCancelled(true); // Also cancels shift/hotbar transfers from the player inventory.
        if(!(event.getWhoClicked() instanceof Player player)
                ||!view.player.equals(player.getUniqueId())||!allowed(player))return;
        if(!GuiInteractionPolicy.action(event.getRawSlot(),54,event.getClick(),
                event.getCursor()==null||event.getCursor().getType().isAir()))return;
        int slot=event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!allowed(player)
                    ||player.getOpenInventory().getTopInventory().getHolder()!=view)return;
            if(slot==48&&view.page>0){
                render(player,view.page-1,GuiSoundService.Cue.PASS_PAGE);return;
            }
            if(slot==50&&view.more){
                render(player,view.page+1,GuiSoundService.Cue.PASS_PAGE);return;
            }
            Entry action=view.actions.get(slot);
            UUID cash=view.dailyCash.get(slot);
            var perk=view.perks.get(slot);
            if(perk!=null&&rankPerks!=null&&vouchers!=null){
                if(player.getInventory().firstEmpty()<0){
                    GuiSoundService.play(player,GuiSoundService.Cue.DENIED);
                    Messages.error(player,"Zrób miejsce w ekwipunku: przesyłka wychodzi jako voucher.");return;
                }
                if(!claimingPerks.add(player.getUniqueId()))return;
                rankPerks.claimVoucher(player.getUniqueId(),perk.id()).whenComplete((key,failure)->pass.main(()->{
                    claimingPerks.remove(player.getUniqueId());
                    if(failure!=null){
                        Throwable cause=failure;while(cause.getCause()!=null&&cause.getCause()!=cause)cause=cause.getCause();
                        if(player.isOnline()){
                            GuiSoundService.play(player,GuiSoundService.Cue.DENIED);
                            Messages.error(player,cause instanceof IllegalArgumentException&&cause.getMessage()!=null?cause.getMessage():"Nie udało się wydać vouchera. Spróbuj ponownie.");
                        }
                        return;
                    }
                    ItemStack voucher=vouchers.items().create(perk.id(),pl.lokos.core.vouchers.VoucherKind.COSMETIC,0,key);
                    if(!player.isOnline()||!player.getInventory().addItem(voucher).isEmpty()){
                        // The voucher row already exists: it waits in /voucher odbierz, nothing is lost.
                        vouchers.repository().addPending(perk.id(),player.getUniqueId());
                        if(player.isOnline())Messages.info(player,"Ekwipunek pełny. Voucher odbierzesz komendą /voucher odbierz.");
                    }else{
                        GuiSoundService.play(player,GuiSoundService.Cue.INBOX_TAKE);
                        Messages.success(player,"Otrzymano voucher: "+perk.title()+". Kliknij go prawym, aby aktywować, albo sprzedaj na /rynek.");
                    }
                    if(allowed(player)&&player.getOpenInventory().getTopInventory().getHolder()==view)render(player,view.page);
                }));
                return;
            }
            if(perk!=null&&rankPerks!=null){
                if(!claimingPerks.add(player.getUniqueId()))return;
                rankPerks.claim(player.getUniqueId(),perk.id()).whenComplete((expires,failure)->pass.main(()->{
                    claimingPerks.remove(player.getUniqueId());
                    if(!player.isOnline())return;
                    if(failure!=null){
                        Throwable cause=failure;while(cause.getCause()!=null&&cause.getCause()!=cause)cause=cause.getCause();
                        GuiSoundService.play(player,GuiSoundService.Cue.DENIED);
                        Messages.error(player,cause instanceof IllegalArgumentException&&cause.getMessage()!=null?cause.getMessage():"Nie udało się aktywować przesyłki. Spróbuj ponownie.");
                    }else{
                        GuiSoundService.play(player,GuiSoundService.Cue.INBOX_TAKE);
                        Messages.success(player,"Aktywowano: "+perk.title()+(expires==null?" (masz go na stałe).":
                                ". Działa do "+java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                                        .withZone(java.time.ZoneId.of("Europe/Warsaw")).format(java.time.Instant.ofEpochMilli(expires))+". Załóż w /profil."));
                        cosmeticsRefresh.accept(player);
                    }
                    if(allowed(player)&&player.getOpenInventory().getTopInventory().getHolder()==view)render(player,view.page);
                }));
                return;
            }
            if(cash!=null&&dailyRewards!=null){
                dailyRewards.takeCash(player,cash,()->{
                    if(allowed(player)&&player.getOpenInventory().getTopInventory().getHolder()==view)render(player,view.page);
                });
                return;
            }
            if(action==null)return;
            if(action.held()){
                GuiSoundService.play(player,GuiSoundService.Cue.DENIED);
                Messages.error(player,"Wydanie przedmiotu „"+action.label()+"” jest niepewne. Sprawdź ekwipunek i skontaktuj się z administracją. ID: "+action.delivery());return;
            }
            Runnable refresh=()->{
                if(player.isOnline()&&player.getOpenInventory().getTopInventory().getHolder()==view)
                    render(player,view.page);
            };
            if(action.key()!=null)
                keys.deliver(player,action.key(),()->{
                    GuiSoundService.play(player,GuiSoundService.Cue.INBOX_TAKE);
                    refresh.run();
                });
            else pass.takeDelivery(player,action.delivery(),refresh);
        });
    }

    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event){sessions.remove(event.getPlayer().getUniqueId());}
    @EventHandler public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof View)event.setCancelled(true);
    }
}
