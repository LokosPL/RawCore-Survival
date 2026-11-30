package pl.lokos.core.onboarding;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pl.lokos.core.onboarding.OnboardingState.Welcome;

import java.util.Set;

class OnboardingStateTest {
    @Test void freshStateStartsTheWelcomeAndAllowsTips() {
        OnboardingState state = OnboardingState.fresh();
        assertEquals(Welcome.NEW, state.welcome());
        assertFalse(state.welcomeFinished());
        assertTrue(state.tips());
        assertTrue(state.seen().isEmpty());
    }

    @Test void veteransAreNeverPushedAndHaveTipsOff() {
        OnboardingState state = OnboardingState.veteran();
        assertTrue(state.welcomeFinished());
        assertFalse(state.tips());
    }

    @Test void encodingRoundTrips() {
        OnboardingState state = OnboardingState.fresh().withWelcome(Welcome.STARTED, 3).withSeen("craft").withSeen("map").withTips(false);
        OnboardingState back = OnboardingState.decode(state.encode());
        assertEquals(state, back);
        assertEquals("v1|w=STARTED|p=3|t=0|s=craft,map", state.encode());
    }

    @Test void finishedWelcomeStatesAreFinished() {
        assertTrue(OnboardingState.fresh().withWelcome(Welcome.DONE, 0).welcomeFinished());
        assertTrue(OnboardingState.fresh().withWelcome(Welcome.SKIPPED, 0).welcomeFinished());
        assertFalse(OnboardingState.fresh().withWelcome(Welcome.STARTED, 2).welcomeFinished());
    }

    @Test void damagedDataGivesAFreshState() {
        assertEquals(OnboardingState.fresh(), OnboardingState.decode(null));
        assertEquals(OnboardingState.fresh(), OnboardingState.decode(""));
        assertEquals(OnboardingState.fresh(), OnboardingState.decode("garbage"));
        assertEquals(OnboardingState.fresh(), OnboardingState.decode("v2|w=DONE"));
    }

    @Test void partlyDamagedDataKeepsWhatIsReadable() {
        OnboardingState state = OnboardingState.decode("v1|w=BOGUS|p=x|t=0|s=map,BAD ID,craft|extra|=1|k=v");
        assertEquals(Welcome.NEW, state.welcome());
        assertEquals(0, state.page());
        assertFalse(state.tips());
        assertEquals(Set.of("map", "craft"), state.seen());
    }

    @Test void pageIsClamped() {
        assertEquals(99, OnboardingState.decode("v1|w=STARTED|p=5000").page());
        assertEquals(0, OnboardingState.decode("v1|w=STARTED|p=-4").page());
    }

    @Test void seenIsDeduplicatedAndBounded() {
        OnboardingState state = OnboardingState.fresh();
        for (int i = 0; i < OnboardingState.MAX_SEEN + 10; i++) state = state.withSeen("scene" + i);
        assertTrue(state.seen().size() <= OnboardingState.MAX_SEEN);
        OnboardingState once = OnboardingState.fresh().withSeen("map");
        assertSame(once, once.withSeen("map"));
    }

    @Test void stateIsImmutable() {
        OnboardingState state = OnboardingState.fresh().withSeen("map");
        assertThrows(UnsupportedOperationException.class, () -> state.seen().add("x"));
    }
}
