package pl.lokos.core.mascots;

import org.bukkit.Location;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import static org.junit.jupiter.api.Assertions.*;

class MascotMovementGuardTest {
    Entity entity(){return (Entity)Proxy.newProxyInstance(Entity.class.getClassLoader(),new Class<?>[]{Entity.class},(p,m,a)->{
        if(m.getName().equals("getType"))return EntityType.PIG;
        throw new UnsupportedOperationException(m.getName());
    });}
    @Test void exactOwnedEntityCannotTeleportOrEnterAPortal(){
        Entity owned=entity();var guard=new MascotMovementGuard(e->e==owned);var at=new Location(null,0,65,0);
        var teleport=new EntityTeleportEvent(owned,at,at.clone().add(20,0,0));guard.teleport(teleport);assertTrue(teleport.isCancelled());
        var portal=new EntityPortalEvent(owned,at,at.clone().add(20,0,0),128,false,0);guard.portal(portal);assertTrue(portal.isCancelled());
    }
    @Test void ordinaryEntitiesAreUntouchedAndAnExistingCancellationIsNeverCleared(){
        Entity owned=entity(),ordinary=entity();var guard=new MascotMovementGuard(e->e==owned);var at=new Location(null,0,65,0);
        var teleport=new EntityTeleportEvent(ordinary,at,at);guard.teleport(teleport);assertFalse(teleport.isCancelled());
        teleport.setCancelled(true);guard.teleport(teleport);assertTrue(teleport.isCancelled());
    }
}
