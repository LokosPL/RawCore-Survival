package pl.lokos.core.quests;

import org.junit.jupiter.api.Test;
import pl.lokos.core.economy.EconomyManager;
import static org.junit.jupiter.api.Assertions.*;

class TimberTraderFeedbackTest {
    @Test void insufficientMoneyShowsShortageNotSqlDiagnostic(){
        String message=TimberTrader.insufficientMessage(12_000,3_000);
        assertTrue(message.contains(EconomyManager.format(9_000)));
        assertTrue(message.contains("Brakuje"));
        assertFalse(message.contains("SQL"));
        assertFalse(message.contains("zakupu. Sprawdź"));
    }
    @Test void shortageIsSeparateTypedBusinessRejection(){
        var shortage=new EconomyManager.InsufficientFundsException(12_000,3_000);
        assertEquals(12_000,shortage.required());
        assertEquals(3_000,shortage.available());
        assertTrue(shortage instanceof IllegalArgumentException);
    }
}
