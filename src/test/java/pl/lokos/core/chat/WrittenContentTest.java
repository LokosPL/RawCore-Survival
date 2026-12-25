package pl.lokos.core.chat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WrittenContentTest {
    private static List<String> sign(String... lines) {
        return WrittenContentListener.sign(List.of(lines), line -> ChatContentFilter.clean(line, ChatManager.OWN, false, false));
    }
    @Test void onlyTheBadLineIsCovered() {
        assertNull(sign("Sklep", "diament 100$", "", "LokosPL"));
        assertEquals(List.of("Wbijaj na", "***", "", "k****"), sign("Wbijaj na", "mc.nazwa.pl", "", "kurwa"));
        assertNull(sign("rawcraft.pl", "", "", ""));
    }
    @Test void anAddressSplitBetweenLinesIsCoveredToo() {
        assertEquals(List.of("***", "***", "***", ""), sign("mc", ".nazwa", ".pl", ""));
    }
}
