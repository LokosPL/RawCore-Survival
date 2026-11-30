package pl.lokos.core.backup;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.*;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import java.util.logging.Level;

/** Audited administrative rollback of normal deaths and escrow, with renewed consent on recovery. */
public final class BackupRestoreService implements Listener {
    private final JavaPlugin plugin;
    private final DeathRecordRepository repo;
    private final DeathEscrowReceipt escrow;
    private final Predicate<Player> staffAuthorized;
    private final DeathRestoreJournal journal;
    private Predicate<UUID> authenticated=id->false;
    private java.util.function.Consumer<UUID> deathReserved=ignored->{};
    /** Inform the optional death-head UI only AFTER the staff SQL lease
     * was committed; a denied lease must not hide an unconsumed head.
     */
    public void onDeathReserved(java.util.function.Consumer<UUID> callback){
        deathReserved=Objects.requireNonNull(callback);
    }
    private final Map<UUID,Confirm> pending=new HashMap<>();
    private static final class Confirm implements InventoryHolder {
        final UUID target,admin,death;
        final byte[] bytes;
        final boolean recovery,deposit;
        final long expires=System.currentTimeMillis()+90_000;
        Inventory inventory;
        boolean approved;
        Confirm(UUID target,UUID admin,UUID death,byte[] bytes,boolean recovery,boolean deposit){
            this.target=target;this.admin=admin;this.death=death;this.bytes=bytes.clone();
            this.recovery=recovery;this.deposit=deposit;
        }
        @Override public Inventory getInventory(){return inventory;}
    }
    public BackupRestoreService(JavaPlugin plugin,DeathRecordRepository repo,
                                DeathEscrowReceipt escrow,Predicate<Player> staffAuthorized)throws IOException{
        this.plugin=Objects.requireNonNull(plugin);this.repo=Objects.requireNonNull(repo);
        this.escrow=Objects.requireNonNull(escrow);this.staffAuthorized=Objects.requireNonNull(staffAuthorized);
        journal=new DeathRestoreJournal(plugin.getDataFolder().toPath());
    }
    public void setAuthenticated(Predicate<UUID> authenticated){this.authenticated=Objects.requireNonNull(authenticated);}
    private void main(Runnable r){if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,r);}
    private boolean available(Player p){return p!=null&&p.isOnline()&&!p.isDead()&&authenticated.test(p.getUniqueId());}
    public void request(Player staff,UUID target,DeathRecordRepository.Summary death){
        if(!staffAuthorized.test(staff)||!staff.isOnline())return;
        if(!Set.of("READ_ONLY","ESCROWED").contains(death.restoreState())){
            Messages.error(staff,"Zapis wykorzystano lub trwa jego rozliczanie. Użyj /backup rozlicz "+death.id()+".");return;
        }
        load(staff,target,death.id(),false,"ESCROWED".equals(death.restoreState()));
    }
    private void load(Player staff,UUID targetId,UUID death,boolean recovery,boolean deposit){
        Player target=Bukkit.getPlayer(targetId);
        Confirm previous=pending.get(targetId);
        if(previous!=null&&!previous.approved&&previous.expires<System.currentTimeMillis())pending.remove(targetId,previous);
        if(!available(target)||pending.containsKey(targetId)){
            Messages.error(staff,"Gracz musi być online, zalogowany, żywy i bez innej operacji backupu.");return;
        }
        repo.inventory(death,targetId).whenComplete((bytes,error)->main(()->{
            if(!available(target)||!staff.isOnline()||!staffAuthorized.test(staff))return;
            if(error!=null||bytes==null){Messages.error(staff,"Nie odczytano zapisu. Spróbuj ponownie po odzyskaniu SQL.");return;}
            if(deposit&&!recovery&&!escrow.matches(death,targetId,bytes)){
                Messages.error(staff,"Depozyt nie odpowiada lokalnemu potwierdzeniu.");return;
            }
            try{validate(bytes);}catch(IOException|RuntimeException invalid){
                plugin.getLogger().log(Level.WARNING,
                        "BACKUP: nie można odczytać snapshotu "+death+" gracza "+targetId+
                        " ("+bytes.length+" bajtów). Zapis pozostaje nienaruszony.",invalid);
                Messages.error(staff,"Nie można odczytać backupu ("+reason(invalid)+"). Pełny wpis w logu: BACKUP "+death+".");
                return;
            }
            if(pending.containsKey(targetId))return;
            Confirm h=new Confirm(targetId,staff.getUniqueId(),death,bytes,recovery,deposit);
            h.inventory=Bukkit.createInventory(h,27,Colors.guiTitle(GuiTheme.title("Backup • Zgoda na przywrócenie")));
            ProfileGuiStyle.fill(h.inventory);
            h.inventory.setItem(4,GuiTheme.button(Material.NETHER_STAR,"PRZYWRACANIE EKWIPUNKU",
                    "&7Administracja&8: &f"+staff.getName(),
                    "&7Zastąpimy twój obecny ekwipunek zapisem.","&7Obecne rzeczy zachowamy w kopii bezpieczeństwa.",
                    deposit?"&7Źródło&8: &eDepozyt śmierci.":"&7Źródło&8: &eZwykły zgon z wypadającymi przedmiotami.",
                    "&cAdministracja rozlicza odzyskane wcześniej dropy."));
            h.inventory.setItem(11,GuiTheme.button(Material.LIME_CONCRETE,"ZGADZAM SIĘ",
                    "&7 » &aKliknij, aby zastąpić ekwipunek backupem!"));
            h.inventory.setItem(15,GuiTheme.button(Material.RED_CONCRETE,"ANULUJ",
                    "&7 » &aKliknij, aby zachować obecne przedmioty!"));
            pending.put(targetId,h);
            try{target.openInventory(h.inventory);}
            catch(RuntimeException failure){
                pending.remove(targetId,h);plugin.getLogger().log(Level.WARNING,"Backup consent menu failed",failure);
                Messages.error(staff,"Nie otwarto menu zgody. Możesz ponowić prośbę.");return;
            }
            Messages.info(staff,"Gracz otrzymał prośbę o zgodę ważną przez 90 sekund.");
        }));
    }
    /** Short, staff-facing reason of a failed read: the deepest cause, so "sekcja 0 slot 5: …" shows up in chat. */
    static String reason(Throwable error){
        StringBuilder out=new StringBuilder();
        Throwable current=error;int depth=0;
        while(current!=null&&depth++<4){
            String message=current.getMessage();
            if(message!=null&&!message.isBlank()){
                if(!out.isEmpty())out.append(" ← ");
                out.append(message.length()>120?message.substring(0,120)+"…":message);
            }else if(out.isEmpty())out.append(current.getClass().getSimpleName());
            if(current.getCause()==current)break;
            current=current.getCause();
        }
        return out.toString();
    }
    /**
     * The extra-slots section sized to what this server's player inventory really has, so a backup made on another
     * Paper build still applies. A slot that would be cut off must be empty; otherwise nothing is restored.
     */
    static DeathInventoryCodec.View fitExtra(DeathInventoryCodec.View v,int length)throws IOException{
        List<ItemStack> extra=v.sections().get(2);
        if(extra.size()==length)return v;
        List<ItemStack> fitted=new ArrayList<>(Collections.nCopies(length,(ItemStack)null));
        for(int i=0;i<extra.size();i++){
            ItemStack item=extra.get(i);
            if(i<length)fitted.set(i,item);
            else if(item!=null&&!item.getType().isAir())
                throw new IOException("Dodatkowy slot "+i+" ma przedmiot, a ten serwer ma tylko "+length+" takich slotów");
        }
        return new DeathInventoryCodec.View(v.selectedHotbarSlot(),
                List.of(v.sections().get(0),v.sections().get(1),Collections.unmodifiableList(fitted)),
                v.unreadableSlots(),v.firstFailure());
    }
    private static DeathInventoryCodec.View validate(byte[] bytes)throws IOException{
        var v=DeathInventoryCodec.read(bytes);
        if(v.sections().size()!=3||v.sections().get(0).size()!=36||v.sections().get(1).size()!=4
                // Paper 26.x keeps more than the offhand in the extra slots (DeathInventoryCodec accepts up to 4),
                // so the old limit of 2 rejected every new death backup with "Invalid layout".
                ||v.sections().get(2).isEmpty()||v.sections().get(2).size()>4)
            throw new IOException("Invalid layout: sekcje "+v.sections().stream().map(List::size).toList());
        return v;
    }
    /** Applied proof settles SQL without granting again; uncertain writes require new player consent. */
    public void reconcile(Player staff,UUID death){
        if(!staffAuthorized.test(staff)||!staff.isOnline())return;
        repo.unresolved(death).whenComplete((locked,error)->main(()->{
            if(!staff.isOnline()||!staffAuthorized.test(staff))return;
            if(error!=null||locked==null){Messages.error(staff,"Brak nierozliczonej operacji lub SQL jest niedostępny.");return;}
            try{
                var e=journal.read(death);
                if(e!=null&&!e.target().equals(locked.target()))throw new IOException("Journal owner mismatch");
                Player target=Bukkit.getPlayer(locked.target());
                if(e!=null&&(e.phase().equals("APPLIED")||e.phase().equals("DONE")||
                        e.phase().equals("APPLYING")&&available(target)&&BackupInventorySeal.matches(target,journal.expected(e)))){
                    finish(death,locked.target(),staff,target);return;
                }
                // No automatic regrant. Explicit replacement, new before-image and two-party consent.
                Messages.info(staff,"Nie ma pewnego potwierdzenia zakończenia. Wysłano NOWĄ zgodę na wymianę ekwipunku. Sprawdź odzyskane dropy i kopie przed operacją.");
                load(staff,locked.target(),death,true,false);
            }catch(IOException|RuntimeException invalid){
                plugin.getLogger().log(Level.SEVERE,"Backup journal verification failed "+death,invalid);
                Messages.error(staff,"Nie zweryfikowano dziennika. Zabezpiecz pliki backupu przed ręczną kontrolą.");
            }
        }));
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Confirm h))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player target)||pending.get(h.target)!=h
                ||!target.getUniqueId().equals(h.target)||event.getClickedInventory()!=h.inventory
                ||event.isShiftClick()||!(event.getClick().isLeftClick()||event.getClick().isRightClick())
                ||h.approved)return;
        int slot=event.getRawSlot();boolean clearCursor=event.getCursor()==null||event.getCursor().getType().isAir();
        main(()->choose(target,h,slot,clearCursor));
    }
    /** Never close or replace an inventory while Bukkit is still processing its click event. */
    private void choose(Player target,Confirm h,int slot,boolean clearCursor){
        if(pending.get(h.target)!=h||h.approved||target.getOpenInventory().getTopInventory()!=h.inventory)return;
        if(slot==15){pending.remove(h.target,h);target.closeInventory();return;}
        if(slot!=11)return;
        if(!clearCursor||target.getItemOnCursor()!=null&&!target.getItemOnCursor().getType().isAir()){
            Messages.info(target,"Odłóż przedmiot z kursora przed zatwierdzeniem backupu.");return;
        }
        Player staff=Bukkit.getPlayer(h.admin);
        if(h.expires<System.currentTimeMillis()||!available(target)||staff==null||!staff.isOnline()||!staffAuthorized.test(staff)){
            pending.remove(h.target,h);target.closeInventory();Messages.error(target,"Zgoda wygasła lub uczestnik jest niedostępny.");return;
        }
        if(h.deposit&&!escrow.matches(h.death,h.target,h.bytes)){
            pending.remove(h.target,h);target.closeInventory();Messages.error(target,"Nie zweryfikowano depozytu.");return;
        }
        final byte[] seal,before;
        final DeathInventoryCodec.View view;
        final DeathRestoreJournal.Entry prepared;
        try{
            view=fitExtra(validate(h.bytes),target.getInventory().getExtraContents().length);
            seal=BackupInventorySeal.capture(target);
            ItemStack[][] groups=view.sections().stream().map(list->list.toArray(ItemStack[]::new)).toArray(ItemStack[][]::new);
            before=PlayerInventorySnapshot.capture(target);
            prepared=journal.prepare(h.death,h.target,h.admin,before,
                    BackupInventorySeal.fingerprint(groups,view.selectedHotbarSlot(),null));
        }catch(IOException|RuntimeException failure){
            plugin.getLogger().log(Level.WARNING,"BACKUP: przygotowanie przywrócenia "+h.death+" nie powiodło się",failure);
            Messages.error(target,"Nie przygotowano przywrócenia ("+reason(failure)+"). Ekwipunek pozostaje bez zmian.");return;
        }
        h.approved=true;target.closeInventory();
        var claim=repo.beforeRestore(h.death,h.target,target.getName(),before).thenCompose(saved->
                h.recovery?repo.recoverRestore(h.death,h.target):
                repo.beginRestore(h.death,h.target,h.admin,System.currentTimeMillis()));
        claim.whenComplete((locked,error)->main(()->{
            if(error!=null||!Boolean.TRUE.equals(locked)){
                pending.remove(h.target,h);Messages.error(target,"Nie potwierdzono blokady. Nie zmieniono przedmiotów. Administracja może sprawdzić /backup status.");return;
            }
            // The same SQL record cannot be granted through the death head
            // and the staff restore. Remove the head's stale claim UI as soon
            // as SQL confirms the administrative reservation.
            try{deathReserved.accept(h.death);}
            catch(RuntimeException displayFailure){
                plugin.getLogger().log(Level.WARNING,
                        "Failed to hide stale death-head GUI for admin restore "+h.death,
                        displayFailure);
            }
            try{
                if(!available(target)||Bukkit.getPlayer(h.target)!=target||!staff.isOnline()||!staffAuthorized.test(staff)
                        ||!BackupInventorySeal.matches(target,seal))throw new IOException("Target or inventory changed");
                journal.phase(prepared,"APPLYING");
                if(h.deposit)escrow.claimed(h.death);
                PlayerInventory inv=target.getInventory();inv.clear();target.setItemOnCursor(null);
                inv.setStorageContents(view.sections().get(0).toArray(ItemStack[]::new));
                inv.setArmorContents(view.sections().get(1).toArray(ItemStack[]::new));
                inv.setExtraContents(view.sections().get(2).toArray(ItemStack[]::new));
                inv.setHeldItemSlot(view.selectedHotbarSlot());target.updateInventory();target.saveData();
                if(!BackupInventorySeal.matches(target,journal.expected(prepared)))throw new IOException("Inventory apply mismatch");
                journal.phase(prepared,"APPLIED");
            }catch(IOException|RuntimeException failure){
                pending.remove(h.target,h);
                plugin.getLogger().log(Level.SEVERE,"BACKUP RECONCILE "+h.death,failure);
                Messages.error(target,"Przywracanie przerwano. Kopia obecnego stanu jest zachowana. Administracja&8: &e/backup rozlicz "+h.death);return;
            }
            finish(h.death,h.target,staff,target);
        }));
    }
    private void finish(UUID death,UUID targetId,Player staff,Player target){
        repo.finishRestore(death,targetId,System.currentTimeMillis()).whenComplete((done,error)->main(()->{
            if(error!=null||!Boolean.TRUE.equals(done)){
                pending.remove(targetId);
                Messages.error(staff,"Przedmioty są zapisane. Dokończ audyt po odzyskaniu SQL&8: &e/backup rozlicz "+death);return;
            }
            try{var e=journal.read(death);if(e!=null)journal.phase(e,"DONE");}
            catch(IOException failure){plugin.getLogger().log(Level.WARNING,"SQL restore completed; local journal update failed "+death,failure);}
            pending.remove(targetId);if(target!=null&&target.isOnline())Messages.success(target,"Przywrócono ekwipunek z backupu.");
            if(staff.isOnline())Messages.success(staff,"Backup rozliczono. Zapis nie może być wydany ponownie.");
        }));
    }
    @EventHandler public void closed(InventoryCloseEvent e){if(e.getInventory().getHolder() instanceof Confirm h&&!h.approved)pending.remove(h.target,h);}
    @EventHandler public void quit(PlayerQuitEvent e){Confirm h=pending.get(e.getPlayer().getUniqueId());if(h!=null&&!h.approved)pending.remove(h.target,h);}
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Confirm)e.setCancelled(true);}
}
