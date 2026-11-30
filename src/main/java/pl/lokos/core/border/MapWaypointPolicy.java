package pl.lokos.core.border;

/** Announce approach before crossing the sector, then arrival; never award an NPC objective. */
public final class MapWaypointPolicy {
    public static final int APPROACH_BLOCKS=192;
    private MapWaypointPolicy(){}
    public enum Notice { NONE, APPROACH, ARRIVAL }
    public static Notice notice(long distance,boolean inside,boolean approached,boolean arrived){
        if(inside&&!arrived)return Notice.ARRIVAL;
        if(!inside&&distance>0&&distance<=APPROACH_BLOCKS&&!approached&&!arrived)return Notice.APPROACH;
        return Notice.NONE;
    }
    public static boolean validSector(int x,int z,AtlasProjection projection){
        return AtlasProjection.index(x,z)>=0&&projection.contains(x,z);
    }
}
