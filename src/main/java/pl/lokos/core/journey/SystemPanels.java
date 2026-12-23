package pl.lokos.core.journey;

import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import pl.lokos.core.helpers.GuiTheme;

public final class SystemPanels {
    private SystemPanels(){}
    public static void explain(Inventory inventory,String key,String next){
        inventory.setItem(8,GuiTheme.button(Material.BOOK,"&#9CF2FFJak to działa?",SystemGuideContent.lines(key).toArray(String[]::new)));
        inventory.setItem(47,GuiTheme.button(Material.COMPASS,"&#FFE47ACo teraz zrobić?","&#E8EEF6"+next,"&#BBC8D7Przed każdą opłatą poprosimy o potwierdzenie."));
    }
}
