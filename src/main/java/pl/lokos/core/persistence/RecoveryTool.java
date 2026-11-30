package pl.lokos.core.persistence;
import java.nio.file.Path;
import java.sql.*;
import java.util.Set;
/** Offline operator CLI, shipped inside Core.jar. Credentials are read from the environment. */
public final class RecoveryTool {
 private RecoveryTool(){}
 public static void main(String[] args)throws Exception{
  if(args.length!=5||!args[4].equals("--empty-offline-target"))throw new IllegalArgumentException("Usage: RecoveryTool <Core-folder> <jdbc-url> <db-user> <archive-file> --empty-offline-target; password: CORE_RECOVERY_PASSWORD env");
  var archive=SqlArchive.parse(new DurableFiles(Path.of(args[0])).read(args[3]));String url=args[1],password=System.getenv("CORE_RECOVERY_PASSWORD");
  // Check before Flyway can write anything to an accidentally selected live schema.
  try(var preflight=DriverManager.getConnection(url,args[2],password)){
   for(String table:SqlArchive.tables(preflight))if(!Set.of("core_edition_control","core_edition_schedule","core_edition_preflight","core_ranks","core_rank_permissions").contains(table))
    try(var p=preflight.prepareStatement("SELECT 1 FROM "+table+" LIMIT 1");var rows=p.executeQuery()){if(rows.next())throw new SQLException("Target is not empty: "+table);}
  }
  org.flywaydb.core.Flyway.configure().dataSource(url,args[2],password).table("core_schema_history").locations("classpath:db/migration/"+(url.startsWith("jdbc:sqlite:")?"sqlite":"mysql")).load().migrate();
  try(var c=DriverManager.getConnection(url,args[2],password)){
   if(url.startsWith("jdbc:sqlite:"))try(var p=c.createStatement()){p.execute("PRAGMA foreign_keys=ON");}
   Set<String> seeds=Set.of("core_edition_control","core_edition_schedule","core_edition_preflight","core_ranks","core_rank_permissions");
   for(String table:SqlArchive.tables(c))if(!seeds.contains(table))try(var p=c.prepareStatement("SELECT 1 FROM "+table+" LIMIT 1");var rows=p.executeQuery()){if(rows.next())throw new SQLException("Target is not empty: "+table);}
   c.setAutoCommit(false);try{
    SqlArchive.restoreEmpty(c,archive);
    try(var p=c.createStatement()){p.executeUpdate("DELETE FROM core_web_codes");p.executeUpdate("UPDATE core_inventory_snapshots SET restore_state='RECOVERY_HOLD' WHERE restore_state IN ('READY','LOCKED')");}
    c.commit();System.out.println("Recovery committed. Restore runtime files offline and verify before opening the server. Inventory snapshots are held for review.");
   }catch(Exception e){c.rollback();throw e;}
  }
 }
}
