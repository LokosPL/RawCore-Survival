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

    @Test void theAdministrationCanSwitchPlayersOffButNotTheTeam() {
        var settings = new PrivateMessageManager.Settings();
        var closed = new PrivateMessageState().withQuiet(ala, true).withClosed(true);
        assertTrue(closed.quiet(ala));
        assertEquals(PrivateMessagePolicy.Result.DISABLED_GLOBALLY, PrivateMessagePolicy.check(settings, closed, ala, ola, false, false, false, 1, 0));
        assertEquals(PrivateMessagePolicy.Result.ALLOW, PrivateMessagePolicy.check(settings, closed, ala, ola, true, false, false, 1, 0));
        var one = closed.withClosed(false).withBlocked(ala, "Ala", true);
        assertEquals(PrivateMessagePolicy.Result.BLOCKED_BY_STAFF, PrivateMessagePolicy.check(settings, one, ala, ola, false, false, false, 1, 0));
        assertEquals(PrivateMessagePolicy.Result.ALLOW, PrivateMessagePolicy.check(settings, one, ola, ala, false, false, false, 1, 0));
        assertTrue(one.withDisabled(ola, true).withIgnore(ola, ala, "Ala", true).blocked(ala), "other settings keep the switch");
        assertFalse(one.withBlocked(ala, "Ala", false).blocked(ala));
    }

    @Test void aFileFromBeforeTheSwitchStillLoads() {
        var old = new com.google.gson.Gson().fromJson("{\"disabled\":[],\"ignored\":{}}", PrivateMessageState.class);
        old.validate();
        assertFalse(old.closed());
        assertFalse(old.blocked(ala));
    }
}
