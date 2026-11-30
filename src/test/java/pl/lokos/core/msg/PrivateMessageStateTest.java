package pl.lokos.core.msg;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class PrivateMessageStateTest {
    private final UUID ala = UUID.randomUUID();
    private final UUID ola = UUID.randomUUID();

    @Test void soundsAreOnByDefault() {
        assertFalse(new PrivateMessageState().quiet(ala));
    }

    @Test void quietIsPerPlayerAndReversible() {
        PrivateMessageState state = new PrivateMessageState().withQuiet(ala, true);
        assertTrue(state.quiet(ala));
        assertFalse(state.quiet(ola));
        assertFalse(state.withQuiet(ala, false).quiet(ala));
    }

    @Test void quietSurvivesOtherChanges() {
        PrivateMessageState state = new PrivateMessageState().withQuiet(ala, true)
                .withDisabled(ola, true).withIgnore(ola, ala, "Ala", true);
        assertTrue(state.quiet(ala));
        assertTrue(state.disabled(ola));
        assertTrue(state.ignores(ola, ala));
        PrivateMessageState back = state.withDisabled(ola, false).withIgnore(ola, ala, "Ala", false);
        assertTrue(back.quiet(ala));
    }

    @Test void otherSettingsSurviveChangingQuiet() {
        PrivateMessageState state = new PrivateMessageState().withDisabled(ola, true).withIgnore(ola, ala, "Ala", true)
                .withQuiet(ala, true).withQuiet(ala, false);
        assertTrue(state.disabled(ola));
        assertTrue(state.ignores(ola, ala));
    }

    @Test void validationAcceptsTheNewStateAndStatesWithoutQuiet() {
        new PrivateMessageState().withQuiet(ala, true).validate();
        new PrivateMessageState().validate();
    }
}
