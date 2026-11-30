package pl.lokos.core.quests;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class QuestCosmeticSelectionTest {
    @Test void clickingTheActiveEffectDisablesItWithoutChangingTagsOrPrefix(){
        var appearance=new QuestData.Appearance(Set.of("farmer","drwal"),Set.of("drwal"),"farmer","drwal");
        String selected=QuestCosmeticSelection.particle(appearance,"farmer");
        var saved=new QuestData.Appearance(appearance.unlocked(),appearance.shown(),selected,appearance.prefix());
        assertEquals("none",saved.particle());
        assertEquals(Set.of("drwal"),saved.shown());
        assertEquals("drwal",saved.prefix());
    }

    @Test void aDifferentUnlockedEffectReplacesThePreviousOneAndLockedEffectsAreIgnored(){
        var appearance=new QuestData.Appearance(Set.of("farmer","drwal"),Set.of(),"farmer","");
        assertEquals("drwal",QuestCosmeticSelection.particle(appearance,"drwal"));
        assertEquals("farmer",QuestCosmeticSelection.particle(appearance,"gornik"));
        var off=new QuestData.Appearance(appearance.unlocked(),Set.of(),"none","");
        assertEquals("farmer",QuestCosmeticSelection.particle(off,"farmer"));
    }
}
