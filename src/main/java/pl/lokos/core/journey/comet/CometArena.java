package pl.lokos.core.journey.comet;

import org.bukkit.*;
import org.bukkit.block.Block;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.quests.QuestBlockOrigin;
import pl.lokos.core.region.RegionFlag;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Bounded inspection of already loaded chunks only. Never loads/generates chunks or edits blocks. */
public final class CometArena {
    private final RegionManager regions;private final PlotsManager plots;
    private static final Set<Material> GROUND=Set.of(Material.GRASS_BLOCK,Material.DIRT,Material.COARSE_DIRT,Material.STONE,Material.SAND,Material.RED_SAND,Material.GRAVEL,Material.SNOW_BLOCK,Material.PODZOL,Material.MYCELIUM,Material.DEEPSLATE,Material.ANDESITE,Material.GRANITE,Material.DIORITE);
    public CometArena(RegionManager regions,PlotsManager plots){this.regions=regions;this.plots=plots;}
    public static boolean allowedCell(boolean loaded,boolean border,boolean spawn,boolean region,boolean plot,boolean mobs,boolean damage){return loaded&&border&&!spawn&&!region&&!plot&&mobs&&damage;}
    public boolean wilderness(Location at){
        return wilderness(at,true);
    }
    private boolean wilderness(Location at,boolean claims){
        if(at==null||at.getWorld()==null||!regions.ready())return false;World w=at.getWorld();
        return allowedCell(w.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4),w.getWorldBorder().isInside(at),regions.inHalo(at)||regions.mainSpawn()!=null&&regions.mainSpawn().contains(w.getUID(),at.getBlockX(),at.getBlockZ()),regions.at(at)!=null,claims&&plots.at(at)!=null,!regions.protectedLocation(at,RegionFlag.MOBS),!regions.protectedLocation(at,RegionFlag.DAMAGE));
    }
    public boolean allowedWorld(World w,CometSettings s){return w!=null&&w.getEnvironment()==World.Environment.NORMAL&&(s.worlds().isEmpty()||s.worlds().contains(w.getName())||s.worlds().contains(w.getUID().toString()));}
    public boolean valid(Location center,CometSettings s){
        if(center==null||!allowedWorld(center.getWorld(),s))return false;World w=center.getWorld();int radius=s.arenaRadius()+2;
        // Check claim rectangles once, rather than scanning every claim for every arena column.
        for(var plot:plots.state().plots().values())if(plot.world().equals(w.getUID().toString())){
            var box=plot.box();if(box.maxX()>=center.getBlockX()-radius&&box.minX()<=center.getBlockX()+radius&&box.maxZ()>=center.getBlockZ()-radius&&box.minZ()<=center.getBlockZ()+radius)return false;
        }
        // Every column in a small, bounded arena; never a scan of the world's blocks.
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
            int x=center.getBlockX()+dx,z=center.getBlockZ()+dz;if(!w.isChunkLoaded(x>>4,z>>4))return false;
            int y=w.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING_NO_LEAVES);Location feet=new Location(w,x+.5,y+1,z+.5);
            if(Math.abs(feet.getY()-center.getY())>1||!wilderness(feet,false)||y+7>=w.getMaxHeight())return false;
            Block floor=w.getBlockAt(x,y,z);if(!GROUND.contains(floor.getType())||QuestBlockOrigin.artificial(floor))return false;
            for(int h=1;h<=6;h++){Block b=w.getBlockAt(x,y+h,z);if(!b.isPassable()||b.isLiquid()||b.getState() instanceof org.bukkit.block.TileState)return false;}
        }return true;
    }
    public Location find(CometSettings s){
        for(World w:Bukkit.getWorlds()){
            if(!allowedWorld(w,s))continue;Chunk[] chunks=w.getLoadedChunks();if(chunks.length==0)continue;
            for(int i=0;i<s.searchAttempts();i++){
                Chunk c=chunks[ThreadLocalRandom.current().nextInt(chunks.length)];int x=(c.getX()<<4)+8,z=(c.getZ()<<4)+8;
                int y=w.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING_NO_LEAVES)+1;Location test=new Location(w,x+.5,y,z+.5);
                if(test.distanceSquared(w.getSpawnLocation())<128*128)continue;if(valid(test,s))return test;
            }
        }return null;
    }
    public static CometRepository.Spot spot(Location l){return new CometRepository.Spot(l.getWorld().getUID(),l.getX(),l.getY(),l.getZ());}
    public static Location location(CometRepository.Spot s){World w=s==null?null:Bukkit.getWorld(s.world());return w==null?null:new Location(w,s.x(),s.y(),s.z());}
}
