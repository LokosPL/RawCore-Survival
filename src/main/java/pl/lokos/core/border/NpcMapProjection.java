package pl.lokos.core.border;

/** North-up atlas pixels on a three-block, cardinal world-space plane. No Bukkit or world reads. */
final class NpcMapProjection {
    static final int SIDE=384;
    record Facing(int x,int z){
        static Facing towards(double dx,double dz){
            return Math.abs(dx)>Math.abs(dz)?new Facing(dx<0?-1:1,0):new Facing(0,dz<0?-1:1);
        }
        int protocolDirection(){return x==1?5:x==-1?4:z==1?3:2;}
        static Facing yaw(float yaw){
            return switch(Math.floorMod(Math.round(yaw/90f),4)){
                case 0->new Facing(0,1);case 1->new Facing(-1,0);
                case 2->new Facing(0,-1);default->new Facing(1,0);
            };
        }
    }
    record Hit(int x,int y,double distance){}
    private NpcMapProjection(){}

    static Hit hit(double cx,double cy,double cz,Facing face,
                   double ox,double oy,double oz,double dx,double dy,double dz,double max){
        if(!Double.isFinite(cx+cy+cz+ox+oy+oz+dx+dy+dz+max)||max<=0)return null;
        double denominator=dx*face.x()+dz*face.z();
        if(denominator>=-1e-7)return null; // A hanging map has a front, not a second mirrored back.
        double distance=((cx-ox)*face.x()+(cz-oz)*face.z())/denominator;
        if(distance<0||distance>max)return null;
        double right=(ox+dx*distance-cx)*face.z()-(oz+dz*distance-cz)*face.x();
        double up=oy+dy*distance-cy;
        if(right< -1.5||right>=1.5||up<=-1.5||up>1.5)return null;
        int px=(int)Math.floor((right+1.5)*128),py=(int)Math.floor((1.5-up)*128);
        return new Hit(px,py,distance);
    }
}
