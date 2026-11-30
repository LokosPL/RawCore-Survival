package pl.lokos.core.anticheat;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class DupeRegistryTest {
    private static DupeRegistry.Held h(UUID p,String place,String uid){return new DupeRegistry.Held(p,place,uid);}
    @Test void singleCopyIsNeverADuplicate(){
        var r=new DupeRegistry();UUID a=UUID.randomUUID();
        assertTrue(r.scan(List.of(h(a,"INV:1","s:x"),h(a,"INV:2","s:y"))).isEmpty());
    }
    @Test void secondCopyInTheSameInventoryIsRemoved(){
        var r=new DupeRegistry();UUID a=UUID.randomUUID();
        var d=r.scan(List.of(h(a,"INV:1","s:x"),h(a,"ENDER:4","s:x")));
        assertEquals(1,d.size());assertEquals("ENDER:4",d.get(0).place());
    }
    @Test void currentOwnerKeepsItAndTheOtherPlayersCopyIsRemoved(){
        var r=new DupeRegistry();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        r.scan(List.of(h(a,"INV:1","s:x")));
        var d=r.scan(List.of(h(b,"INV:9","s:x"),h(a,"INV:1","s:x")));
        assertEquals(1,d.size());assertEquals(b,d.get(0).player());
    }
    @Test void legitimateTransferDoesNotFlag(){
        var r=new DupeRegistry();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        r.scan(List.of(h(a,"INV:1","s:x")));
        assertTrue(r.scan(List.of(h(b,"INV:2","s:x"))).isEmpty()); // A oddał, B ma, nikt inny nie trzyma
        var d=r.scan(List.of(h(a,"INV:1","s:x"),h(b,"INV:2","s:x"))); // teraz B jest właścicielem
        assertEquals(a,d.get(0).player());
    }
    @Test void forgetReleasesOwnershipOnQuit(){
        var r=new DupeRegistry();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        r.scan(List.of(h(a,"INV:1","s:x")));r.forget(a);
        assertTrue(r.scan(List.of(h(b,"INV:2","s:x"))).isEmpty());
    }
}
