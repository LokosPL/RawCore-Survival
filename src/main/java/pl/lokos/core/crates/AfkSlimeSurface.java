package pl.lokos.core.crates;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;

/** Server-side support under the whole footprint, including seams and block edges. */
public final class AfkSlimeSurface {
    private AfkSlimeSurface(){}
    public static boolean supports(Location feet,BoundingBox body){
        World world=feet.getWorld();
        if(world==null||!Double.isFinite(feet.getY()))return false;
        int y=(int)Math.floor(feet.getY()-.066);
        if(y<world.getMinHeight()||y>=world.getMaxHeight())return false;
        int minX=(int)Math.floor(body.getMinX()+.001),maxX=(int)Math.floor(body.getMaxX()-.001);
        int minZ=(int)Math.floor(body.getMinZ()+.001),maxZ=(int)Math.floor(body.getMaxZ()-.001);
        // A real player footprint is at most 2x2 blocks. Do not scan malformed boxes.
        if(maxX-minX>1||maxZ-minZ>1)return false;
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++){
            if(!world.isChunkLoaded(x>>4,z>>4))continue;
            var block=world.getBlockAt(x,y,z);
            if(block.getType()!=Material.SLIME_BLOCK)continue;
            var surface=block.getBoundingBox();
            double gap=feet.getY()-surface.getMaxY();
            if(gap>=-.001&&gap<=.065
                    &&surface.getMaxX()>body.getMinX()+.001&&surface.getMinX()<body.getMaxX()-.001
                    &&surface.getMaxZ()>body.getMinZ()+.001&&surface.getMinZ()<body.getMaxZ()-.001)return true;
        }
        return false;
    }
}
