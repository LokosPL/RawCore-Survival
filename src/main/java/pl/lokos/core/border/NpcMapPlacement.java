package pl.lokos.core.border;

import java.util.*;
import java.util.function.Predicate;

/** Bounded search for a floating map on the viewer's side of a cliff, never behind the viewer. */
final class NpcMapPlacement {
    private static final int[] RISE={0,-1,1,2,4,6,8,12,16,24,32};
    private static final int[] SIDE={0,-1,1,-2,2};
    record Anchor(double x,double y,double z,NpcMapProjection.Facing facing,double cost){}
    private NpcMapPlacement(){}
    static Anchor find(double npcX,double npcY,double npcZ,double eyeX,double eyeZ,
                       NpcMapProjection.Facing facing,int minHeight,int maxHeight,Predicate<Anchor> visible){
        double x=Math.floor(npcX)+.5,y=Math.floor(npcY)+5.5,z=Math.floor(npcZ)+.5;
        double normal=(eyeX-x)*facing.x()+(eyeZ-z)*facing.z();
        // Vanilla puts the frame 15/32 behind its hanging-block centre. Keep its face ahead of the eyes.
        int furthest=(int)Math.floor(Math.clamp(normal+.46875-.25,0,12));
        List<Anchor> candidates=new ArrayList<>();
        for(int offset=0;offset<=furthest;offset++)for(int rise:RISE)for(int side:SIDE){
            double cy=y+rise;if(cy-1.5<npcY+3.75||cy-1.5<minHeight||cy+1.5>=maxHeight)continue;
            candidates.add(new Anchor(x+facing.x()*offset+facing.z()*side,cy,
                    z+facing.z()*offset-facing.x()*side,facing,offset*offset+side*side*4+rise*rise*.65));
        }
        candidates.sort(Comparator.comparingDouble(Anchor::cost));
        for(Anchor candidate:candidates)if(visible.test(candidate))return candidate;
        return null;
    }
    /** The plain position straight above the NPC hologram, used when no candidate passes any test. */
    static Anchor fallback(double npcX,double npcY,double npcZ,NpcMapProjection.Facing facing,int minHeight,int maxHeight){
        double y=Math.floor(npcY)+5.5;
        y=Math.max(minHeight+1.5,Math.min(maxHeight-2,y));
        return new Anchor(Math.floor(npcX)+.5,Math.floor(y)+.5,Math.floor(npcZ)+.5,facing,Double.MAX_VALUE);
    }
}
