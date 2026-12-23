package pl.lokos.core.commands.player;

import org.junit.jupiter.api.Test;
import pl.lokos.core.helpers.Suggest;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MarketHintsTest {
    @Test void hintsAppearRightAfterTheCommandAndMatchPolishLetters() {
        assertEquals(MarketCommand.ACTIONS, Suggest.filter(MarketCommand.ACTIONS, ""));
        assertEquals(List.of("skrzynka", "sklep", "skup"), Suggest.filter(MarketCommand.ACTIONS, "sk"));
        assertTrue(Suggest.filter(MarketCommand.SEARCH_WORDS, "zel").contains("żelaza"));
        assertTrue(Suggest.filter(MarketCommand.ORDER_HINTS, "dia").contains("diamond"));
    }
}
