package pl.lokos.core.backup;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Main-thread, TTL-bounded tombstones for death heads already reserved in SQL.
 * A late callback must not recreate a claimable presentation even after
 * the SQL presentation row is deleted successfully.
 */
public final class DeathRemainsTombstones {
    private final Map<UUID,Long> until=new HashMap<>();

    public void hide(UUID death,long expiresAt){
        Objects.requireNonNull(death);
        if(expiresAt<=0)throw new IllegalArgumentException("Invalid expiry");
        until.merge(death,expiresAt,Math::max);
    }

    public boolean hidden(UUID death,long now){
        return until.getOrDefault(Objects.requireNonNull(death),0L)>now;
    }

    public void prune(long now){
        until.entrySet().removeIf(entry->entry.getValue()<=now);
    }

    public int size(){return until.size();}
}
