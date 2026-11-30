package pl.lokos.core.onboarding;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The texts only promise what exists: every command must be registered, and each page must fit a dialog. */
class GuideScenesTest {
    private static final Path CATALOG = Path.of(System.getProperty("rawcraft.workspace",".."),"RawCraft-Common","src/main/java/pl/lokos/core/registry/CommandCatalog.java");
    /** Commands that are registered outside CommandCatalog (module registration in CorePlugin). */
    private static final Set<String> EXTRA = Set.of("pomoc");

    /** Names and aliases from {@code add(result,"name","description",List.of("alias"...),...)} calls. */
    static Set<String> registered() throws IOException {
        String source = Files.readString(CATALOG);
        Pattern call = Pattern.compile("add\\(result,\\s*\"(\\w+)\",\\s*\"[^\"]*\",\\s*List\\.of\\(([^)]*)\\)", Pattern.DOTALL);
        Matcher matcher = call.matcher(source);
        Set<String> names = new HashSet<>(EXTRA);
        while (matcher.find()) {
            names.add(matcher.group(1));
            Matcher alias = Pattern.compile("\"(\\w+)\"").matcher(matcher.group(2));
            while (alias.find()) names.add(alias.group(1));
        }
        return names;
    }

    @Test void catalogParserFindsTheCommands() throws IOException {
        Set<String> names = registered();
        assertTrue(names.size() > 60, "parsed " + names.size());
        assertTrue(names.contains("warp") && names.contains("miejsce") && names.contains("crafting"));
    }

    @Test void everyCommandMentionedInATextIsRegistered() throws IOException {
        Set<String> names = registered();
        for (GuideScene scene : GuideScenes.all().values()) {
            for (String page : scene.pages()) {
                for (String token : GuideMarkup.commands(page)) {
                    assertTrue(token.startsWith("/"), scene.id() + ": not a command: " + token);
                    String label = token.substring(1).split("\\s+")[0].toLowerCase(Locale.ROOT);
                    assertTrue(names.contains(label), scene.id() + " mentions an unknown command " + token);
                }
            }
        }
    }

    @Test void everySignalCommandIsRegistered() throws IOException {
        Set<String> names = registered();
        for (Signal signal : Signal.values())
            for (String label : signal.commands()) assertTrue(names.contains(label), signal + " listens to unknown /" + label);
    }

    @Test void everyPageFitsADialog() {
        for (GuideScene scene : GuideScenes.all().values()) {
            for (int i = 0; i < scene.size(); i++) {
                String text = GuideMarkup.plain(scene.text(i, "Nowogar"));
                assertTrue(text.length() <= GuideScene.MAX_PAGE_CHARS, scene.id() + " page " + (i + 1) + " has " + text.length() + " chars");
                assertTrue(scene.pages().get(i).split("\n").length <= GuideScene.MAX_PARAGRAPHS, scene.id() + " page " + (i + 1) + " has too many paragraphs");
                assertFalse(text.contains("{") || text.contains("}"), scene.id() + " has an unreplaced placeholder");
                assertFalse(text.contains("**") || text.contains("`"), scene.id() + " has a stray marker");
                assertFalse(text.isBlank());
            }
        }
    }

    @Test void welcomeIsShortAndEndsWithAnActionableGoal() {
        GuideScene welcome = GuideScenes.welcome();
        assertEquals(GuideScene.Kind.WELCOME, welcome.kind());
        assertTrue(welcome.size() >= 4 && welcome.size() <= 7, "welcome has " + welcome.size() + " pages");
        assertTrue(welcome.offerGuide());
        String all = String.join(" ", welcome.pages());
        assertTrue(all.contains("/zlecenie") && all.contains("/ustawdom") && all.contains("/pomoc"));
        assertTrue(welcome.text(0, "Nowogar").contains("Nowogar"));
    }

    @Test void contextualTipsAreShort() {
        for (GuideScene scene : GuideScenes.all().values())
            if (scene.kind() == GuideScene.Kind.CONTEXT) assertTrue(scene.size() <= 2, scene.id() + " is not a tip");
    }

    @Test void sceneIdsAreSafeForStorage() {
        for (String id : GuideScenes.all().keySet()) assertTrue(id.matches("[a-z_]{1,24}"), id);
    }

    @Test void voicesHaveUniqueIdsAndGlyphs() {
        Set<String> ids = new HashSet<>();
        Set<String> glyphs = new HashSet<>();
        for (GuideVoice voice : GuideVoice.values()) {
            assertTrue(ids.add(voice.id()), "duplicate id " + voice.id());
            assertTrue(glyphs.add(voice.glyph()), "duplicate glyph for " + voice.id());
            assertEquals(1, voice.glyph().length());
            assertTrue(voice.glyph().charAt(0) >= 0xE000 && voice.glyph().charAt(0) <= 0xF8FF, "not a private-use character");
            assertTrue(voice.color().matches("#[0-9A-Fa-f]{6}"));
            assertSame(voice, GuideVoice.byId(voice.id().toUpperCase(Locale.ROOT)));
        }
        assertNull(GuideVoice.byId("nikt"));
    }

    @Test void everyVoiceIsUsedByAScene() {
        Set<GuideVoice> used = new HashSet<>();
        for (GuideScene scene : GuideScenes.all().values()) used.add(scene.voice());
        for (GuideVoice voice : GuideVoice.values()) assertTrue(used.contains(voice), voice + " speaks nowhere");
    }

    @Test void helpCommandsPointAtTheGuideBookNotTheOldName() throws IOException {
        for (GuideScene scene : GuideScenes.all().values())
            for (String page : scene.pages()) assertFalse(page.contains("/pomoc księga"), scene.id());
        String book = Files.readString(Path.of(System.getProperty("rawcraft.workspace",".."),"..","RawCore-Survival","src/main/java/pl/lokos/core/tutorial/BookContent.java"));
        assertFalse(book.contains("/pomoc samouczek"), "the book must point to /pomoc przewodnik");
    }
}
