package pl.lokos.core.pass;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class InboxLoadQueueTest {
    @Test void rapidNavigationSharesOneReadAndUsesTheLatestPage(){
        var queue=new InboxLoadQueue<Integer>();UUID owner=UUID.randomUUID();int reads=0;
        for(int page=0;page<100;page++)if(queue.offer(owner,page))reads++;
        assertEquals(1,reads);assertEquals(99,queue.complete(owner));assertNull(queue.complete(owner));
        assertTrue(queue.offer(owner,3));assertEquals(3,queue.complete(owner));
    }
    @Test void preparationCommitDuringAnOldSnapshotRequiresExactlyOneFreshRead(){
        var queue=new InboxLoadQueue<Integer>();UUID owner=UUID.randomUUID();
        assertTrue(queue.offer(owner,0));queue.invalidate(owner);queue.invalidate(owner);
        assertFalse(queue.offer(owner,1));assertTrue(queue.needsReload(owner));assertFalse(queue.needsReload(owner));
        assertEquals(1,queue.complete(owner));assertTrue(queue.offer(owner,1));
        assertFalse(queue.needsReload(owner));assertEquals(1,queue.complete(owner));
    }
    @Test void playersDoNotSharePendingPages(){
        var queue=new InboxLoadQueue<Integer>();UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        assertTrue(queue.offer(a,1));assertTrue(queue.offer(b,2));queue.invalidate(a);
        assertFalse(queue.needsReload(b));assertEquals(2,queue.complete(b));assertTrue(queue.needsReload(a));assertEquals(1,queue.complete(a));
    }
}
