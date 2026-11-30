package pl.lokos.core.build;

import java.util.*;
import org.bukkit.Chunk;
import org.bukkit.plugin.Plugin;

/** Paper tickets are a set per plugin, not a counter per build/window. Main thread only. */
final class BuildChunkLeases {
    private record Key(UUID world,int x,int z){}
    private static final class Lease {
        final Chunk chunk;final boolean owned;int references=1;
        Lease(Chunk chunk,boolean owned){this.chunk=chunk;this.owned=owned;}
    }
    private final Map<Key,Lease> leases=new HashMap<>();
    private final Plugin plugin;
    BuildChunkLeases(Plugin plugin){this.plugin=plugin;}
    private Key key(Chunk chunk){return new Key(chunk.getWorld().getUID(),chunk.getX(),chunk.getZ());}
    void retain(Chunk chunk){
        Key key=key(chunk);Lease current=leases.get(key);
        if(current!=null){current.references++;return;}
        leases.put(key,new Lease(chunk,chunk.addPluginChunkTicket(plugin)));
    }
    void release(Chunk chunk){
        Key key=key(chunk);Lease current=leases.get(key);
        if(current==null)return;
        if(--current.references>0)return;
        leases.remove(key);
        // If a different Core module had already ticketed this chunk, it owns removal.
        if(current.owned)current.chunk.removePluginChunkTicket(plugin);
    }
}
