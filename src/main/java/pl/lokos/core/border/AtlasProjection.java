package pl.lokos.core.border;

/** One continuous, north-up projection for all nine maps. Bounds are half-open. */
public record AtlasProjection(double minX,double minZ,double maxX,double maxZ) {
    public static final int PIXELS=384;
    /** Sector index range covering the 30 000-block hard cap: -59…58 for 256-block sectors. */
    public static final int MIN_SECTOR=Math.floorDiv(-15000,Sectors.SIZE),SIDE=Math.floorDiv(14999,Sectors.SIZE)-MIN_SECTOR+1;
    public AtlasProjection {
        if(!Double.isFinite(minX)||!Double.isFinite(minZ)||!Double.isFinite(maxX)||!Double.isFinite(maxZ)
                ||minX>=maxX||minZ>=maxZ||minX < -15000||minZ < -15000||maxX>15000||maxZ>15000)
            throw new IllegalArgumentException("Nieprawidłowy zasięg atlasu");
    }
    public static AtlasProjection of(double x,double z,double diameter){
        if(!Double.isFinite(diameter)||diameter<=0)throw new IllegalArgumentException("Nieprawidłowa granica");
        double half=Math.min(30000,diameter)/2;
        return new AtlasProjection(Math.max(-15000,x-half),Math.max(-15000,z-half),
                Math.min(15000,x+half),Math.min(15000,z+half));
    }
    public double x(int pixel){check(pixel);return minX+(pixel+0.5)*(maxX-minX)/PIXELS;}
    public double z(int pixel){check(pixel);return minZ+(pixel+0.5)*(maxZ-minZ)/PIXELS;}
    public int sectorX(int pixel){return Sectors.ofBlock(x(pixel));}
    public int sectorZ(int pixel){return Sectors.ofBlock(z(pixel));}
    public boolean contains(int x,int z){int s=Sectors.SIZE;return x*(long)s<Math.ceil(maxX)&&x*(long)s+s>Math.ceil(minX)
            &&z*(long)s<Math.ceil(maxZ)&&z*(long)s+s>Math.ceil(minZ);}
    public long sectors(){
        int s=Sectors.SIZE;
        return (long)(Math.floorDiv((int)Math.ceil(maxX)-1,s)-Math.floorDiv((int)Math.ceil(minX),s)+1)
                *(Math.floorDiv((int)Math.ceil(maxZ)-1,s)-Math.floorDiv((int)Math.ceil(minZ),s)+1);
    }
    /** Pixel column of a world X coordinate (may lie outside 0…383 when the point is off this map). */
    public double pixelX(double x){return (x-minX)*PIXELS/(maxX-minX);}
    public double pixelZ(double z){return (z-minZ)*PIXELS/(maxZ-minZ);}
    public static int index(int x,int z){
        if(x<MIN_SECTOR||z<MIN_SECTOR||x>=MIN_SECTOR+SIDE||z>=MIN_SECTOR+SIDE)return -1;
        return (z-MIN_SECTOR)*SIDE+x-MIN_SECTOR;
    }
    public static int sectorXFromIndex(int index){return index%SIDE+MIN_SECTOR;}
    public static int sectorZFromIndex(int index){return index/SIDE+MIN_SECTOR;}
    private static void check(int pixel){if(pixel<0||pixel>=PIXELS)throw new IllegalArgumentException("Piksel poza mapą");}
}
