package pl.lokos.core.pass;

import java.util.*;

/** Main-thread single flight: repeated GUI requests share one SQL snapshot; latest page wins. */
final class InboxLoadQueue<T> {
    private final Map<UUID,T> pending=new HashMap<>();
    private final Set<UUID> invalidated=new HashSet<>();
    void invalidate(UUID owner){if(pending.containsKey(owner))invalidated.add(owner);}
    boolean needsReload(UUID owner){return invalidated.remove(owner);}
    boolean offer(UUID owner,T request){return pending.put(owner,Objects.requireNonNull(request))==null;}
    T complete(UUID owner){return pending.remove(owner);}
}
