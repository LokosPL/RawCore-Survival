package pl.lokos.core.rtp;

import pl.lokos.core.border.WorldMapBounds;

import java.util.HashSet;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Pure, bounded geometry shared by solo RTP and its exploration regression tests. */
public final class RtpExplorationPolicy {
    public static final int SECTOR=pl.lokos.core.border.Sectors.SIZE;
    private RtpExplorationPolicy(){}

    public record Point(int x,int z){}
    public record Bounds(int minX,int maxX,int minZ,int maxZ){
        public boolean empty(){return minX>maxX||minZ>maxZ;}
        public boolean contains(int x,int z){return !empty()&&x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ;}
        public int minSectorX(){return Math.floorDiv(minX,SECTOR);}
        public int maxSectorX(){return Math.floorDiv(maxX,SECTOR);}
        public int minSectorZ(){return Math.floorDiv(minZ,SECTOR);}
        public int maxSectorZ(){return Math.floorDiv(maxZ,SECTOR);}
        public long sectors(){return empty()?0L:(long)(maxSectorX()-minSectorX()+1)*(maxSectorZ()-minSectorZ()+1);}
        public boolean containsSector(int x,int z){return !empty()&&x>=minSectorX()&&x<=maxSectorX()&&z>=minSectorZ()&&z<=maxSectorZ();}
    }

    /** Matches /mapa's half-open border and its origin-centred 30,000-block hard cap. */
    public static Bounds bounds(double centerX,double centerZ,double diameter,int margin){
        if(!Double.isFinite(centerX)||!Double.isFinite(centerZ)||!Double.isFinite(diameter)
                ||diameter<=0||margin<0)return new Bounds(1,0,1,0);
        double half=Math.min(WorldMapBounds.DIAMETER,diameter)/2.0;
        double minX=Math.max(-WorldMapBounds.RADIUS,centerX-half)+margin;
        double maxX=Math.min(WorldMapBounds.RADIUS,centerX+half)-margin;
        double minZ=Math.max(-WorldMapBounds.RADIUS,centerZ-half)+margin;
        double maxZ=Math.min(WorldMapBounds.RADIUS,centerZ+half)-margin;
        if(minX>=maxX||minZ>=maxZ)return new Bounds(1,0,1,0);
        return new Bounds((int)Math.ceil(minX),(int)Math.ceil(maxX)-1,
                (int)Math.ceil(minZ),(int)Math.ceil(maxZ)-1);
    }

    public static long sectorKey(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    public static int sectorX(long key){return (int)(key>>32);}
    public static int sectorZ(long key){return (int)key;}
    public static int nextDraw(int previous){return Math.floorMod(previous,3)+1;}
    public static boolean wholeMapDraw(int draw){return draw==3;}

    public static final class Plan {
        private final Set<Long> visited;
        private final long[] unexplored;
        private final boolean restricted;
        private final long known,total;
        private Plan(Set<Long> visited,long[] unexplored,boolean restricted,long known,long total){
            this.visited=visited;this.unexplored=unexplored;this.restricted=restricted;this.known=known;this.total=total;
        }
        public boolean restricted(){return restricted;}
        public long known(){return known;}
        public long total(){return total;}
        public boolean allows(int x,int z){return !restricted||!visited.contains(sectorKey(Math.floorDiv(x,SECTOR),Math.floorDiv(z,SECTOR)));}

        /** At most 60 cheap local samples; fallback picks an actual unknown sector, never a known one. */
        public Point choose(Bounds safe,double spawnX,double spawnZ,boolean wholeMap,int attempt,RandomGenerator random){
            if(safe.empty())return null;
            boolean wide=wholeMap||attempt%5==4;
            double half=Math.min(safe.maxX()-safe.minX()+1,safe.maxZ()-safe.minZ()+1)/2.0;
            double outer=Math.max(160,Math.min(4200.0,half*0.87));
            double inner=Math.min(350.0,outer*0.25);
            for(int i=0;i<(restricted?60:1);i++){
                int x,z;
                double radius=inner+Math.sqrt(random.nextDouble())*(outer-inner);
                double angle=random.nextDouble()*Math.PI*2.0;
                long nearX=Math.round(spawnX+Math.cos(angle)*radius),nearZ=Math.round(spawnZ+Math.sin(angle)*radius);
                if(!wide&&nearX>=safe.minX()&&nearX<=safe.maxX()&&nearZ>=safe.minZ()&&nearZ<=safe.maxZ()){
                    x=(int)nearX;z=(int)nearZ;
                }else{
                    x=random.nextInt(safe.minX(),safe.maxX()+1);z=random.nextInt(safe.minZ(),safe.maxZ()+1);
                }
                if(allows(x,z))return new Point(x,z);
            }
            // This array is prepared on the SQL completion thread, not the Paper tick thread.
            // Re-intersect with the live border in case it changed during the search.
            for(int i=0;i<64&&unexplored.length>0;i++){
                long key=unexplored[random.nextInt(unexplored.length)];
                int loX=Math.max(safe.minX(),sectorX(key)*SECTOR),hiX=Math.min(safe.maxX(),sectorX(key)*SECTOR+127);
                int loZ=Math.max(safe.minZ(),sectorZ(key)*SECTOR),hiZ=Math.min(safe.maxZ(),sectorZ(key)*SECTOR+127);
                if(loX<=hiX&&loZ<=hiZ)return new Point(random.nextInt(loX,hiX+1),random.nextInt(loZ,hiZ+1));
            }
            return null;
        }
    }

    /** Missing/slow history deliberately restores ordinary solo RTP. */
    public static Plan ordinary(){return new Plan(Set.of(),new long[0],false,0,0);}

    /** Called off the server thread. At maximum size the grid has only 55,696 sectors. */
    public static Plan prepare(Bounds map,Bounds safe,Set<Long> history){
        long total=map.sectors();
        if(total==0)return ordinary();
        Set<Long> visited=new HashSet<>();
        for(long key:history)if(map.containsSector(sectorX(key),sectorZ(key)))visited.add(key);
        if(visited.size()*10L>=total*9L)return new Plan(Set.copyOf(visited),new long[0],false,visited.size(),total);
        long[] unknown=new long[(int)safe.sectors()];int size=0;
        if(!safe.empty())for(int x=safe.minSectorX();x<=safe.maxSectorX();x++)
            for(int z=safe.minSectorZ();z<=safe.maxSectorZ();z++){
                long key=sectorKey(x,z);if(!visited.contains(key))unknown[size++]=key;
            }
        return new Plan(Set.copyOf(visited),java.util.Arrays.copyOf(unknown,size),true,visited.size(),total);
    }
}
