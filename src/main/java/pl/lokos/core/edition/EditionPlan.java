package pl.lokos.core.edition;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Automation of an edition switch, kept in one small file (plugins/Core/storage/edition-plan.json) so it survives the
 * restart it causes:
 * <ul>
 *   <li>PLANNED — at {@code at} Core runs the new-edition reset by itself (backup, beta wipe, Nether/End, restart);</li>
 *   <li>AFTER_RESTART — the reset is confirmed; once it has been applied after the restart, the edition switches to
 *       {@code phase} (LIVE for a launch, the previous phase for an SQL restart) and the file is removed;</li>
 *   <li>FAILED — the automatic reset stopped safely; nothing more happens until an admin plans again.</li>
 * </ul>
 * The file stays the source of truth (it must survive the reset and the restart it causes); every change is also
 * written to MySQL ({@code core_state_documents}, module "edition-plan") so the plan can be read and audited there.
 */
public final class EditionPlan {
    public enum Stage { PLANNED, AFTER_RESTART, FAILED }
    public record State(Stage stage,long at,String actor,String phase,String reason,int edition){}
    private static final Gson JSON=new Gson();
    private static final DateTimeFormatter TEXT=DateTimeFormatter.ofPattern("dd.MM.uuuu 'o' HH:mm").withZone(ZoneId.of("Europe/Warsaw"));
    private final Path file;
    private volatile State state;
    /** MySQL copy: the plan or null. */
    public record Mirror(State plan){}
    private volatile pl.lokos.core.events.StateFile<Mirror> sql;
    private volatile java.util.function.Consumer<String> warn=text->{};

    public EditionPlan(Path file){
        this.file=file;
        State loaded=null;
        try{
            if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&Files.size(file)<16_384)
                loaded=JSON.fromJson(Files.readString(file,StandardCharsets.UTF_8),State.class);
        }catch(IOException|RuntimeException unreadable){loaded=null;}
        state=loaded==null||loaded.stage()==null?null:loaded;
    }
    public static String format(long at){return TEXT.format(Instant.ofEpochMilli(at));}
    /** From now on every change is also saved in MySQL; the current plan is copied there at once. */
    public void attachSql(pl.lokos.core.database.DatabaseExecutor database,java.util.function.Consumer<String> log){
        warn=log==null?text->{}:log;
        try{
            var store=new pl.lokos.core.events.StateFile<>(file.getParent(),"edition-plan-sql.json",Mirror.class,
                    ()->new Mirror(null),ignored->{},database);
            sql=store;
            store.ready().whenComplete((ignored,error)->{
                if(error!=null)warn.accept("Plan edycji: MySQL niedostępny: "+error.getMessage());
                else mirror();
            });
        }catch(IOException|RuntimeException failure){
            warn.accept("Plan edycji: MySQL niedostępny ("+failure.getMessage()+"), zapis tylko w pliku.");
        }
    }
    private void mirror(){
        var store=sql;
        if(store==null)return;
        State current=state;
        store.updateCommitted(old->new Mirror(current)).exceptionally(error->{
            warn.accept("Plan edycji: nie zapisano w MySQL: "+error.getMessage());
            return null;
        });
    }
    public void close(){var store=sql;if(store!=null)store.close();}
    public State state(){return state;}
    /** Due: a planned launch whose minute has come. */
    public boolean due(long now){State s=state;return s!=null&&s.stage()==Stage.PLANNED&&now>=s.at();}
    /** Minutes left to a planned launch (rounded up), or -1. */
    public long minutesLeft(long now){State s=state;return s==null||s.stage()!=Stage.PLANNED?-1:Math.max(0,(s.at()-now+59_999)/60_000);}
    public void plan(long at,String actor)throws IOException{write(new State(Stage.PLANNED,at,actor,EditionService.Phase.LIVE.name(),null,0));}
    /** Called right before the reset is confirmed; {@code null} keeps the edition in BUILD after the restart. */
    public void afterRestart(EditionService.Phase phase,int edition)throws IOException{
        if(phase==null){clear();return;}
        State s=state;
        write(new State(Stage.AFTER_RESTART,s==null?System.currentTimeMillis():s.at(),s==null?"admin":s.actor(),phase.name(),null,edition));
    }
    /** The reset raised the edition number past the one recorded at confirmation: it has been applied. */
    public boolean applied(int currentEdition){State s=state;return s!=null&&s.stage()==Stage.AFTER_RESTART&&currentEdition>s.edition();}
    /** The phase to restore once the reset has been applied, or null. */
    public EditionService.Phase pendingPhase(){
        State s=state;
        if(s==null||s.stage()!=Stage.AFTER_RESTART)return null;
        try{return EditionService.Phase.valueOf(s.phase());}catch(RuntimeException wrong){return null;}
    }
    /** Only a planned (automatic) reset records its failure; a manual one reports in the console. */
    public void failed(String reason){
        State s=state;
        if(s==null||s.stage()!=Stage.PLANNED)return;
        try{write(new State(Stage.FAILED,s.at(),s.actor(),s.phase(),reason,s.edition()));}
        catch(IOException error){java.util.logging.Logger.getLogger("RawCore").log(java.util.logging.Level.SEVERE,"Nie zapisano informacji o nieudanym resecie edycji ("+reason+").",error);}
    }
    public void clear(){
        state=null;
        try{Files.deleteIfExists(file);}
        catch(IOException error){java.util.logging.Logger.getLogger("RawCore").log(java.util.logging.Level.WARNING,"Nie usunięto pliku planu edycji "+file+"; usuń go ręcznie, aby plan nie wrócił po restarcie.",error);}
        mirror();
    }
    private void write(State next)throws IOException{
        Files.createDirectories(file.getParent());
        Path temporary=Files.createTempFile(file.getParent(),"edition-plan-",".tmp");
        try{
            Files.writeString(temporary,JSON.toJson(next),StandardCharsets.UTF_8);
            try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temporary);}
        state=next;
        mirror();
    }
}
