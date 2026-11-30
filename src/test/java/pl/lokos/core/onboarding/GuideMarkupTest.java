package pl.lokos.core.onboarding;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pl.lokos.core.onboarding.GuideMarkup.Run;
import pl.lokos.core.onboarding.GuideMarkup.Style;

import java.util.List;

class GuideMarkupTest {
    @Test void plainTextIsOneRun() {
        assertEquals(List.of(new Run("Witaj.", Style.PLAIN)), GuideMarkup.parse("Witaj."));
    }

    @Test void emphasisAndCommandsAreSeparatedFromPlainText() {
        List<Run> runs = GuideMarkup.parse("Zacznij od **spawnu**: `/warp` czeka.");
        assertEquals(List.of(
                new Run("Zacznij od ", Style.PLAIN), new Run("spawnu", Style.EMPHASIS),
                new Run(": ", Style.PLAIN), new Run("/warp", Style.COMMAND), new Run(" czeka.", Style.PLAIN)), runs);
    }

    @Test void unclosedMarkersStayLiteral() {
        assertEquals("a **b i `c", GuideMarkup.plain("a **b i `c"));
        assertEquals(List.of(new Run("a **b", Style.PLAIN)), GuideMarkup.parse("a **b"));
    }

    @Test void plainDropsOnlyTheMarkers() {
        assertEquals("Użyj /ustawdom <nazwa> teraz", GuideMarkup.plain("Użyj `/ustawdom <nazwa>` **teraz**"));
    }

    @Test void commandsAreCollected() {
        assertEquals(List.of("/dom", "/ustawdom <nazwa>"), GuideMarkup.commands("`/dom` albo `/ustawdom <nazwa>`, a **to** nie"));
    }

    @Test void emptyAndAdjacentMarkersDoNotLoop() {
        assertTrue(GuideMarkup.parse("").isEmpty());
        assertEquals("****", GuideMarkup.plain("****"));
        assertEquals("``", GuideMarkup.plain("``"));
    }
}
