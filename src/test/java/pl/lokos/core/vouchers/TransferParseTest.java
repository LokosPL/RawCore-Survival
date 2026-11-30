package pl.lokos.core.vouchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class TransferParseTest {
    @Test void parsesAmounts(){
        assertEquals(1200,MoneyTransferService.parseCents("12"));
        assertEquals(1250,MoneyTransferService.parseCents("12,5"));
        assertEquals(1205,MoneyTransferService.parseCents("12.05"));
        assertEquals(1,MoneyTransferService.parseCents("0.01"));
        assertEquals(-1,MoneyTransferService.parseCents("-5"));
        assertEquals(-1,MoneyTransferService.parseCents("1.234"));
        assertEquals(-1,MoneyTransferService.parseCents("abc"));
        assertEquals(-1,MoneyTransferService.parseCents(null));
    }
}
