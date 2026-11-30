package pl.lokos.core.crates;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import static org.junit.jupiter.api.Assertions.*;

class AfkSlimeSurfaceTest {
    private World world(boolean loaded,int slimeX,int slimeZ){
        return (World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},(p,m,a)->switch(m.getName()){
            case "getMinHeight"->-64;
            case "getMaxHeight"->320;
            case "isChunkLoaded"->loaded;
            case "getBlockAt"->{
                assertTrue(loaded,"no chunk reads when unloaded");
                int x=(int)a[0],y=(int)a[1],z=(int)a[2];
                yield Proxy.newProxyInstance(Block.class.getClassLoader(),new Class<?>[]{Block.class},(b,bm,ba)->switch(bm.getName()){
                    case "getType"->y==64&&x==slimeX&&z==slimeZ?Material.SLIME_BLOCK:Material.STONE;
                    case "getBoundingBox"->new BoundingBox(x,y,z,x+1,y+1,z+1);
                    default->throw new UnsupportedOperationException(bm.getName());
                });
            }
            default->throw new UnsupportedOperationException(m.getName());
        });
    }
    private boolean surface(World world,double x,double y,double z){
        return AfkSlimeSurface.supports(new Location(world,x,y,z),new BoundingBox(x-.3,y,z-.3,x+.3,y+1.8,z+.3));
    }
    @Test void serverSurfaceSupportsLandingAndFootprintAcrossEdge(){
        World w=world(true,0,0);
        assertTrue(surface(w,.5,65,.5));
        assertTrue(surface(w,1.1,65,.5),"centre is over stone, but feet still touch slime");
        assertTrue(surface(w,.5,65.04,.5),"small landing/packet rounding gap");
        assertFalse(surface(w,1.31,65,.5));
        assertFalse(surface(w,.5,65.2,.5));
        assertFalse(surface(w,.5,64.9,.5));
        assertFalse(surface(w,.5,66,.5));
    }
    @Test void negativeCoordinatesAndUnloadedChunksAreHandled(){
        assertTrue(surface(world(true,-1,-1),-.5,65,-.5));
        assertFalse(surface(world(false,0,0),.5,65,.5));
    }
    @Test void fallingOrRisingPlayerCannotBeAcceleratedAgain(){
        assertFalse(AfkSlimeBouncePolicy.shouldBounce(true,true,true,true,false,-1,100,0));
        assertFalse(AfkSlimeBouncePolicy.shouldBounce(true,true,true,true,false,.29,100,0));
        assertFalse(AfkSlimeBouncePolicy.shouldBounce(true,true,true,true,false,Double.NaN,100,0));
        assertTrue(AfkSlimeBouncePolicy.shouldBounce(true,true,true,true,false,-.0784,100,0));
    }
}
