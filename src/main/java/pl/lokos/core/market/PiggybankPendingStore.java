package pl.lokos.core.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Crash-safe local draw intent. Never credits MONEY: SQL remains authoritative.
 * Preserve the chosen winner/cutoff over restarts until the UNIQUE daily SQL
 * payment is positively reconciled. A malformed journal blocks new draws.
 */
public final class PiggybankPendingStore {
    public record Pending(String day,UUID winner,String name,int participants,long cutoff){
        public Pending{
            if(day==null||!day.matches("\\d{4}-\\d{2}-\\d{2}")||
                    winner==null||name==null||name.isBlank()||name.length()>32||
                    participants<1||participants>100_000||cutoff<=0)
                throw new IllegalArgumentException("Invalid piggybank draw intent");
        }
    }
    private final Path path;
    public PiggybankPendingStore(Path path){
        this.path=Objects.requireNonNull(path);
    }
    public Optional<Pending> load() throws IOException{
        if(!Files.exists(path))return Optional.empty();
        try{
            JsonObject json=JsonParser.parseString(Files.readString(path,StandardCharsets.UTF_8))
                    .getAsJsonObject();
            return Optional.of(new Pending(
                    json.get("day").getAsString(),
                    UUID.fromString(json.get("winner").getAsString()),
                    json.get("name").getAsString(),
                    json.get("participants").getAsInt(),
                    json.get("cutoff").getAsLong()));
        }catch(RuntimeException invalid){
            throw new IOException("Invalid pending draw journal: "+path,invalid);
        }
    }
    public void save(Pending pending) throws IOException{
        Objects.requireNonNull(pending);
        Files.createDirectories(path.getParent());
        JsonObject json=new JsonObject();
        json.addProperty("day",pending.day());
        json.addProperty("winner",pending.winner().toString());
        json.addProperty("name",pending.name());
        json.addProperty("participants",pending.participants());
        json.addProperty("cutoff",pending.cutoff());
        Path tmp=path.resolveSibling(path.getFileName()+".tmp");
        Files.writeString(tmp,json.toString(),StandardCharsets.UTF_8);
        try{
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }catch(AtomicMoveNotSupportedException unsupported){
            Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);
        }
    }
    public void clear() throws IOException{
        Files.deleteIfExists(path);
    }
}
