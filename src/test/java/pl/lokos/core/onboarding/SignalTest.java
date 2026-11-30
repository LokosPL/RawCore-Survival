package pl.lokos.core.onboarding;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SignalTest {
    @Test void typedCommandsRaiseTheirSignal() {
        assertEquals(Signal.CRAFT, Signal.ofCommandLine("/crafting"));
        assertEquals(Signal.CRAFT, Signal.ofCommandLine("/receptury"));
        assertEquals(Signal.MAP, Signal.ofCommandLine("/warp spawn"));
        assertEquals(Signal.MAP, Signal.ofCommandLine("/mapa"));
        assertEquals(Signal.MARKET, Signal.ofCommandLine("/wystaw 100"));
        assertEquals(Signal.PASS, Signal.ofCommandLine("/karnet"));
        assertEquals(Signal.EVENTS, Signal.ofCommandLine("/wydarzenia"));
        assertEquals(Signal.ABYSS, Signal.ofCommandLine("/otchlan"));
        assertEquals(Signal.DAILY, Signal.ofCommandLine("/codzienne"));
    }

    @Test void caseNamespacesAndWhitespaceAreIgnored() {
        assertEquals(Signal.MARKET, Signal.ofCommandLine("  /MARKET  "));
        assertEquals(Signal.MAP, Signal.ofCommandLine("/core:warp"));
        assertEquals(Signal.MAP, Signal.ofCommandLine("warp"));
    }

    @Test void otherCommandsRaiseNothing() {
        assertNull(Signal.ofCommandLine("/pomoc"));
        assertNull(Signal.ofCommandLine("/msg Ala warp"));
        assertNull(Signal.ofCommandLine("/"));
        assertNull(Signal.ofCommandLine(""));
        assertNull(Signal.ofCommandLine(null));
    }

    @Test void everySignalPointsAtARealScene() {
        for (Signal signal : Signal.values()) {
            GuideScene scene = GuideScenes.get(signal.scene());
            assertNotNull(scene, signal + " has no scene");
            assertEquals(GuideScene.Kind.CONTEXT, scene.kind());
        }
    }

    @Test void everyContextualSceneHasASignal() {
        for (GuideScene scene : GuideScenes.all().values()) {
            if (scene.kind() != GuideScene.Kind.CONTEXT) continue;
            boolean found = false;
            for (Signal signal : Signal.values()) found |= signal.scene().equals(scene.id());
            assertTrue(found, scene.id() + " can never be triggered");
        }
    }

    @Test void commandLabelsAreUniqueAcrossSignals() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Signal signal : Signal.values()) for (String label : signal.commands()) assertTrue(seen.add(label), "duplicate " + label);
    }
}
