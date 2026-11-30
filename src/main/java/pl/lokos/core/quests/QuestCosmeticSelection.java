package pl.lokos.core.quests;

/** Selection has one meaning for an unlocked particle: equip, then click again to disable. */
final class QuestCosmeticSelection {
    private QuestCosmeticSelection(){}

    static String particle(QuestData.Appearance appearance,String patron){
        if(!appearance.unlocked().contains(patron))return appearance.particle();
        return appearance.particle().equals(patron)?"none":patron;
    }
}
