package pl.lokos.core.items.forge;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.stream.IntStream;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import pl.lokos.core.helpers.EnchantmentNames;
import pl.lokos.core.items.SpecialItemService;

class ForgeRulesTest {
    /** "Co to jest odłamek echa?": what it is, the price of the shop and the other ways, in lines that do not wrap. */
    @Test void everyIngredientSaysWhereToGetIt() {
        for (var material : ForgeRules.ingredients().keySet()) {
            var lines = ForgeRules.ingredientSource(material);
            assertFalse(lines.isEmpty());
            for (String line : lines) assertTrue(line.length() <= 44, line);
        }
        String echo = String.join(" ", ForgeRules.ingredientSource(org.bukkit.Material.ECHO_SHARD));
        for (String needed : java.util.List.of("/sklep → Kup → Różne", "3.000 $", "/wymiana", "pradawnych miastach")) assertTrue(echo.contains(needed), echo);
    }

    /** The highest level the game itself allows; the smith never goes above it. */
    private static final Map<String, Integer> VANILLA = Map.ofEntries(Map.entry("sharpness", 5), Map.entry("power", 5), Map.entry("efficiency", 5), Map.entry("protection", 4),
            Map.entry("impaling", 5), Map.entry("quick_charge", 3), Map.entry("piercing", 4), Map.entry("multishot", 1), Map.entry("fire_aspect", 2), Map.entry("flame", 1),
            Map.entry("looting", 3), Map.entry("fortune", 3), Map.entry("silk_touch", 1), Map.entry("sweeping_edge", 3), Map.entry("infinity", 1), Map.entry("loyalty", 3),
            Map.entry("channeling", 1), Map.entry("luck_of_the_sea", 3), Map.entry("lure", 3), Map.entry("feather_falling", 4), Map.entry("depth_strider", 3),
            Map.entry("respiration", 3), Map.entry("aqua_affinity", 1), Map.entry("swift_sneak", 3), Map.entry("unbreaking", 3), Map.entry("mending", 1));

    @Test void noImprovementGoesAboveTheGame() {
        var seen = new HashSet<String>();
        for (var upgrade : ForgeRules.UPGRADES) {
            assertTrue(seen.add(upgrade.enchant()), upgrade.enchant());
            assertTrue(upgrade.max() <= VANILLA.getOrDefault(upgrade.enchant(), 0), upgrade.enchant());
            assertFalse(upgrade.gives().isBlank());
            assertFalse(EnchantmentNames.polish(upgrade.enchant()).toLowerCase().equals(upgrade.enchant().replace('_', ' ')), "brak polskiej nazwy: " + upgrade.enchant());
        }
        for (String annoying : new String[]{"knockback", "punch", "thorns", "binding_curse", "vanishing_curse", "wind_burst", "riptide"}) assertFalse(seen.contains(annoying), annoying);
    }
    @Test void everyNextImprovementCostsMore() {
        var plain = ForgeRules.UPGRADES.getFirst();
        var mending = ForgeRules.UPGRADES.stream().filter(u -> u.enchant().equals("mending")).findFirst().orElseThrow();
        assertArrayEquals(new int[]{1, 1, 1, 2, 2}, IntStream.range(0, 5).map(i -> ForgeRules.elixirs(i, plain)).toArray());
        assertArrayEquals(new int[]{10, 15, 20, 25, 30}, IntStream.range(0, 5).map(ForgeRules::levels).toArray());
        assertEquals(ForgeRules.elixirs(0, plain) + 1, ForgeRules.elixirs(0, mending));
    }
    @Test void repairingADentIsCheapAndAWreckCostsFifteenLevels() {
        assertEquals(0, ForgeRules.repairLevels(0, 1561));
        assertEquals(3, ForgeRules.repairLevels(1, 1561));
        assertEquals(8, ForgeRules.repairLevels(781, 1561));
        assertEquals(15, ForgeRules.repairLevels(1560, 1561));
        assertEquals(15, ForgeRules.repairLevels(9999, 1561));
    }
    @Test void improvementsLieInOneCentredRow() {
        for (int count = 1; count <= 7; count++) {
            int[] slots = ForgeRules.slots(count);
            assertEquals(count, Arrays.stream(slots).distinct().count());
            for (int slot : slots) assertTrue(slot >= 28 && slot <= 34, count + ": " + slot);
            for (int i = 0; i < count; i++) assertEquals(62, slots[i] + slots[count - 1 - i], "obie strony takie same: " + count);
        }
    }
    @Test void theElixirIsAStackableItemOfTheServer() {
        var elixir = new SpecialItemService.Settings().get(ForgeRules.ELIXIR);
        assertEquals("DRAGON_BREATH", elixir.material());
        assertTrue(elixir.enchantments().isEmpty());
        assertTrue(ForgeRules.ingredients().keySet().stream().noneMatch(m -> ForgeRules.ingredientName(m).equals(m.name())), "każdy składnik ma polską nazwę");
        assertTrue(ForgeRules.ingredients().containsKey(Material.NETHERITE_SCRAP));
        String talk = SmithTalk.ELIXIR.pages().getFirst();
        ForgeRules.ingredients().forEach((m, n) -> assertTrue(talk.contains(n + "× " + ForgeRules.ingredientName(m).toLowerCase()), m.name()));
        assertTrue(talk.contains(ForgeRules.BREW_LEVELS + " poziomów"));
    }
    @Test void theSmithAlwaysHasSomethingToSay() {
        for (var mood : SmithTalk.Mood.values()) {
            assertTrue(SmithTalk.lines(mood).size() >= 2, mood.name());
            for (String line : SmithTalk.lines(mood)) assertTrue(line.length() <= 80, line);
        }
    }
}
