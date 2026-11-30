package pl.lokos.core.performance;

import java.util.*;

/** Tick-based, bounded, hierarchical circuit breaker. No Bukkit, scans or SQL. */
public final class MachineBudget {
    public enum Kind {
        REDSTONE("redstone",1200,192),PISTON("tłoki",800,160),HOPPER("leje",300,96),
        DISPENSER("dozowniki",100,32),EXPLOSIVE("TNT",16,6),PROJECTILE("pociski",160,64),
        FALLING("spadające bloki",120,48),VEHICLE("pojazdy",24,8);
        final String label;final int second,burst;
        Kind(String label,int second,int burst){this.label=label;this.second=second;this.burst=burst;}
        public String label(){return label;}
    }
    public enum Decision { ALLOW,CHUNK_PAUSE,AREA_PAUSE,GLOBAL_LIMIT,CAPACITY }
    private record Key(UUID world,int x,int z){}
    private static final class Bucket {
        long start=-1,tick=-1,lastSeen,pausedUntil;int windowUnits,tickUnits;
        boolean charge(long now,int cost,int windowLimit,int burstLimit){
            lastSeen=now;
            if(start<0||now<start||now-start>=20){start=now;windowUnits=0;}
            if(tick!=now){tick=now;tickUnits=0;}
            windowUnits=(int)Math.min(Integer.MAX_VALUE,(long)windowUnits+cost);
            tickUnits=(int)Math.min(Integer.MAX_VALUE,(long)tickUnits+cost);
            return windowUnits<=windowLimit&&tickUnits<=burstLimit;
        }
    }
    private static final class Group {
        final Bucket[] kinds=new Bucket[Kind.values().length];long seen;
        Bucket bucket(Kind kind,long now){seen=now;int i=kind.ordinal();if(kinds[i]==null)kinds[i]=new Bucket();return kinds[i];}
    }
    private final Map<Key,Group> chunks=new HashMap<>(),areas=new HashMap<>();
    private final Group global=new Group();private final MachineGuardSettings settings;
    private final long[] blocked=new long[Kind.values().length];
    private long tick;private int tier;
    public MachineBudget(MachineGuardSettings settings){this.settings=Objects.requireNonNull(settings);}
    public void tick(int tier){
        this.tier=Math.clamp(tier,0,3);tick++;
        if(tick%100==0){chunks.entrySet().removeIf(e->tick-e.getValue().seen>800);areas.entrySet().removeIf(e->tick-e.getValue().seen>800);}
    }
    private int limit(int base){return Math.max(4,(int)((long)base*settings.budgetPercent()*(tier>=2?50:tier==1?75:100)/10000));}
    public Decision charge(UUID world,int chunkX,int chunkZ,Kind kind,int cost){
        if(!settings.enabled())return Decision.ALLOW;
        Objects.requireNonNull(world);Objects.requireNonNull(kind);if(cost<1||cost>64)throw new IllegalArgumentException("cost 1-64");
        Key key=new Key(world,chunkX,chunkZ),areaKey=new Key(world,Math.floorDiv(chunkX,4),Math.floorDiv(chunkZ,4));
        Group local=chunks.get(key),area=areas.get(areaKey);
        if(local==null){if(chunks.size()>=settings.maximumChunks())return reject(kind,Decision.CAPACITY);local=new Group();chunks.put(key,local);}
        if(area==null){if(areas.size()>=settings.maximumChunks())return reject(kind,Decision.CAPACITY);area=new Group();areas.put(areaKey,area);}
        Bucket l=local.bucket(kind,tick),a=area.bucket(kind,tick);
        if(tick<l.pausedUntil)return reject(kind,Decision.CHUNK_PAUSE);
        if(tick<a.pausedUntil)return reject(kind,Decision.AREA_PAUSE);
        if(!l.charge(tick,cost,limit(kind.second),limit(kind.burst))){l.pausedUntil=tick+settings.pauseSeconds()*20L;return reject(kind,Decision.CHUNK_PAUSE);}
        if(!a.charge(tick,cost,limit(kind.second*8),limit(kind.burst*8))){a.pausedUntil=tick+settings.pauseSeconds()*20L;return reject(kind,Decision.AREA_PAUSE);}
        // Global overload never puts an unrelated player's chunk in quarantine.
        if(!global.bucket(kind,tick).charge(tick,cost,limit(kind.second*64),limit(kind.burst*32)))return reject(kind,Decision.GLOBAL_LIMIT);
        return Decision.ALLOW;
    }
    private Decision reject(Kind kind,Decision decision){blocked[kind.ordinal()]=Math.min(Long.MAX_VALUE-1,blocked[kind.ordinal()])+1;return decision;}
    public Map<Kind,Long> blocked(){var result=new EnumMap<Kind,Long>(Kind.class);for(Kind k:Kind.values())result.put(k,blocked[k.ordinal()]);return Map.copyOf(result);}
    public int trackedChunks(){return chunks.size();}
    public int trackedAreas(){return areas.size();}
    public long tick(){return tick;}
    public void clear(){chunks.clear();areas.clear();Arrays.fill(global.kinds,null);Arrays.fill(blocked,0);}
}
