package pl.lokos.core.backup;

import java.util.Objects;
import java.util.Optional;

/**
 * Deterministic, bounded, main-thread-only placement geometry.
 * Probe must NEVER load chunks. A one-block-tall tunnel is valid:
 * only the head's own cell and the block immediately below are tested.
 */
public final class DeathRemainsPlacement {
    private DeathRemainsPlacement(){}
    public enum Cell {AIR,SOLID,DANGER,UNLOADED}
    @FunctionalInterface public interface Probe {Cell at(int x,int y,int z);}
    public record Point(double x,double y,double z){}
    public static Optional<Point> find(double x,double y,double z,int radius,
                                      int minY,int maxY,Probe probe){
        Objects.requireNonNull(probe);
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)
                ||radius<0||radius>16||minY>=maxY)return Optional.empty();
        int ox=(int)Math.floor(x),oz=(int)Math.floor(z);
        int originY=Math.min((int)Math.floor(y),maxY-1);
        if(originY<=minY)return Optional.empty();
        // Exact death coordinates win over the nearest cell centre.
        if(probe.at(ox,originY,oz)==Cell.AIR
                &&probe.at(ox,originY-1,oz)==Cell.SOLID)
            return Optional.of(new Point(x,y,z));
        // Compare the actual 3D distance over ALL cells in the SQL radius.
        // A nearby side tunnel should beat a deep shaft directly below.
        Point best=null;double distance=Double.POSITIVE_INFINITY;
        for(int ring=0;ring<=radius;ring++){
            for(int dx=-ring;dx<=ring;dx++)for(int dz=-ring;dz<=ring;dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))!=ring)continue;
                int cx=ox+dx,cz=oz+dz;
                for(int cy=originY;cy>minY;cy--){
                    Cell here=probe.at(cx,cy,cz);
                    // A solid ceiling is not a tunnel to a cave below.
                    // Never search through stone: stay in reachable air in
                    // this column or continue to an adjacent column.
                    if(here==Cell.UNLOADED||here==Cell.DANGER||here==Cell.SOLID)break;
                    Cell under=probe.at(cx,cy-1,cz);
                    if(under==Cell.UNLOADED||under==Cell.DANGER)break;
                    if(under!=Cell.SOLID)continue;
                    double px=cx+.5,pz=cz+.5;
                    double d=(px-x)*(px-x)+(pz-z)*(pz-z)+(cy-y)*(cy-y);
                    if(d<distance){distance=d;best=new Point(px,cy,pz);}
                    break; // first solid support descending
                }
            }
        }
        return Optional.ofNullable(best);
    }
}
