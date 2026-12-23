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
    /** How far above the death a head may stand: a river bank or a pit edge is reachable, a tower is not. */
    static final int UP=4;
    public enum Cell {AIR,SOLID,DANGER,UNLOADED}
    @FunctionalInterface public interface Probe {
        Cell at(int x,int y,int z);
        /** Height of the walkable top of a SOLID block at this point: 0.5 on a bottom slab, 1 on a full block. */
        default double top(int x,int y,int z,double px,double pz){return 1;}
    }
    public record Point(double x,double y,double z){}
    /** {@code unloaded}: some cells could not be checked, so a later try may still find a place. */
    public record Result(Optional<Point> point,boolean unloaded){}

    public static Optional<Point> find(double x,double y,double z,int radius,
                                      int minY,int maxY,Probe probe){
        return search(x,y,z,radius,minY,maxY,probe).point();
    }
    public static Result search(double x,double y,double z,int radius,int minY,int maxY,Probe source){
        Objects.requireNonNull(source);
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)
                ||radius<0||radius>16||minY>=maxY)return new Result(Optional.empty(),false);
        int ox=(int)Math.floor(x),oz=(int)Math.floor(z);
        int originY=Math.min((int)Math.floor(y),maxY-1);
        if(originY<=minY)return new Result(Optional.empty(),false);
        Scan scan=new Scan(source,x,y,z,minY,maxY);
        // Exact death coordinates win over the nearest cell centre.
        if(scan.cell(ox,originY,oz)==Cell.AIR&&scan.cell(ox,originY-1,oz)==Cell.SOLID){
            double top=source.top(ox,originY-1,oz,x,z);
            if(top>0&&top<=1)return new Result(Optional.of(new Point(x,top==1?y:originY-1+top,z)),false);
        }
        // Standing on a slab, stairs, carpet or snow: the feet are inside that block's own cell.
        if(scan.cell(ox,originY,oz)==Cell.SOLID&&scan.cell(ox,originY+1,oz)==Cell.AIR){
            double top=source.top(ox,originY,oz,x,z);
            if(top>0&&top<1)return new Result(Optional.of(new Point(x,originY+top,z)),false);
        }
        // Open space above the victim (air or water, never stone) limits how high a neighbour may be,
        // so the search climbs out of a pond or a pit but never through a ceiling.
        int climb=0;
        // Buried in a full block there is no open way up at all.
        boolean buried=scan.cell(ox,originY,oz)==Cell.UNLOADED
                ||scan.cell(ox,originY,oz)==Cell.SOLID&&source.top(ox,originY,oz,x,z)>=1;
        while(!buried&&climb<UP&&originY+climb+1<maxY){
            Cell above=scan.cell(ox,originY+climb+1,oz);
            if(above==Cell.SOLID||above==Cell.UNLOADED)break;
            climb++;
        }
        // Compare the actual 3D distance over ALL cells in the SQL radius.
        // A nearby side tunnel should beat a deep shaft directly below.
        for(int ring=0;ring<=radius;ring++){
            for(int dx=-ring;dx<=ring;dx++)for(int dz=-ring;dz<=ring;dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))!=ring)continue;
                int cx=ox+dx,cz=oz+dz;
                for(int cy=originY+1;cy<=originY+climb;cy++)
                    if(scan.cell(cx,cy,cz)==Cell.AIR&&scan.cell(cx,cy-1,cz)==Cell.SOLID)scan.offer(cx,cy-1,cz);
                for(int cy=originY;cy>minY;cy--){
                    Cell here=scan.cell(cx,cy,cz);
                    // A solid ceiling is not a tunnel to a cave below.
                    // Never search through stone: stay in reachable air in
                    // this column or continue to an adjacent column.
                    if(here!=Cell.AIR)break;
                    Cell under=scan.cell(cx,cy-1,cz);
                    if(under==Cell.UNLOADED||under==Cell.DANGER)break;
                    if(under!=Cell.SOLID)continue;
                    scan.offer(cx,cy-1,cz);
                    break; // first solid support descending
                }
            }
        }
        return new Result(Optional.ofNullable(scan.best),scan.best==null&&scan.unloaded);
    }
    private static final class Scan {
        private final Probe probe;private final double x,y,z;private final int minY,maxY;
        private boolean unloaded;private Point best;private double distance=Double.POSITIVE_INFINITY;
        private Scan(Probe probe,double x,double y,double z,int minY,int maxY){
            this.probe=probe;this.x=x;this.y=y;this.z=z;this.minY=minY;this.maxY=maxY;
        }
        private Cell cell(int cx,int cy,int cz){
            if(cy<minY||cy>=maxY)return Cell.DANGER;
            Cell cell=probe.at(cx,cy,cz);
            if(cell==Cell.UNLOADED)unloaded=true;
            return cell;
        }
        /** A head on top of the SOLID block {@code by}. Fences and walls are higher than a block: never a floor. */
        private void offer(int cx,int by,int cz){
            double px=cx+.5,pz=cz+.5,top=probe.top(cx,by,cz,px,pz);
            if(top<=0||top>1)return;
            double floor=by+top;
            double d=(px-x)*(px-x)+(pz-z)*(pz-z)+(floor-y)*(floor-y);
            if(d<distance){distance=d;best=new Point(px,floor,pz);}
        }
    }
}
