package pl.lokos.core.anticheat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Czysta logika wykrywania skopiowanych przedmiotów specjalnych (bez Bukkita, tylko wątek serwera).
 * Każdy przedmiot ma unikalny identyfikator (uid). Jeśli ten sam uid występuje w dwóch miejscach naraz,
 * zostaje jedna kopia, a pozostałe są duplikatami do usunięcia.
 * Zasady: zostaje kopia obecnego właściciela; jeśli właściciel jej nie ma, zostaje pierwsza znaleziona.
 */
public final class DupeRegistry {
    /** Gdzie leży przedmiot: gracz oraz miejsce, np. "INV:12" albo "ENDER:3". */
    public record Held(UUID player,String place,String uid) {}
    private final Map<String,UUID> owners=new HashMap<>();

    /** Zwraca kopie do usunięcia. Kolejność wejścia ma znaczenie: pierwszy wpis jest preferowany. */
    public List<Held> scan(List<Held> all){
        Map<String,List<Held>> byUid=new LinkedHashMap<>();
        for(Held h:all)byUid.computeIfAbsent(h.uid(),k->new ArrayList<>()).add(h);
        List<Held> duplicates=new ArrayList<>();
        for(var entry:byUid.entrySet()){
            List<Held> group=entry.getValue();
            UUID owner=owners.get(entry.getKey());
            Held keep=group.get(0);
            if(owner!=null)for(Held h:group)if(h.player().equals(owner)){keep=h;break;}
            owners.put(entry.getKey(),keep.player());
            for(Held h:group)if(h!=keep)duplicates.add(h);
        }
        return duplicates;
    }
    public void forget(UUID player){owners.values().removeIf(player::equals);}
    public int tracked(){return owners.size();}
    public void clear(){owners.clear();}
}
