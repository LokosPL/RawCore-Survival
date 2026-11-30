package pl.lokos.core.edition;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;

/**
 * Technical break until a set time: only staff may enter, everybody else sees when the server comes back. It ends by
 * itself at that time, also across restarts. Kept in MySQL ({@code core_state_documents}, module
 * "maintenance-window") and in plugins/Core/storage/maintenance-window.json, which is read at start before the
 * database is up; a break saved only in MySQL is restored from there.
 */
public final class MaintenanceWindow {
    public record State(long until,String actor){}
    private static final Gson JSON=new Gson();
    private static final ZoneId WARSAW=ZoneId.of("Europe/Warsaw");
    private final Path file;
    private volatile State state;
    private volatile pl.lokos.core.events.StateFile<State> sql;
    private volatile java.util.function.Consumer<String> warn=text->{};

    public MaintenanceWindow(Path file){
        this.file=file;
        State loaded=null;
        try{
            if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&Files.size(file)<4096)
                loaded=JSON.fromJson(Files.readString(file,StandardCharsets.UTF_8),State.class);
        }catch(IOException|RuntimeException unreadable){loaded=null;}
        state=loaded;
    }
    /** Mirrors the break into MySQL from now on; a break that exists only in MySQL comes back. */
    public void attachSql(pl.lokos.core.database.DatabaseExecutor database,java.util.function.Consumer<String> log){
        warn=log==null?text->{}:log;
        try{
            var store=new pl.lokos.core.events.StateFile<>(file.getParent(),file.getFileName().toString(),State.class,
                    ()->new State(0,""),ignored->{},database);
            sql=store;
            store.ready().whenComplete((ignored,error)->{
                if(error!=null){warn.accept("Przerwa techniczna: nie wczytano jej z MySQL: "+error.getMessage());return;}
                State saved=store.get(),local=state;
                if(local==null&&saved!=null&&saved.until()>System.currentTimeMillis()){
                    try{write(saved);}catch(IOException failure){state=saved;}
                }else mirror(local==null?new State(0,""):local);
            });
        }catch(IOException|RuntimeException failure){
            warn.accept("Przerwa techniczna: MySQL niedostępny ("+failure.getMessage()+"), zapis tylko w pliku.");
        }
    }
    private void mirror(State next){
        var store=sql;
        if(store==null)return;
        store.updateCommitted(old->next).exceptionally(error->{
            warn.accept("Przerwa techniczna: nie zapisano w MySQL: "+error.getMessage());
            return null;
        });
    }
    public void close(){var store=sql;if(store!=null)store.close();}
    public boolean active(long now){State s=state;return s!=null&&s.until()>now;}
    public long until(){State s=state;return s==null?0:s.until();}
    /** "26.11 o 18:00", or "o 18:00" for today. */
    public String untilText(){
        State s=state;if(s==null)return "-";
        ZonedDateTime end=Instant.ofEpochMilli(s.until()).atZone(WARSAW);
        boolean today=end.toLocalDate().equals(LocalDate.now(WARSAW));
        return (today?"":end.format(DateTimeFormatter.ofPattern("dd.MM"))+" ")+"o "+end.format(DateTimeFormatter.ofPattern("HH:mm"));
    }
    /** "18:00" → today at 18:00 (or tomorrow if that minute has passed). */
    public static long today(String hour){
        if(hour==null||!hour.matches("\\d{1,2}:\\d{2}"))throw new IllegalArgumentException("GG:MM");
        String[] h=hour.split(":");
        LocalTime time=LocalTime.of(Integer.parseInt(h[0]),Integer.parseInt(h[1]));
        ZonedDateTime now=ZonedDateTime.now(WARSAW),at=now.with(time).withSecond(0).withNano(0);
        if(!at.isAfter(now.plusMinutes(1)))at=at.plusDays(1);
        return at.toInstant().toEpochMilli();
    }
    public void set(long until,String actor)throws IOException{
        if(until<=System.currentTimeMillis())throw new IOException("Koniec przerwy musi być w przyszłości.");
        write(new State(until,actor));
        mirror(state);
    }
    private void write(State next)throws IOException{
        Files.createDirectories(file.getParent());
        Path temporary=Files.createTempFile(file.getParent(),"maintenance-",".tmp");
        try{
            Files.writeString(temporary,JSON.toJson(next),StandardCharsets.UTF_8);
            try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temporary);}
        state=next;
    }
    public void clear()throws IOException{state=null;Files.deleteIfExists(file);mirror(new State(0,""));}
    public String refusalTitle(){return "PRZERWA TECHNICZNA";}
    public String refusalText(){return "Wracamy "+untilText()+". Szczegóły na Discordzie RawCraft.";}
}
