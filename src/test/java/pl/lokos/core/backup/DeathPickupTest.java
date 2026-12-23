package pl.lokos.core.backup;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DeathPickupTest {
    private static String[][] inventory(String... storage){
        return new String[][]{Arrays.copyOf(storage,4),new String[2],new String[1]};
    }
    private static boolean empty(String item){return item==null;}

    @Test void savedItemsKeepTheirSlotsAndNothingThePlayerHasIsLost(){
        String[][] now={{"jabłko",null,"chleb",null,null},{"nowy hełm",null},{null}};
        String[][] saved={{"miecz","łuk",null,null,null},{"stary hełm","buty"},{"tarcza"}};
        assertTrue(InventoryMerge.into(now,saved,DeathPickupTest::empty));
        assertArrayEquals(new String[]{"jabłko","łuk","chleb","miecz","stary hełm"},now[0]);
        assertArrayEquals(new String[]{"nowy hełm","buty"},now[1]);
        assertArrayEquals(new String[]{"tarcza"},now[2]);
    }
    @Test void withoutRoomNothingIsAccepted(){
        String[][] now=inventory("a","b","c",null),saved=inventory("d","e",null,null);
        assertFalse(InventoryMerge.into(now,saved,DeathPickupTest::empty));
    }
    @Test void aPickupOpensByItselfAndEnds(){
        var pickup=new DeathPickupState.Pickup(UUID.randomUUID().toString(),"Gracz",1000,5000,9000,true,DeathHeadReason.CHUNK);
        assertFalse(pickup.open(4999));assertTrue(pickup.active(4999));
        assertTrue(pickup.open(5000));assertFalse(pickup.open(9000));
        assertTrue(pickup.opened(2000,DeathHeadReason.LIMIT).open(2000));
        UUID death=UUID.randomUUID();
        var state=new DeathPickupState().with(death,pickup);
        state.validate();
        assertSame(state,state.withoutExpired(8999));
        assertNull(state.withoutExpired(9000).pickup(death));
    }
    @Test void historyKeepsOnlyTheNewestCases(){
        var state=new DeathPickupState();
        for(int i=0;i<DeathPickupState.MAX_CASES+20;i++)state=state.noted(new UUID(0,i),
                new DeathPickupState.Case("x","Gracz",i,"world",0,0,0,DeathHeadReason.LIMIT,1,"odbiór na spawnie"));
        assertEquals(DeathPickupState.MAX_CASES,state.cases().size());
        assertFalse(state.cases().containsKey(new UUID(0,0).toString()));
    }
}
