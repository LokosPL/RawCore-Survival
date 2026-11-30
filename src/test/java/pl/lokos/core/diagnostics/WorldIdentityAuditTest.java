package pl.lokos.core.diagnostics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import pl.lokos.core.diagnostics.WorldIdentityAudit.Entry;

class WorldIdentityAuditTest {
    @Test void sameWorldIsQuietAndEveryRealChangeIsNamed(){
        var before=new Entry("a","/w/dimensions/minecraft/otchlan_nether",40);
        assertNull(WorldIdentityAudit.change(before,new Entry("a","/w/dimensions/minecraft/otchlan_nether",44)));
        assertNull(WorldIdentityAudit.change(null,before),"First start only remembers the world");
        assertTrue(WorldIdentityAudit.change(before,new Entry("b",before.path(),40)).contains("UUID a → b"));
        assertTrue(WorldIdentityAudit.change(before,new Entry("a","/other",40)).contains("folder"));
        assertTrue(WorldIdentityAudit.change(before,new Entry("a",before.path(),3)).contains("pliki regionów 40 → 3"));
        assertNull(WorldIdentityAudit.change(new Entry("a","/x",2),new Entry("a","/x",0)),"Tiny worlds do not raise region alarms");
    }
}
