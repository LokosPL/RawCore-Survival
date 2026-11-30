package pl.lokos.core.region;

/** Viewer hysteresis avoids pop-in when someone crosses the old 48-block threshold. */
public final class SpawnTrailPresence {
    private long lastViewer;
    public SpawnTrailPresence(long tick){lastViewer=tick;}
    public boolean retain(boolean viewer,boolean loaded,long tick){
        if(viewer)lastViewer=tick;
        return loaded&&(viewer||tick-lastViewer<1200);
    }
}
