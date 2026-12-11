package pl.lokos.core.market;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BankLedgerTest {
    @TempDir Path directory;

    @Test void newestFirstFilteredAndTotalled(){
        var ledger=new BankLedger(directory.resolve("ksiega.json"));
        ledger.add(new BankLedger.Entry(1,"Zasilenie serwera",500_00,true));
        ledger.add(new BankLedger.Entry(2,"Wygrana gracza • A",100_00,false));
        ledger.add(new BankLedger.Entry(3,"Przegrana gracza • B",50_00,true));
        assertEquals(3,ledger.list(BankLedger.Filter.ALL).size());
        assertEquals(3L,ledger.list(BankLedger.Filter.ALL).get(0).at());
        assertEquals(2,ledger.list(BankLedger.Filter.INCOME).size());
        assertEquals(1,ledger.list(BankLedger.Filter.EXPENSE).size());
        assertEquals(550_00,ledger.total(true));
        assertEquals(100_00,ledger.total(false));
    }
    @Test void survivesARestartAndKeepsOnlyTheLastEntries(){
        Path file=directory.resolve("ksiega.json");
        var ledger=new BankLedger(file);
        for(int i=0;i<BankLedger.MAX+25;i++)ledger.add(new BankLedger.Entry(i,"wpis "+i,100,i%2==0));
        var again=new BankLedger(file);
        assertEquals(BankLedger.MAX,again.list(BankLedger.Filter.ALL).size());
        assertEquals(BankLedger.MAX+24L,again.list(BankLedger.Filter.ALL).get(0).at());
        assertEquals("wpis 25",again.list(BankLedger.Filter.ALL).get(BankLedger.MAX-1).text());
    }
    @Test void zeroAmountsAreIgnoredAndPagesRoundUp(){
        var ledger=new BankLedger(null);
        ledger.add(new BankLedger.Entry(1,"nic",0,true));
        assertTrue(ledger.list(BankLedger.Filter.ALL).isEmpty());
        assertEquals(1,BankLedger.pages(0,28));
        assertEquals(2,BankLedger.pages(29,28));
    }
}
