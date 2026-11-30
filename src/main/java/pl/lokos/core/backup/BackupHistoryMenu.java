package pl.lokos.core.backup;

import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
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
import pl.lokos.core.security.GuiInteractionPolicy;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;

/**
 * Read-only preview and explicit staff-initiated, player-approved rollback.
 */
public final class BackupHistoryMenu implements Listener {
    private static final DateTimeFormatter FORMAT=DateTimeFormatter
            .ofPattern("dd.MM.yyyy HH:mm:ss").withZone(ZoneId.of("Europe/Warsaw"));
    private static final int PAGE_SIZE=45;

    private static final class Holder implements InventoryHolder {
        final UUID viewer,target;
        final String targetName;
        final int page;
        final List<DeathRecordRepository.Summary> records;
        final boolean details;
        final UUID selectedDeath;
        Inventory inventory;boolean loading,restoreAllowed=true;

        Holder(UUID viewer,UUID target,String targetName,int page,
               List<DeathRecordRepository.Summary> records){
            this(viewer,target,targetName,page,records,false,null);
        }

        Holder(UUID viewer,UUID target,String targetName,int page,
               List<DeathRecordRepository.Summary> records,
               boolean details,UUID selectedDeath){
            this.selectedDeath=selectedDeath;
            this.viewer=viewer;
            this.target=target;
            this.targetName=targetName;
            this.page=page;
            this.records=List.copyOf(records);
            this.details=details;
        }

        @Override public Inventory getInventory(){return inventory;}
    }

    private final JavaPlugin plugin;
    private final DeathRecordRepository repo;
    private final RankManager ranks;
    private BackupRestoreService restorer;
    private DeathRemainsClaimRepository remainsClaims;
    public void setRemainsClaims(DeathRemainsClaimRepository repository){
        remainsClaims=Objects.requireNonNull(repository);
    }

    public void setRestorer(BackupRestoreService restorer){
        this.restorer=Objects.requireNonNull(restorer);
    }
    public BackupHistoryMenu(JavaPlugin plugin,DeathRecordRepository repo,RankManager ranks){
        this.plugin=Objects.requireNonNull(plugin);
        this.repo=Objects.requireNonNull(repo);
        this.ranks=Objects.requireNonNull(ranks);
    }

    public boolean allowed(Player player){
        return plugin.isEnabled()&&pl.lokos.core.security.CoreAccess.allowed(player,ranks,"core.backup.admin",true);
    }

    /** Operational visibility: restoration only works with genuine escrowed
     * deaths. This flag deliberately defaults OFF to preserve normal drops. */
    public void status(Player staff){
        if(!allowed(staff)){Messages.unknown(staff);return;}
        boolean enabled=pl.lokos.core.config.GeneralConfig.active().backupEscrowDropCapture();
        Messages.info(staff,"Backup Core: "+
                (enabled?"depozyt śmierci WŁĄCZONY":"historia zgonów — normalne dropy"));
        if(!enabled)Messages.info(staff,
                "Opcjonalny depozyt zamiast dropów: w Config.json ustaw "+
                "backupEscrowDropCapture: true i zrestartuj serwer. "+
                "UWAGA: od tej chwili zwykłe dropy z prawidłowo "+
                "zdeponowanych zgonów nie będą wypadały na ziemię.");
        Messages.info(staff,"Odtwarzanie wyłącznie po zgodzie gracza "+
                "z historią zwykłego zgonu lub depozytu. Obecny stan zapisujemy przed wymianą.");
        if(remainsClaims!=null)remainsClaims.unresolvedCount()
                .whenComplete((count,error)->onMain(()->{
                    if(!staff.isOnline()||!allowed(staff))return;
                    if(error!=null){
                        Messages.error(staff,"Nie odczytano rezerwacji główek w SQL.");
                    }else if(count>0){
                        Messages.error(staff,"UWAGA: "+count
                                +" depozytów główek w stanie REMAINS_RESERVED. "
                                +"Sprawdź zapis gracza, core_death_restore_audit "
                                +"oraz backup-escrow. Nie wydawaj ponownie automatycznie.");
                        remainsClaims.unresolvedClaims(5)
                                .whenComplete((pending,listError)->onMain(()->{
                                    if(!staff.isOnline()||!allowed(staff))return;
                                    if(listError!=null){
                                        Messages.error(staff,"Nie odczytano szczegółów "
                                                +"zablokowanych główek.");return;
                                    }
                                    for(var entry:pending)
                                        Messages.info(staff,"Główka do rozliczenia: zgon "
                                                +entry.death()+", właściciel "
                                                +entry.owner()+", rezerwacja "
                                                +FORMAT.format(Instant.ofEpochMilli(
                                                        entry.requestedAt())));
                                    if(count>pending.size())Messages.info(staff,
                                            "Pozostałe "+(count-pending.size())
                                            +" rezerwacji wymagają kontroli SQL.");
                                }));
                    }else Messages.info(staff,
                            "Główki: brak nierozliczonych rezerwacji odbioru.");
                }));
        repo.restoringCount().whenComplete((count,error)->onMain(()->{
            if(!staff.isOnline()||!allowed(staff))return;
            if(error!=null){
                Messages.error(staff,"Nie udało się odczytać stanu audytu backup.");
            }else if(count>0){
                Messages.error(staff,"BACKUP: "+count+" operacji RESTORING wymaga "+
                        "ręcznego sprawdzenia depozytu i logów. "+
                        "Nie uruchamiaj ich drugi raz.");
                repo.unresolvedRestores(5).whenComplete((entries,detailsError)->onMain(()->{
                    if(!staff.isOnline()||!allowed(staff))return;
                    if(detailsError!=null){
                        Messages.error(staff,"Nie udało się odczytać szczegółów audytu.");
                        return;
                    }
                    for(var entry:entries){
                        Messages.info(staff,"Do sprawdzenia: zgon "+entry.death()+
                                ", gracz "+entry.target()+", administrator "+entry.administrator()+
                                ", od "+FORMAT.format(Instant.ofEpochMilli(entry.requestedAt())));
                    }
                    if(count>entries.size())
                        Messages.info(staff,"Pozostałe operacje: "+(count-entries.size())+
                                ". Sprawdź dziennik SQL i pliki backup-escrow.");
                }));
            }else Messages.info(staff,"Backup: brak operacji do ręcznego rozliczenia.");
        }));
    }

