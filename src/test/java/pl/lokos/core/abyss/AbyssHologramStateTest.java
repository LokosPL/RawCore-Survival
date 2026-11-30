package pl.lokos.core.abyss;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AbyssHologramStateTest {
    private final UUID world=UUID.fromString("88888888-7777-6666-5555-444444444444");

    @Test void positionsKeepExactWorldUuid(){
        var position=new AbyssHologramService.Position(world,10.5,66.3,-81.7);
        assertEquals(world,position.world());
        assertEquals(-81.7,position.z());
    }

    @Test void coordinatesMustBeFiniteAndInBounds(){
        assertThrows(IllegalArgumentException.class,
                ()->new AbyssHologramService.Position(world,Double.NaN,70,0));
        assertThrows(IllegalArgumentException.class,
                ()->new AbyssHologramService.Position(world,0,Double.POSITIVE_INFINITY,0));
        assertThrows(IllegalArgumentException.class,
                ()->new AbyssHologramService.Position(world,40_000_000,70,0));
        assertThrows(IllegalArgumentException.class,
                ()->new AbyssHologramService.Position(world,0,9000,0));
    }

    @Test void locationsCannotBeMutatedAfterSqlSnapshot(){
        var position=new AbyssHologramService.Position(world,0,80,0);
        var state=new AbyssHologramService.Definitions(Map.of("abcd1234",position));
        state.validate();
        assertThrows(UnsupportedOperationException.class,
                ()->state.holograms().clear());
    }

    @Test void primaryPlacementKeepsTheSameId() {
        Map<String,AbyssHologramService.Position> stored=new HashMap<>();
        String primary=AbyssHologramService.primaryId(stored);
        stored.put(primary,new AbyssHologramService.Position(world,3,75,4));
        assertEquals(primary,AbyssHologramService.primaryId(stored));
        stored.put(AbyssHologramService.primaryId(stored),
                new AbyssHologramService.Position(world,8,75,9));
        assertEquals(1,stored.size(),"Repeated /otchlan hologram ustaw must relocate, not duplicate");
        assertEquals(8,stored.get(primary).x());
    }

    @Test void oldHologramIsReusedInsteadOfDuplicated() {
        var old=new AbyssHologramService.Position(world,1,70,1);
        Map<String,AbyssHologramService.Position> stored=new HashMap<>(Map.of("cafebabe",old));
        String id=AbyssHologramService.primaryId(stored);
        assertEquals("cafebabe",id);
        stored.put(id,new AbyssHologramService.Position(world,15,90,15));
        assertEquals(1,stored.size());
    }

    @Test void preferredPrimaryIdWinsWhenOtherHologramsExist() {
        Map<String,AbyssHologramService.Position> stored=new HashMap<>();
        stored.put("cafebabe",new AbyssHologramService.Position(world,1,70,1));
        String id=AbyssHologramService.primaryId(Map.of());
        stored.put(id,new AbyssHologramService.Position(world,2,75,2));
        assertEquals(id,AbyssHologramService.primaryId(stored));
    }

    @Test void invalidHologramIdAndCapAreRejected(){
        var position=new AbyssHologramService.Position(world,0,80,0);
        assertThrows(IllegalArgumentException.class,
                ()->new AbyssHologramService.Definitions(Map.of("bad-id",position))
                        .validate());
        Map<String,AbyssHologramService.Position> tooMany=new HashMap<>();
        for(int i=0;i<65;i++)tooMany.put(String.format("%08x",i),position);
        assertThrows(IllegalArgumentException.class,
                ()->new AbyssHologramService.Definitions(tooMany).validate());
    }
}
