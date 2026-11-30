package pl.lokos.core.diagnostics;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.config.CoreFileLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Remembers every world's UUID, folder and region count between restarts and reports any change once,
 * in the console and in the error channel. Core keys SQL rows (map, NPCs, holograms, regions) by world UUID,
 * so a world that Paper reopened under a new UUID, or a folder that was recreated empty, must be visible at
 * once instead of looking like "the world reset itself". Read-only towards worlds; writes one JSON file.
 */
public final class WorldIdentityAudit implements Listener {
    public record Entry(String uuid,String path,int regions){}
    /** What changed for one world since the previous start; {@code null} when nothing did. */
    public static String change(Entry before,Entry now){
        if(before==null||now==null)return null;
        List<String> parts=new ArrayList<>();
        if(!Objects.equals(before.uuid(),now.uuid()))parts.add("UUID "+before.uuid()+" → "+now.uuid());
        if(!Objects.equals(before.path(),now.path()))parts.add("folder "+before.path()+" → "+now.path());
        if(before.regions()>=4&&now.regions()*2<before.regions())
            parts.add("pliki regionów "+before.regions()+" → "+now.regions());
        return parts.isEmpty()?null:String.join(", ",parts);
    }
    private static final Gson JSON=new Gson();
    private final JavaPlugin plugin;
    private final Path file;
    private final Map<String,Entry> previous;
    private final Map<String,Entry> current=new TreeMap<>();

    public WorldIdentityAudit(JavaPlugin plugin)throws IOException{
        this.plugin=plugin;
        file=CoreFileLayout.internal(plugin.getDataFolder().toPath(),"world-identities.json");
        Map<String,Entry> stored=null;
        if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)&&Files.size(file)<512_000){
            try{stored=JSON.fromJson(Files.readString(file,StandardCharsets.UTF_8),new TypeToken<Map<String,Entry>>(){}.getType());}
            catch(RuntimeException unreadable){plugin.getLogger().warning("Audyt światów: nieczytelny "+file.getFileName()+"; zapisuję od nowa.");}
        }
        previous=stored==null?Map.of():Map.copyOf(stored);
        current.putAll(previous);
    }
    /** Audit the worlds loaded so far; later worlds (Otchłań, lobby) are audited as they load. */
    public void start(){
        for(World world:Bukkit.getWorlds())audit(world);
        save();
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void loaded(WorldLoadEvent event){audit(event.getWorld());save();}

    private void audit(World world){
        Path folder=null;
        try{folder=world.getWorldPath().toAbsolutePath().normalize();}catch(RuntimeException|LinkageError unknown){/* keep null */}
        Entry now=new Entry(String.valueOf(world.getUID()),folder==null?"?":folder.toString(),regions(folder));
        String name=world.getKey().toString();
        Entry before=previous.get(name);
        String change=change(before,now);
        if(change!=null)plugin.getLogger().severe("Świat "+name+" ("+world.getName()+") zmienił się od poprzedniego startu: "+change
                +". Dane Core przypisane do świata (mapa, NPC, hologramy, regiony) mogą wymagać sprawdzenia. Nie zmieniono żadnych plików świata.");
        else if(before==null)plugin.getLogger().info("Audyt światów: zapamiętano "+name+" UUID="+now.uuid()+", regiony: "+now.regions()+".");
        current.put(name,now);
    }
    private static int regions(Path folder){
        if(folder==null)return 0;
        Path region=folder.resolve("region");
        if(!Files.isDirectory(region,LinkOption.NOFOLLOW_LINKS))return 0;
        try(var list=Files.newDirectoryStream(region,"r.*.mca")){int n=0;for(Path ignored:list)n++;return n;}
        catch(IOException|RuntimeException unreadable){return 0;}
    }
    private void save(){
        try{
            Path temporary=Files.createTempFile(file.getParent(),"world-identities-",".tmp");
            try{
                Files.writeString(temporary,JSON.toJson(current),StandardCharsets.UTF_8);
                try{Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
                catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING);}
            }finally{Files.deleteIfExists(temporary);}
        }catch(IOException failure){plugin.getLogger().warning("Audyt światów: nie zapisano "+file.getFileName()+": "+failure.getMessage());}
    }
}
