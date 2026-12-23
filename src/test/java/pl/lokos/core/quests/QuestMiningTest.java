package pl.lokos.core.quests;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QuestMiningTest {
    @Test void lightingRedstoneDoesNotChangeTheOresOrigin() {
        for (var ore : new Material[]{Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE}) {
            assertFalse(QuestBlockOrigin.replacesWithTrackedMaterial(ore, ore));
            assertTrue(QuestBlockOrigin.replacesWithTrackedMaterial(Material.AIR, ore));
            assertEquals("mine_REDSTONE_ORE", QuestBlockOrigin.miningKey(ore));
        }
    }

    @Test void allMinerGoalsHaveMatchingBlocksAndTurnInItems() {
        for (int stage = 1; stage <= 50; stage++) {
            for (var goal : QuestCatalog.task(QuestCatalog.Patron.GORNIK, stage).goals()) {
                Material block = Material.valueOf(goal.key().substring("mine_".length()));
                assertEquals(goal.key(), QuestBlockOrigin.miningKey(block));
                var accepted = QuestInventory.accepted(goal);
                assertTrue(accepted.contains(block.name()));
                if (block.name().endsWith("_ORE")) {
                    Material deepOre = Material.valueOf("DEEPSLATE_" + block.name());
                    assertEquals(goal.key(), QuestBlockOrigin.miningKey(deepOre));
                    assertTrue(accepted.contains(deepOre.name()));
                }
            }
        }
    }
}
