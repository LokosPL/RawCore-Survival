package pl.lokos.core.journey.comet;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
/** One projectile produces one durable hit per encounter attempt, even across Bukkit callbacks. */
public final class CometActionIds {
    private CometActionIds(){}
    public static UUID projectile(UUID attempt,UUID projectile){return UUID.nameUUIDFromBytes(("comet:projectile:"+Objects.requireNonNull(attempt)+":"+Objects.requireNonNull(projectile)).getBytes(StandardCharsets.UTF_8));}
}