    public void reconcile(Player staff,UUID death){if(allowed(staff)&&restorer!=null)restorer.reconcile(staff,death);}

    private void onMain(Runnable operation){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,operation);
    }

    public void open(Player player,String name){
        if(!allowed(player)){Messages.unknown(player);return;}
        if(name==null||!name.matches("[A-Za-z0-9_]{3,16}")){
            Messages.error(player,"Podaj nick gracza.");
            return;
        }
        repo.findRecentPlayer(name).whenComplete((id,error)->onMain(()->{
            if(!player.isOnline()||!allowed(player))return;
            if(error!=null){
                Messages.error(player,"Blad odczytu historii SQL.");
                return;
            }
            if(id==null){
                Messages.info(player,"Brak zapisanej historii smierci gracza "+name+".");
                return;
            }
            page(player,id,name,0);
        }));
    }

    private void page(Player player,UUID target,String name,int page){
        if(!player.isOnline()||!allowed(player))return;
        repo.latest(target,page).whenComplete((entries,error)->onMain(()->{
            if(!player.isOnline()||!allowed(player))return;
            if(error!=null){
                Messages.error(player,"Nie odczytano historii SQL.");
                return;
            }
            Holder holder=new Holder(player.getUniqueId(),target,name,page,entries);
            Inventory inv=Bukkit.createInventory(holder,54,
                    Colors.guiTitle(UiTextFormatter.inventoryTitle("Backup - "+name)));
            holder.inventory=inv;
            ProfileGuiStyle.fill(inv);

            for(int i=0;i<entries.size();i++){
                var record=entries.get(i);
                inv.setItem(i,GuiTheme.button(Material.SKELETON_SKULL,
                        "&#FFE47ASmierc - "+FORMAT.format(Instant.ofEpochMilli(record.occurredAt())),
                        "&#A8B7C9Powod: &#FAFAF7"+record.cause(),
                        "&#A8B7C9Napastnik: &#FAFAF7"+
                                (record.killerName()==null?"brak":record.killerName()),
                        "&#A8B7C9Swiat: &#FAFAF7"+record.worldName(),
                        "&#A8B7C9XYZ: &#FAFAF7"+record.x()+", "+record.y()+", "+record.z(),
                        "&#A8B7C9Zajęte sloty: &#FAFAF7"+record.itemSlots(),
                        
                        "&#A8B7C9Status: &#FAFAF7"+stateLabel(record.restoreState()),
                        "&#FFE47A» Kliknij, aby zobaczyć ekwipunek."));
            }

            if(page>0)
                inv.setItem(45,GuiTheme.action(Material.ARROW,"&#FFE47A<- Poprzednia"));
            if(entries.size()==PAGE_SIZE)
                inv.setItem(53,GuiTheme.action(Material.ARROW,"&#FFE47ANastepna ->"));
            inv.setItem(49,GuiTheme.button(Material.BOOK,
                    "&#D4AF37&lHISTORIA ŚMIERCI",
                    "&#B9C5D2Gracz: &#FAFAF7"+name,
                    "&#B9C5D2Strona: &#FAFAF7"+(page+1),
                    "&7Normalne dropy&8: &eprzywrócenie po zgodzie.",
                    "&#89E5B0Depozyt: przywrócenie za zgodą gracza.",
                    pl.lokos.core.config.GeneralConfig.active().backupEscrowDropCapture()?
                            "&#89E5B0Przechwytywanie zgonów: aktywne":
                            "&7Zwykłe zgony&8: &eprzywrócenie po zgodzie (/backup status)."));
            player.openInventory(inv);
        }));
    }

    /** Read-only preview of original ItemStack data, including armor/offhand. */
    private void inspect(Player player,Holder previous,DeathRecordRepository.Summary death){
        if(previous.loading)return;
        previous.loading=true;
        repo.inventory(death.id(),previous.target).whenComplete((bytes,error)->onMain(()->{
            previous.loading=false;
            if(!player.isOnline()||!allowed(player)||player.getOpenInventory().getTopInventory()!=previous.inventory)return;
            if(error!=null||bytes==null){
                Messages.error(player,"Nie mozna odczytac ekwipunku z SQL.");
                return;
            }
            final DeathInventoryCodec.View snapshot;
            try{
                snapshot=DeathInventoryCodec.preview(bytes);
            }catch(Exception invalid){
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "BACKUP: nie można wyświetlić zapisu "+death.id()+"; dane pozostają w SQL.",invalid);
                Messages.error(player,"Ten zapis jest niekompletny lub ma nieobsługiwany format. ID: "+death.id()+". Szczegóły zapisano w logu; kopia pozostaje w SQL.");
                return;
            }

            Holder holder=new Holder(player.getUniqueId(),previous.target,
                    previous.targetName,previous.page,previous.records,true,death.id());
            Inventory inv=Bukkit.createInventory(holder,54,
                    Colors.guiTitle(UiTextFormatter.inventoryTitle("Backup - Ekwipunek")));
            holder.inventory=inv;holder.restoreAllowed=snapshot.unreadableSlots().isEmpty();
            ProfileGuiStyle.fill(inv);

            int slot=0;
            for(List<org.bukkit.inventory.ItemStack> section:snapshot.sections()){
                for(org.bukkit.inventory.ItemStack item:section){
                    if(slot>=45)break;
                    if(snapshot.unreadableSlots().contains(slot))inv.setItem(slot,GuiTheme.button(Material.BARRIER,
                            "&#FF8888Nieodczytany przedmiot • slot "+(slot+1),"&7Oryginalny zapis jest bezpieczny w SQL.","&7Przywracanie tej kopii jest zablokowane."));
                    else if(item!=null)inv.setItem(slot,item.clone());
                    slot++;
                }
            }
            inv.setItem(46,GuiTheme.button(Material.BOOK,
                    "&#D4AF37&lEKWIPUNEK Z CHWILI ŚMIERCI",
                    "&#B9C5D2Data: &#FAFAF7"+
                            FORMAT.format(Instant.ofEpochMilli(death.occurredAt())),
                    "&#B9C5D2Zajęte sloty: &#FAFAF7"+death.itemSlots(),
                    "&#B9C5D2Zbroja: &#FAFAF7sloty 37–40",
                    "&#B9C5D2Druga ręka: &#FAFAF7slot 41",
                    "&#B9C5D2Wybrany hotbar: &#FAFAF7"+(snapshot.selectedHotbarSlot()+1),
                    "&#78889APodgląd nie wydaje przedmiotów."));
            inv.setItem(49,GuiTheme.action(Material.ARROW,
                    "&#FFE47A← Wróć do historii"));
            if(!holder.restoreAllowed)plugin.getLogger().log(java.util.logging.Level.WARNING,"BACKUP preview "+death.id()+": nieodczytane sloty "+snapshot.unreadableSlots()+". Przywracanie zablokowane, SQL bez zmian.",snapshot.firstFailure());
            inv.setItem(50,GuiTheme.button(
                    holder.restoreAllowed&&Set.of("ESCROWED","READ_ONLY").contains(death.restoreState())&&restorer!=null?
                            Material.LIME_CONCRETE:Material.BARRIER,
                    holder.restoreAllowed&&Set.of("ESCROWED","READ_ONLY").contains(death.restoreState())&&restorer!=null?
                            "&#89E5B0&lPOPROŚ O PRZYWRÓCENIE":
                            "&#FF8888&lTYLKO PODGLĄD",
                    Set.of("ESCROWED","READ_ONLY").contains(death.restoreState())?
                            "&#FF8888Gracz musi zatwierdzić USUNIĘCIE obecnego ekwipunku.":
                            "&#B9C5D2Przedmioty z tego zgonu mogły już wypaść.",
                    "&7Zapis można przywrócić raz po zgodzie gracza.",
                    "&7 » &aKliknij, aby poprosić o przywrócenie!"));
            inv.setItem(51,GuiTheme.button(Material.ENDER_PEARL,
                    "&#58B8FF&lPRZENIEŚ W POBLIŻE ZGONU",
                    "&#B9C5D2Znajdź bezpieczne miejsce przy współrzędnych.",
                    "&#FFE47AKliknij, aby przenieść administratora."));
            player.openInventory(inv);
        }));
    }

    private static String stateLabel(String raw){
        return switch(raw){
            case "ESCROWED" -> "Depozyt gotowy";
            case "READ_ONLY" -> "Historia gotowa do przywrócenia";
            case "RESTORING" -> "Przywracanie wymaga kontroli";
            case "RESTORED" -> "Już przywrócono";
            default -> "Archiwum (bez wydawania)";
        };
    }

    /** Staff-only safe teleport near the historical death, never into lava/cave. */
    private void teleportNearDeath(Player staff,DeathRecordRepository.Summary death){
        World world=Bukkit.getWorld(death.world());
        if(world==null){
            Messages.error(staff,"Świat z tego zgonu nie jest już dostępny.");return;
        }
        int x=death.x(),z=death.z();
        world.getChunkAtAsync(x>>4,z>>4).whenComplete((chunk,error)->onMain(()->{
            if(!staff.isOnline()||!allowed(staff))return;
            if(error!=null||chunk==null){
                Messages.error(staff,"Nie udało się przygotować terenu.");return;
            }
            WorldBorder border=world.getWorldBorder();
            for(int r=0;r<=4;r++)for(int dx=-r;dx<=r;dx++)
                for(int dz=-r;dz<=r;dz++){
                    if(r>0&&Math.max(Math.abs(dx),Math.abs(dz))!=r)continue;
                    int xx=x+dx,zz=z+dz;
                    if(!world.isChunkLoaded(xx>>4,zz>>4))continue;
                    int floor=world.getHighestBlockYAt(xx,zz,HeightMap.MOTION_BLOCKING_NO_LEAVES);
                    if(floor<=world.getMinHeight()||floor+3>=world.getMaxHeight())continue;
                    var block=world.getBlockAt(xx,floor,zz);
                    String kind=block.getType().name();
                    if(!block.getType().isSolid()||kind.contains("LAVA")||
                            kind.contains("MAGMA")||kind.contains("CACTUS")||
                            kind.contains("CAMPFIRE")||kind.contains("FIRE")||
                            kind.endsWith("_LEAVES"))continue;
                    if(!world.getBlockAt(xx,floor+1,zz).isEmpty()||
                            !world.getBlockAt(xx,floor+2,zz).isEmpty())continue;
                    Location safe=new Location(world,xx+0.5,floor+1,zz+0.5,
                            staff.getLocation().getYaw(),staff.getLocation().getPitch());
                    if(!border.isInside(safe))continue;
                    staff.teleportAsync(safe).whenComplete((done,failed)->onMain(()->{
                        if(failed!=null||!Boolean.TRUE.equals(done))
                            Messages.error(staff,"Nie udało się wykonać teleportacji.");
                        else Messages.success(staff,
                                "Przeniesiono bezpiecznie w pobliże miejsca śmierci.");
                    }));
                    return;
                }
            Messages.error(staff,"Brak bezpiecznej pozycji w pobliżu śmierci.");
        }));
    }

    @EventHandler
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Holder h))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player player)
                ||!player.getUniqueId().equals(h.viewer)||!allowed(player))return;

        if(event.getClickedInventory()!=h.inventory||
                !GuiInteractionPolicy.action(event.getRawSlot(),
                        h.inventory.getSize(),event.getClick(),
                        event.getCursor()==null||event.getCursor().getType().isAir()))
            return;
        int slot=event.getRawSlot();
        if(h.details){
            if(slot==49){page(player,h.target,h.targetName,h.page);return;}
            DeathRecordRepository.Summary selected=h.records.stream()
                    .filter(entry->entry.id().equals(h.selectedDeath))
                    .findFirst().orElse(null);
            if(selected==null)return;
            if(slot==50&&restorer!=null&&h.restoreAllowed)restorer.request(player,h.target,selected);
            if(slot==51)teleportNearDeath(player,selected);
            return;
        }
        if(slot>=0&&slot<h.records.size()){
            inspect(player,h,h.records.get(slot));
            return;
        }
        if(slot==45&&h.page>0)
            page(player,h.target,h.targetName,h.page-1);
        else if(slot==53&&h.records.size()==PAGE_SIZE)
            page(player,h.target,h.targetName,h.page+1);
    }

    @EventHandler
    public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Holder)
            event.setCancelled(true);
    }
}
