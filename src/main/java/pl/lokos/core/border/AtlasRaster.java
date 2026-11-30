package pl.lokos.core.border;

import java.util.BitSet;
import java.util.Map;

/** Rasterization never reads players, entities, plots, biomes or the live Bukkit world. */
public final class AtlasRaster {
    private AtlasRaster(){}
    public static byte[] draw(AtlasProjection projection,BitSet discovered,Map<Long,byte[]> terrain,byte fog,byte missing){
        byte[] pixels=new byte[AtlasProjection.PIXELS*AtlasProjection.PIXELS];
        // Discovery is per sector (256 blocks); terrain colours are stored per 128-block cell (8 × 8 chunks).
        int[] sectorsX=new int[AtlasProjection.PIXELS],cellsX=new int[AtlasProjection.PIXELS],sampleX=new int[AtlasProjection.PIXELS];
        boolean[] centreX=new boolean[AtlasProjection.PIXELS];
        for(int x=0;x<AtlasProjection.PIXELS;x++){
            int wx=(int)Math.floor(projection.x(x));sectorsX[x]=Sectors.ofBlock(wx);cellsX[x]=Sectors.cellOfBlock(wx);sampleX[x]=Math.floorMod(wx,Sectors.CELL)/16;
            centreX[x]=x==centrePixel(sectorsX[x],projection.minX(),projection.maxX());
        }
        // Keep the same map-palette base colour, changing only its brightness variant.
        int palette=Byte.toUnsignedInt(fog),shade=palette&3;
        byte dot=(byte)((palette&~3)|switch(shade){case 0->1;case 1->2;case 2->1;default->0;});
        // Sector borders as thin darker lines once a sector is wide enough on the map (16+ px).
        boolean grid=(projection.maxX()-projection.minX())/AtlasProjection.PIXELS<=Sectors.SIZE/16.0;
        int previousRow=Integer.MIN_VALUE;
        for(int y=0;y<AtlasProjection.PIXELS;y++){
            int wz=(int)Math.floor(projection.z(y)),sz=Sectors.ofBlock(wz),cz=Sectors.cellOfBlock(wz),localZ=Math.floorMod(wz,Sectors.CELL)/16;
            boolean centreZ=y==centrePixel(sz,projection.minZ(),projection.maxZ());
            boolean edgeZ=grid&&y>0&&sz!=previousRow;previousRow=sz;
            for(int x=0;x<AtlasProjection.PIXELS;x++){
                int sx=sectorsX[x],index=AtlasProjection.index(sx,sz);
                byte color=fog;
                if(index>=0&&discovered.get(index)){
                    byte[] tile=terrain.get(TerrainAtlasRepository.key(cellsX[x],cz));
                    color=tile==null?missing:tile[localZ*8+sampleX[x]];
                    if(color==0)color=missing;
                }else if(centreX[x]&&centreZ)color=dot;
                if(grid&&(edgeZ||x>0&&sectorsX[x]!=sectorsX[x-1])&&color!=0)color=(byte)((Byte.toUnsignedInt(color)&~3)|3);
                pixels[y*AtlasProjection.PIXELS+x]=color;
            }
        }
        return pixels;
    }
    /** One pixel at the visible centre of a sector; clipping keeps edge cells on the same continuous map. */
    private static int centrePixel(int sector,double minimum,double maximum){
        double from=Math.max(minimum,sector*(double)Sectors.SIZE),to=Math.min(maximum,(sector+1)*(double)Sectors.SIZE);
        return Math.clamp((int)Math.floor(((from+to)/2-minimum)*AtlasProjection.PIXELS/(maximum-minimum)),0,AtlasProjection.PIXELS-1);
    }
}
