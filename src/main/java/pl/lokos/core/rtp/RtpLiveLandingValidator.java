package pl.lokos.core.rtp;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotRules;
import pl.lokos.core.plots.PlotsState;
import pl.lokos.core.region.RegionFlag;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Real, live landing positions. A 5x5 group area needs as many SAFE
 * columns as actual participants, NOT 25 perfectly flat columns.
 * Leaf canopy is a supported landing floor when dry and with headroom.
 * Called only on the server thread, after chunk loading. Never trusts a
 * previously cached region/plot rectangle.
 */
public final class RtpLiveLandingValidator {
    public enum Verdict {
        SAFE, NOT_READY, INVALID, WORLD_BORDER, SPAWN, REGION, PLOT,
        UNLOADED, CAVE, UNSAFE_FLOOR, BLOCKED, CLIFF, HAZARD
    }

    private final RegionManager regions;
    private final PlotsManager plots;
    public RtpLiveLandingValidator(RegionManager regions,PlotsManager plots){
        this.regions=Objects.requireNonNull(regions);
        this.plots=Objects.requireNonNull(plots);
    }

    public Verdict evaluate(World world,int x,int z,boolean group){
        return evaluate(world,x,z,group,group?2:1);
    }
    public Verdict evaluate(World world,int x,int z,boolean group,int participants){
        return scan(world,x,z,group,participants,false).verdict();
    }
    public List<Location> landings(World world,int x,int z,boolean group,int participants){
        Scan scan=scan(world,x,z,group,participants,true);
        return scan.verdict()==Verdict.SAFE?scan.locations():List.of();
    }
    private record Scan(Verdict verdict,List<Location> locations){}

    private Scan scan(World world,int x,int z,boolean group,int needed,
                      boolean collectLocations){
        if(world==null||needed<1||needed>(group?25:1))
            return new Scan(Verdict.INVALID,List.of());
        if(!regions.ready()||!plots.ready().isDone()||plots.ready().isCompletedExceptionally())
            return new Scan(Verdict.NOT_READY,List.of());
        int radius=group?2:0;
        if(x<Integer.MIN_VALUE+radius+1||x>Integer.MAX_VALUE-radius-1
                ||z<Integer.MIN_VALUE+radius+1||z>Integer.MAX_VALUE-radius-1)
            return new Scan(Verdict.INVALID,List.of());

        String worldId=world.getUID().toString();
        List<PlotRules.Box> reservations=plots.state().plots().values().stream()
                .filter(plot->worldId.equals(plot.world()))
                .map(PlotsState.Plot::reserved)
                .filter(box->RtpPlotReservationPolicy.intersects(box,x,z,radius))
                .toList();

        List<Location> safe=new ArrayList<>(needed);
        Integer firstY=null;
        Verdict latest=Verdict.CAVE;
        // Deterministic centre-out spiral-like squares; prevents needing a
        // flawless 5x5 platform for only 2 people standing on a forest canopy.
        for(int ring=0;ring<=radius;ring++)
            for(int dx=-ring;dx<=ring;dx++)
                for(int dz=-ring;dz<=ring;dz++){
                    if(Math.max(Math.abs(dx),Math.abs(dz))!=ring)continue;
                    int px=x+dx,pz=z+dz;
                    Verdict check=checkColumn(world,px,pz,reservations);
                    if(check!=Verdict.SAFE){
                        if(check==Verdict.NOT_READY||check==Verdict.UNLOADED)
                            return new Scan(check,List.of());
                        latest=check;
                        continue;
                    }
                    int y=world.getHighestBlockYAt(px,pz,HeightMap.MOTION_BLOCKING);
                    // Participants land close together, without deep drops.
                    if(firstY!=null&&Math.abs((long)y-firstY)>4){
                        latest=Verdict.CLIFF;
                        continue;
                    }
                    if(firstY==null)firstY=y;
                    safe.add(new Location(world,px+.5,y+1,pz+.5));
                    if(safe.size()==needed)
                        return new Scan(Verdict.SAFE,collectLocations?
                                List.copyOf(safe):List.of());
                }
        return new Scan(latest,List.of());
    }

    private Verdict checkColumn(World world,int x,int z,List<PlotRules.Box> reserved){
        if(!world.isChunkLoaded(x>>4,z>>4))return Verdict.UNLOADED;
        WorldBorder border=world.getWorldBorder();
        Location center=border.getCenter();
        double half=border.getSize()/2.0-4.0;
        if(half<=0||Math.abs(x+.5-center.getX())>half||
                Math.abs(z+.5-center.getZ())>half)
            return Verdict.WORLD_BORDER;

        // MOTION_BLOCKING includes leaf canopies. NO_LEAVES picked a trunk/soil
        // below the canopy, where headroom was blocked on most natural terrain.
        int floorY=world.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING);
        if(floorY<=world.getMinHeight()+1||floorY+4>=world.getMaxHeight())
            return Verdict.CAVE;
        Location feet=new Location(world,x+.5,floorY+1,z+.5);
        var spawn=regions.mainSpawn();
        if((spawn!=null&&spawn.contains(world.getUID(),x,z))
                ||regions.inHalo(feet))return Verdict.SPAWN;
        Location worldSpawn=world.getSpawnLocation();
        if(Math.abs(x-worldSpawn.getBlockX())<=48&&
                Math.abs(z-worldSpawn.getBlockZ())<=48)return Verdict.SPAWN;
        if(regions.at(feet)!=null||regions.protectedLocation(feet,RegionFlag.INTERACT))
            return Verdict.REGION;
        if(plots.at(feet)!=null||
                reserved.stream().anyMatch(box->box.contains(x+.5,z+.5)))
            return Verdict.PLOT;

        Block floor=world.getBlockAt(x,floorY,z);
        if(!RtpFloorPolicy.safe(floor.getType().name(),floor.getType().isSolid()))
            return Verdict.UNSAFE_FLOOR;
        if(floor.getBlockData() instanceof Waterlogged wet&&wet.isWaterlogged())
            return Verdict.HAZARD;
        for(int dy=1;dy<=3;dy++){
            Block air=world.getBlockAt(x,floorY+dy,z);
            if(!RtpCoverPolicy.safe(air.getType().name(),air.isPassable()))
                return Verdict.BLOCKED;
        }
        return Verdict.SAFE;
    }
}
