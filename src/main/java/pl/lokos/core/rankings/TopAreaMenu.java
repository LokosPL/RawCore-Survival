package pl.lokos.core.rankings;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.*;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.*;
import java.util.*;
import java.util.function.Predicate;

/** Administrative item issuance and ordinary, protection-aware block placement. */
public final class TopAreaMenu implements Listener {
    private static final int[] SLOTS={10,11,12,13,14,15,16,19,20,21,22,23,24,25,30,32};
    private static final class Screen implements InventoryHolder {
        final UUID owner;String category;Inventory inventory;
        Screen(UUID owner){this.owner=owner;}
        public Inventory getInventory(){return inventory;}
    }
    private final JavaPlugin plugin;private final TopAreaService service;private final RankManager ranks;
    private final SpecialItemService items;private final Predicate<UUID> authenticated;
    private final Set<String> pending=new HashSet<>();
    public TopAreaMenu(JavaPlugin plugin,TopAreaService service,RankManager ranks,SpecialItemService items,Predicate<UUID> authenticated){
        this.plugin=plugin;this.service=service;this.ranks=ranks;this.items=items;this.authenticated=authenticated;
    }
    public boolean allowed(Player player){return player.isOnline()&&Bukkit.getPlayer(player.getUniqueId())==player&&authenticated.test(player.getUniqueId())&&CoreAccess.admin(player,ranks,"core.top.admin");}
    private boolean ready(){return service.ready().isDone()&&!service.ready().isCompletedExceptionally()&&items.ready().isDone()&&!items.ready().isCompletedExceptionally();}
    public void open(Player player){
        if(!allowed(player)){Messages.unknown(player);return;}
        if(!ready()){Messages.error(player,"Topki i podpisy przedmiotów nie są jeszcze gotowe.");return;}
        Screen screen=new Screen(player.getUniqueId());screen.inventory=Bukkit.createInventory(screen,54,Colors.guiTitle(GuiTheme.title("TOPKI • USTAWIANIE")));
        for(int i=0;i<TopAreaCatalog.TYPES.size();i++){
            String type=TopAreaCatalog.TYPES.get(i);
            screen.inventory.setItem(SLOTS[i],GuiTheme.button(Material.LODESTONE,"&#FFE47A"+TopAreaCatalog.label(type),
                    service.located(type)?"&aLokalizacja zapisana":"&7Brak lokalizacji",
                    "&eLPM / PPM: wybierz NPC #1, #2, #3 lub hologram.","&cShift + PPM: usuń zapisane podium.",
                    "&7Każde miejsce i hologram ustawiasz osobno.","&7Baza NPC to kolorowa poduszka."));
        }
        screen.inventory.setItem(45,GuiTheme.button(Material.BOOK,"&#89E5B0JAK USTAWIĆ TOPKĘ?",
                "&71. Wybierz kategorię i miejsce NPC.","&72. Postaw otrzymany blok w świecie.","&73. Hologram ustaw osobno różdżką (PPM).","&7Zostaw około 10 × 10 bloków i 8 bloków wysokości.","&7Zniszczenie bazy nie usuwa rankingu; użyj tego GUI."));
        screen.inventory.setItem(49,GuiTheme.button(Material.CLOCK,"&#89E5B0Odśwież wszystkie topki"));
        screen.inventory.setItem(53,GuiTheme.button(Material.BARRIER,"&cZamknij"));player.openInventory(screen.inventory);
    }
    private void parts(Player player,String type){
        Screen screen=new Screen(player.getUniqueId());screen.category=type;
        screen.inventory=Bukkit.createInventory(screen,36,Colors.guiTitle("Topka • "+TopAreaCatalog.label(type)));
        for(int part=0;part<=3;part++){
            int slot=part==0?16:8+part*2;
            screen.inventory.setItem(slot,GuiTheme.button(part==0?Material.BLAZE_ROD:Material.PLAYER_HEAD,"&#FFE47A"+(part==0?"Ustaw hologram":"Ustaw NPC #"+part),
                    service.locatedPart(type,part)?"&aPozycja zapisana":"&7Pozycja nieustawiona",
                    part==0?"&7Odbierz różdżkę i kliknij blok PPM.":"&7Odbierz blok i postaw go w wybranym miejscu.",
                    "&7NPC nie dodaje hologramu.","&cShift + PPM: usuń tylko ten element."));
        }
        screen.inventory.setItem(31,GuiTheme.button(Material.ARROW,"&aWróć"));player.openInventory(screen.inventory);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Screen screen))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)||!screen.owner.equals(player.getUniqueId())||!allowed(player))return;
        if(!GuiInteractionPolicy.actionWithShift(event.getRawSlot(),screen.inventory.getSize(),event.getClick(),event.getCursor()==null||event.getCursor().getType().isAir()))return;
        int slot=event.getRawSlot();
        if(screen.category!=null){
            int part=slot==10?1:slot==12?2:slot==14?3:slot==16?0:-1;
            boolean removePart=event.getClick()==ClickType.SHIFT_RIGHT;
            if(event.isShiftClick()&&!removePart)return;
            main(()->{
                if(!allowed(player)||player.getOpenInventory().getTopInventory()!=screen.inventory||!ready())return;
                if(slot==31){open(player);return;}if(part<0)return;
                String key=TopAreaState.key(screen.category,part);
                if(removePart){
                    if(!pending.add(key))return;
                    service.removePart(screen.category,part).whenComplete((v,error)->main(()->{pending.remove(key);if(error!=null)Messages.error(player,"Nie usunięto elementu topki.");else if(allowed(player)&&player.getOpenInventory().getTopInventory()==screen.inventory)parts(player,screen.category);}));
                }else{
                    if(player.getInventory().firstEmpty()<0){Messages.error(player,"Zwolnij miejsce w ekwipunku.");return;}
                    player.getInventory().addItem(items.topAreaBlock(screen.category,part));
                    Messages.success(player,part==0?"Otrzymano różdżkę hologramu. Kliknij wybrany blok PPM.":"Otrzymano blok NPC #"+part+". Postaw go w wybranym miejscu.");
                }
            });return;
        }
        String selected=null;
        for(int i=0;i<SLOTS.length;i++)if(slot==SLOTS[i])selected=TopAreaCatalog.TYPES.get(i);
        final String type=selected;boolean remove=event.getClick()==ClickType.SHIFT_RIGHT;
        if(event.isShiftClick()&&!remove)return;
        main(()->{
            if(!allowed(player)||player.getOpenInventory().getTopInventory()!=screen.inventory||!ready())return;
            if(slot==53){player.closeInventory();return;}
            if(slot==49){service.refresh();Messages.success(player,"Zlecono odświeżenie topek.");return;}
            if(type==null)return;
            if(remove){
                if(!pending.add(type)){Messages.info(player,"Trwa już zapis tej topki.");return;}
                service.remove(type).whenComplete((v,error)->main(()->{
                    pending.remove(type);
                    if(!player.isOnline())return;
                    if(error!=null)Messages.error(player,"Nie usunięto podium. Sprawdź SQL.");
                    else{Messages.success(player,"Usunięto podium "+TopAreaCatalog.label(type)+". Bloki terenu pozostają.");if(allowed(player)&&player.getOpenInventory().getTopInventory()==screen.inventory)open(player);}
                }));return;
            }
            parts(player,type);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event){if(event.getView().getTopInventory().getHolder() instanceof Screen)event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void validate(BlockPlaceEvent event){
        if(!TopAreaBlock.marked(event.getItemInHand()))return;
        Player player=event.getPlayer();String type=items.topAreaType(event.getItemInHand());
        if(!allowed(player)||!ready()||type==null||pending.contains(type)|| !pl.lokos.core.helpers.PlayableWorlds.contains(event.getBlockPlaced().getWorld())
                ||event.getBlockPlaced().getY()+9>=event.getBlockPlaced().getWorld().getMaxHeight()){
            event.setCancelled(true);Messages.error(player,"Nie można teraz postawić tej topki. Sprawdź uprawnienia, miejsce i gotowość SQL.");
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent event){
        if(!event.canBuild()||!TopAreaBlock.marked(event.getItemInHand()))return;
        var target=items.topAreaTarget(event.getItemInHand());String type=target==null?null:target.type();Player player=event.getPlayer();
        if(type==null||!allowed(player))return;
        // Observe the final protection decision. Never uncancel placement or remove terrain.
        Location base=event.getBlockPlaced().getLocation();Location anchor=base.clone().add(.5,event.getBlockPlaced().getType()==Material.WHITE_CARPET?.0625:1,.5);anchor.setYaw(player.getYaw());
        main(()->{
            if(event.isCancelled()||!event.canBuild()||!allowed(player)||!ready()
                    ||!base.getWorld().isChunkLoaded(base.getBlockX()>>4,base.getBlockZ()>>4)
                    ||base.getBlock().getType()!=Material.LODESTONE&&base.getBlock().getType()!=Material.WHITE_CARPET)return;
            if(!pending.add(type)){Messages.info(player,"Trwa już zapis tej topki; blok pozostaje zwykłą bazą.");return;}
            (target.part()<0?service.locate(type,anchor):service.locatePart(type,target.part(),anchor)).whenComplete((v,error)->main(()->{
                pending.remove(type);
                if(!player.isOnline())return;
                if(error!=null)Messages.error(player,"Nie zapisano topki. Blok pozostaje zwykłą bazą; pobierz nowy z /topki gui i spróbuj ponownie.");
                else Messages.success(player,"Zapisano topkę "+TopAreaCatalog.label(type)+". Podium pojawi się po odświeżeniu.");
            }));
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void hologram(org.bukkit.event.player.PlayerInteractEvent event){
        if(!TopAreaBlock.marked(event.getItem()))return;
        var target=items.topAreaTarget(event.getItem());if(target==null||target.part()!=0)return;
        event.setCancelled(true);
        if(event.getHand()!=EquipmentSlot.HAND||!event.getAction().isRightClick()||event.getClickedBlock()==null)return;
        Player player=event.getPlayer();if(!allowed(player)||!ready())return;
        var hit=player.rayTraceBlocks(6);
        Location at=hit!=null&&event.getClickedBlock().equals(hit.getHitBlock())?hit.getHitPosition().toLocation(player.getWorld()):
                event.getClickedBlock().getLocation().add(.5,1,.5);
        at.add(0,.02,0);at.setYaw(player.getYaw());
        String key=TopAreaState.key(target.type(),0);if(!pending.add(key))return;
        service.locatePart(target.type(),0,at).whenComplete((v,error)->main(()->{pending.remove(key);if(!player.isOnline())return;if(error!=null)Messages.error(player,"Nie zapisano hologramu; sprawdź miejsce i SQL.");else Messages.success(player,"Ustawiono hologram. Pozycje NPC nie zostały zmienione.");}));
    }
    private void main(Runnable task){if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,task);}
}
