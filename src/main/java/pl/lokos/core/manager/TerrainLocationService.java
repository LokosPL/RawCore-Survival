package pl.lokos.core.manager;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.util.BoundingBox;
import java.util.*;
import java.util.function.LongSupplier;

/** Main-thread presentation only. No radius searches, SQL or world generation. */
public final class TerrainLocationService implements Listener {
    private record ChunkKey(UUID world,int x,int z) {}
    private record Area(String name,BoundingBox box) {}
    private record Snapshot(long expires,List<Area> areas) {}
    private final Map<ChunkKey,Snapshot> cache=new LinkedHashMap<>();
    private final LongSupplier clock;
    public TerrainLocationService(){this(System::currentTimeMillis);}
    public TerrainLocationService(LongSupplier clock){this.clock=Objects.requireNonNull(clock);}

    public String name(Location point){
        if(point==null||point.getWorld()==null)return "Nieznane Rubieże";
        World world=point.getWorld();int x=point.getBlockX()>>4,z=point.getBlockZ()>>4;
        if(!world.isChunkLoaded(x,z))return "Nieznane Rubieże";
        long now=clock.getAsLong();ChunkKey key=new ChunkKey(world.getUID(),x,z);
        Snapshot snapshot=cache.get(key);
        if(snapshot==null||now>=snapshot.expires()){
            List<Area> areas=new ArrayList<>();
            for(var structure:world.getStructures(x,z)){
                String label=TerrainNames.structure(structure.getStructure().getKey().toString());
                if(label!=null)areas.add(new Area(label,structure.getBoundingBox().clone()));
            }
            areas.sort(Comparator.comparingDouble((Area a)->a.box().getVolume()).thenComparing(Area::name));
            cache.entrySet().removeIf(entry->entry.getValue().expires()<=now);
            if(cache.size()>=1024)cache.remove(cache.keySet().iterator().next());
            snapshot=new Snapshot(now+10_000L,List.copyOf(areas));cache.put(key,snapshot);
        }
        // X/Y/Z bounds matter: a village above a cave is not the player's cave.
        for(Area area:snapshot.areas())
            if(area.box().contains(point.getX(),point.getY(),point.getZ()))return area.name();
        var biome=world.getBiome(point.getBlockX(),point.getBlockY(),point.getBlockZ());
        return biome==null?"Nieznane Rubieże":TerrainNames.biome(biome.getKey().toString());
    }
    @EventHandler public void unload(ChunkUnloadEvent event){
        cache.remove(new ChunkKey(event.getWorld().getUID(),event.getChunk().getX(),event.getChunk().getZ()));
    }
    @EventHandler public void unload(WorldUnloadEvent event){
        cache.keySet().removeIf(key->key.world().equals(event.getWorld().getUID()));
    }
}
