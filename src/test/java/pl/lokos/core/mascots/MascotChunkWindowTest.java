package pl.lokos.core.mascots;

import org.bukkit.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class MascotChunkWindowTest {
    final UUID id=UUID.randomUUID();
    final World world=(World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},(p,m,a)->{
        if(m.getName().equals("getUID"))return id;throw new AssertionError("Chunk planning must not access or load the world: "+m.getName());
    });
    @Test void modelAndProbeNeighbourIsRequestedBeforeTheActorReachesTheBorder(){
        var keys=MascotChunks.requiredChunks(new Location(world,14.5,65,8),new Location(world,35.5,65,8));
        assertTrue(keys.contains(new MascotChunks.Key(id,0,0)));assertTrue(keys.contains(new MascotChunks.Key(id,1,0)));
        assertTrue(keys.contains(new MascotChunks.Key(id,2,0)));assertTrue(keys.size()<=8);
    }
    @Test void planningMarginCoversAllProbeCornersIncludingNegativeCoordinates(){
        for(double x=-33;x<=33;x+=.5){
            var at=new Location(world,x,65,x);var keys=MascotChunks.requiredChunks(at,at);
            for(double dx:new double[]{-2.44,2.44})for(double dz:new double[]{-2.44,2.44})
                assertTrue(keys.contains(new MascotChunks.Key(id,((int)Math.floor(x+dx))>>4,((int)Math.floor(x+dz))>>4)));
            assertTrue(keys.size()<=4);
        }
    }
}
