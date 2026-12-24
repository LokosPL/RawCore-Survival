package pl.lokos.core.backup;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.persistence.DurableFiles;
import java.util.*;
import java.util.function.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.*;
/** Explicit administrative rollback, bound to edition, consent and one-time SQL + disk locks. */
public final class FullInventoryBackups implements Listener {
 private final InventoryRestoreLedger ledger;
 private final JavaPlugin plugin;private final DatabaseExecutor db;private final Predicate<Player> authorized;private final Predicate<UUID> authenticated;private final IntSupplier edition;private final DeathRestoreJournal recoveryJournal;
 private record Consent(UUID target,UUID staff,UUID snapshot,String token,long expires,byte[] bytes,boolean recovery){}
 private final Map<UUID,Consent> pending=new HashMap<>();private final Set<UUID> restoring=new HashSet<>();
 public FullInventoryBackups(JavaPlugin plugin,DatabaseExecutor db,Predicate<Player> authorized,Predicate<UUID> authenticated,IntSupplier edition)throws IOException{this.plugin=plugin;this.db=db;this.ledger=new InventoryRestoreLedger(db);this.authorized=authorized;this.authenticated=authenticated;this.edition=edition;recoveryJournal=new DeathRestoreJournal(plugin.getDataFolder().toPath(),"full");}
 private void main(Runnable r){if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,r);}
 public boolean consenting(Player p){return pending.containsKey(p.getUniqueId());}
 public boolean authorized(Player p){return authorized.test(p);}
 public CompletableFuture<UUID> capture(Player p,String reason){
  final byte[] bytes;try{bytes=PlayerInventorySnapshot.capture(p);}catch(IOException|RuntimeException e){return CompletableFuture.failedFuture(e);}
  UUID id=UUID.randomUUID(),playerId=p.getUniqueId();String playerName=p.getName();int current=edition.getAsInt();long now=System.currentTimeMillis();
  return db.query(c->{try(var q=c.prepareStatement("INSERT INTO core_inventory_snapshots(snapshot_id,player_uuid,player_name,edition_number,created_at,reason,inventory_bytes,restore_state) VALUES(?,?,?,?,?,?,?,'READY')")){q.setString(1,id.toString());q.setString(2,playerId.toString());q.setString(3,playerName);q.setInt(4,current);q.setLong(5,now);q.setString(6,reason);q.setBytes(7,bytes);q.executeUpdate();}
   List<String> obsolete=new ArrayList<>();try(var q=c.prepareStatement("SELECT snapshot_id FROM core_inventory_snapshots WHERE player_uuid=? AND restore_state='READY' AND reason IN ('AUTO','QUIT','DEATH') ORDER BY created_at DESC LIMIT 1000 OFFSET 20")){q.setString(1,playerId.toString());try(var rows=q.executeQuery()){while(rows.next())obsolete.add(rows.getString(1));}}
   try(var q=c.prepareStatement("DELETE FROM core_inventory_snapshots WHERE snapshot_id=? AND restore_state='READY'")){for(String old:obsolete){q.setString(1,old);q.executeUpdate();}}return id;});
 }
 public void periodic(){for(Player p:Bukkit.getOnlinePlayers())if(authenticated.test(p.getUniqueId())&&!restoring.contains(p.getUniqueId()))capture(p,"AUTO").exceptionally(e->{backupFailed(p,e);return null;});}
 private long lastFailureNotice;
 /** Błąd zapisu backupu ekwipunku widzi też administracja (raz na 10 minut), a w logu jest pełna przyczyna. */
 private void backupFailed(Player p,Throwable e){
  Throwable cause=e instanceof java.util.concurrent.CompletionException&&e.getCause()!=null?e.getCause():e;
  plugin.getLogger().log(java.util.logging.Level.WARNING,"Full inventory backup failed for "+p.getName()+" ("+p.getUniqueId()+")",cause);
  long now=System.currentTimeMillis();
  if(now-lastFailureNotice<600_000L)return;
  lastFailureNotice=now;
  Bukkit.getScheduler().runTask(plugin,()->{for(Player viewer:Bukkit.getOnlinePlayers())if(authorized.test(viewer))viewer.sendMessage(pl.lokos.core.helpers.ChatCard.titled("Kopia ekwipunku")
    .accent(pl.lokos.core.helpers.ChatCard.ALERT).icon(viewer,"[uwaga]").subject(p.getName()).line("Nie zapisano kopii: "+cause.getClass().getSimpleName()+".").line("Szczegóły są w logu serwera.").build());});
 }
 @EventHandler(priority=EventPriority.LOWEST)public void death(org.bukkit.event.entity.PlayerDeathEvent event){Player p=event.getEntity();if(authenticated.test(p.getUniqueId())&&!restoring.contains(p.getUniqueId()))capture(p,"DEATH");}
 @EventHandler(priority=EventPriority.LOWEST)public void quit(PlayerQuitEvent e){Player p=e.getPlayer();if(authenticated.test(p.getUniqueId())&&!restoring.contains(p.getUniqueId()))capture(p,"QUIT");pending.remove(p.getUniqueId());}
 public boolean execute(Player actor,String[] args){
  pending.values().removeIf(consent->consent.expires()<System.currentTimeMillis());
  if(args.length==0)return false;String op=args[0].toLowerCase(Locale.ROOT);
  if(op.equals("rozliczpelny")){
   if(!authorized.test(actor)){Messages.unknown(actor);return true;}
   if(args.length!=2){Messages.usage(actor,"/backup rozliczpelny <UUID snapshotu>");return true;}
   try{reconcile(actor,UUID.fromString(args[1]));}catch(IllegalArgumentException invalid){Messages.error(actor,"Podaj poprawny UUID snapshotu.");}return true;
  }
  if(op.equals("zgoda")){
   Consent consent=pending.get(actor.getUniqueId());if(args.length!=2||consent==null||!consent.token().equals(args[1])||System.currentTimeMillis()>consent.expires()){Messages.error(actor,"Zgoda wygasła lub kod jest niepoprawny.");return true;}
   restore(actor,consent);return true;
  }
  if(!Set.of("zapis","lista","przywroc").contains(op))return false;
  if(!authorized.test(actor)){Messages.unknown(actor);return true;}
  if(op.equals("zapis")&&args.length==2){Player p=Bukkit.getPlayerExact(args[1]);if(p==null||!authenticated.test(p.getUniqueId())){Messages.error(actor,"Gracz musi być online i zalogowany.");return true;}capture(p,"MANUAL:"+actor.getUniqueId()).whenComplete((id,e)->main(()->{if(e!=null)Messages.error(actor,"Nie zapisano pełnego backupu.");else Messages.success(actor,"Pełny backup: "+id);}));return true;}
  if(op.equals("lista")&&args.length==2){String name=args[1];db.query(c->{List<String> rows=new ArrayList<>();try(var q=c.prepareStatement("SELECT snapshot_id,edition_number,created_at,restore_state FROM core_inventory_snapshots WHERE LOWER(player_name)=LOWER(?) ORDER BY created_at DESC LIMIT 10")){q.setString(1,name);try(var r=q.executeQuery()){while(r.next())rows.add(r.getString(1)+" | edycja "+r.getInt(2)+" | "+java.time.Instant.ofEpochMilli(r.getLong(3))+" | "+r.getString(4));}}return rows;}).whenComplete((rows,e)->main(()->{if(e!=null)Messages.error(actor,"Nie odczytano backupów.");else if(rows.isEmpty())Messages.info(actor,"Brak pełnych snapshotów.");else rows.forEach(row->Messages.info(actor,row));}));return true;}
  if(op.equals("przywroc")&&args.length==3){
   UUID id;try{id=UUID.fromString(args[1]);}catch(IllegalArgumentException e){Messages.error(actor,"Podaj UUID snapshotu.");return true;}
   Player target=Bukkit.getPlayerExact(args[2]);if(target==null||!authenticated.test(target.getUniqueId())||pending.containsKey(target.getUniqueId())||restoring.contains(target.getUniqueId())){Messages.error(actor,"Gracz niedostępny lub ma trwające przywracanie.");return true;}
   int current=edition.getAsInt();db.query(c->{try(var q=c.prepareStatement("SELECT inventory_bytes FROM core_inventory_snapshots WHERE snapshot_id=? AND player_uuid=? AND edition_number=? AND restore_state='READY'")){q.setString(1,id.toString());q.setString(2,target.getUniqueId().toString());q.setInt(3,current);try(var r=q.executeQuery()){return r.next()?r.getBytes(1):null;}}}).whenComplete((bytes,e)->main(()->{
    if(e!=null||bytes==null||!target.isOnline()||!authorized.test(actor)||pending.containsKey(target.getUniqueId())||restoring.contains(target.getUniqueId())){Messages.error(actor,"Brak backupu tej edycji lub backup został zablokowany/użyty.");return;}
    try{PlayerInventorySnapshot.read(bytes);}catch(IOException|RuntimeException invalid){plugin.getLogger().log(java.util.logging.Level.WARNING,"FULL BACKUP: nie można odczytać snapshotu "+id,invalid);Messages.error(actor,"Nie można odczytać zapisu. Sprawdź logi i ID backupu.");return;}
    String token=UUID.randomUUID().toString();pending.put(target.getUniqueId(),new Consent(target.getUniqueId(),actor.getUniqueId(),id,token,System.currentTimeMillis()+90_000,bytes,false));
    Messages.info(actor,"Poproszono gracza o zgodę na wymianę ekwipunku, Ender Chest, kursora i EXP.");
    Messages.info(target,"Administracja proponuje przywrócenie pełnego backupu. Zastąpi to obecny ekwipunek, Ender Chest, kursor i EXP. Przed zmianą zapiszemy obecny stan.");Messages.info(target,"Zatwierdź w 90 sekund: /backup zgoda "+token);
   }));return true;
  }
  Messages.usage(actor,"/backup zapis <gracz> | lista <gracz> | przywroc <UUID snapshotu> <gracz>");return true;
 }
 private static byte[] seal(byte[] bytes){try{return MessageDigest.getInstance("SHA-256").digest(bytes);}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
 private void reconcile(Player staff,UUID snapshot){
  ledger.locked(snapshot,edition.getAsInt()).whenComplete((locked,error)->main(()->{
   if(!staff.isOnline()||!authorized.test(staff))return;
   if(error!=null||locked==null){Messages.error(staff,"Brak nierozliczonego pełnego backupu tej edycji lub SQL jest niedostępny.");return;}
   try{
    var proof=recoveryJournal.read(snapshot);Player target=Bukkit.getPlayer(locked.target());
    if(proof!=null&&!proof.target().equals(locked.target()))throw new IOException("Full journal owner mismatch");
    if(proof!=null&&(proof.phase().equals("APPLIED")||proof.phase().equals("DONE")||proof.phase().equals("APPLYING")&&target!=null&&target.isOnline()&&authenticated.test(locked.target())&&MessageDigest.isEqual(seal(PlayerInventorySnapshot.capture(target)),recoveryJournal.expected(proof)))){finish(snapshot,locked.target(),staff,target);return;}
    if(target==null||!target.isOnline()||!authenticated.test(locked.target())||target.isDead()||pending.containsKey(locked.target())||restoring.contains(locked.target())){Messages.error(staff,"Gracz musi być online i zalogowany, bez innej operacji backupu.");return;}
    PlayerInventorySnapshot.read(locked.bytes());String token=UUID.randomUUID().toString();
    pending.put(locked.target(),new Consent(locked.target(),staff.getUniqueId(),snapshot,token,System.currentTimeMillis()+90_000,locked.bytes(),true));
    Messages.info(staff,"Brak pewnego potwierdzenia zapisu. Sprawdź odzyskane przedmioty i kopie; gracz otrzymał NOWĄ zgodę na zastąpienie całego stanu.");
    Messages.info(target,"Administracja ponawia wymianę ekwipunku, Ender Chest, kursora i EXP po przerwaniu backupu. Obecny stan zachowamy. Zgoda na 90 sekund: /backup zgoda "+token);
   }catch(IOException|RuntimeException invalid){plugin.getLogger().log(java.util.logging.Level.SEVERE,"Full restore journal invalid "+snapshot,invalid);Messages.error(staff,"Nie zweryfikowano dziennika. Zabezpiecz kopie przed ręczną kontrolą.");}
  }));
 }
 private void finish(UUID snapshot,UUID player,Player staff,Player target){
  ledger.finish(snapshot,player).whenComplete((done,error)->main(()->{
   restoring.remove(player);
   if(error!=null||!Boolean.TRUE.equals(done)){Messages.error(staff,"Ekwipunek zapisano. Dokończ audyt po odzyskaniu SQL: /backup rozliczpelny "+snapshot);return;}
   try{var proof=recoveryJournal.read(snapshot);if(proof!=null)recoveryJournal.phase(proof,"DONE");}catch(IOException failure){plugin.getLogger().log(java.util.logging.Level.WARNING,"Full restore SQL finished; journal update failed "+snapshot,failure);}
   if(target!=null&&target.isOnline())Messages.success(target,"Przywrócono pełny backup; poprzedni stan zachowano w kopii.");if(staff.isOnline())Messages.success(staff,"Pełny backup został rozliczony.");
  }));
 }
 private void restore(Player target,Consent consent){
  Player staff=Bukkit.getPlayer(consent.staff());if(staff==null||!staff.isOnline()||!authorized.test(staff)||!authenticated.test(target.getUniqueId())||target.isDead()||!restoring.add(consent.target())){Messages.error(target,"Przywracanie niedostępne.");return;}
  pending.remove(consent.target());target.closeInventory();final byte[] original;final PlayerInventorySnapshot.View view;final DeathRestoreJournal.Entry prepared;
  try{original=PlayerInventorySnapshot.capture(target);view=PlayerInventorySnapshot.read(consent.bytes());prepared=recoveryJournal.prepare(consent.snapshot(),consent.target(),consent.staff(),original,seal(PlayerInventorySnapshot.encode(view)));}catch(IOException|RuntimeException e){restoring.remove(consent.target());Messages.error(target,"Nie odczytano stanu ekwipunku.");return;}
  // Preserve rollback inventory in SQL BEFORE locking or issuing any old items.
  int restoreEdition=edition.getAsInt();
  capture(target,"BEFORE_RESTORE:"+consent.snapshot()).thenCompose(saved->consent.recovery()?ledger.recover(consent.snapshot(),consent.target(),restoreEdition):ledger.claim(consent.snapshot(),consent.target(),consent.staff(),restoreEdition)).whenComplete((locked,e)->main(()->{
   if(e!=null||!Boolean.TRUE.equals(locked)){restoring.remove(consent.target());Messages.error(target,"Nie potwierdzono blokady backupu. Nie zmieniono ekwipunku.");return;}
   try{
    if(!target.isOnline()||Bukkit.getPlayer(consent.target())!=target||target.isDead()||!authenticated.test(consent.target())||!staff.isOnline()||!authorized.test(staff)||!MessageDigest.isEqual(original,PlayerInventorySnapshot.capture(target)))throw new IOException("Target or inventory changed");
    recoveryJournal.phase(prepared,"APPLYING");
    PlayerInventorySnapshot.apply(target,view);
    if(!MessageDigest.isEqual(seal(PlayerInventorySnapshot.capture(target)),recoveryJournal.expected(prepared)))throw new IOException("Full restore mismatch");
    recoveryJournal.phase(prepared,"APPLIED");
   }catch(IOException|RuntimeException failure){plugin.getLogger().log(java.util.logging.Level.SEVERE,"FULL BACKUP RECONCILE: "+consent.snapshot(),failure);restoring.remove(consent.target());Messages.error(target,"Przywracanie wstrzymane. Kopia obecnego stanu jest zachowana. Administracja: /backup rozliczpelny "+consent.snapshot());return;}
   finish(consent.snapshot(),consent.target(),staff,target);
  }));
 }
}
