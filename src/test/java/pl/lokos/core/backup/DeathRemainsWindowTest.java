package pl.lokos.core.backup;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DeathRemainsWindowTest {
    @Test void headsLastExactly180Seconds(){
        long deathAt=1_800_000L;
        long end=DeathRemainsWindow.expiresAt(deathAt);
        assertEquals(180_000L,end-deathAt);
        assertTrue(DeathRemainsWindow.visible(end,deathAt));
        assertTrue(DeathRemainsWindow.visible(end,end-1));
        assertFalse(DeathRemainsWindow.visible(end,end));
        assertFalse(DeathRemainsWindow.visible(end,end+1));
    }

    @Test void expirationRejectsInvalidAndOverflowingTimes(){
        assertThrows(IllegalArgumentException.class,()->DeathRemainsWindow.expiresAt(0));
        assertThrows(IllegalArgumentException.class,()->DeathRemainsWindow.expiresAt(-1));
        assertThrows(IllegalArgumentException.class,
                ()->DeathRemainsWindow.expiresAt(Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE,
                DeathRemainsWindow.expiresAt(Long.MAX_VALUE-180_000L));
    }

    @Test void persistDeathOwnerWorldAndSkinWithoutChangingSnapshot(){
        UUID death=UUID.randomUUID(),owner=UUID.randomUUID(),world=UUID.randomUUID();
        var saved=new DeathRemainsService.Remains(death,owner,"Steve",world,
                11.3,75.8,-9.5,DeathRemainsWindow.expiresAt(1000L),
                false,false,"dGV4dHVyZXM=",null);
        var state=new DeathRemainsService.Data(Map.of(death.toString(),saved));
        state.validate();
        assertEquals(death,state.entries().get(death.toString()).death());
        assertEquals(world,state.entries().get(death.toString()).world());
        assertEquals("dGV4dHVyZXM=",state.entries().get(death.toString()).skinTexture());
        assertThrows(UnsupportedOperationException.class,()->state.entries().clear());
    }

    @Test void corruptedKeysAndTooManyActiveEntriesAreRejected(){
        UUID owner=UUID.randomUUID(),world=UUID.randomUUID();
        var remain=new DeathRemainsService.Remains(UUID.randomUUID(),owner,
                "Player1",world,0,64,0,DeathRemainsWindow.expiresAt(1000),false,false,
                null,null);
        assertThrows(IllegalArgumentException.class,
                ()->new DeathRemainsService.Data(Map.of("wrong",remain)).validate());
        Map<String,DeathRemainsService.Remains> oversized=new HashMap<>();
        for(int i=0;i<97;i++){
            var id=UUID.randomUUID();
            oversized.put(id.toString(),new DeathRemainsService.Remains(
                    id,owner,"Player1",world,0,64,0,200_000,false,false,null,null));
        }
        assertThrows(IllegalArgumentException.class,
                ()->new DeathRemainsService.Data(oversized).validate());
    }

    @Test void keepInventoryNeverClaimsEscrowCustody(){
        UUID id=UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                ()->new DeathRemainsService.Remains(id,id,"Player1",id,
                        0,64,0,200_000,true,true,null,null));
        var kept=new DeathRemainsService.Remains(id,id,"Player1",id,
                0,64,0,200_000,false,true,null,null);
        assertTrue(kept.keepInventory());
        assertFalse(kept.escrowed());
    }

    @Test void suspiciousSkinAndCoordinatesAreRefused(){
        UUID id=UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                ()->new DeathCaptureListener.Skin("x".repeat(8193),null));
        assertThrows(IllegalArgumentException.class,
                ()->new DeathRemainsService.Remains(id,id,"Player1",id,
                        Double.NaN,64,0,200_000,false,false,null,null));
        assertThrows(IllegalArgumentException.class,
                ()->new DeathRemainsService.Remains(id,id,"Player1",id,
                        0,64,0,200_000,false,false,null,"orphan-signature"));
    }
}
