package pl.lokos.core.journey;

import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import pl.lokos.core.helpers.GuiTheme;

public final class SystemPanels {
    private SystemPanels(){}
    public static void explain(Inventory inventory,String key,String next){
        inventory.setItem(8,GuiTheme.button(Material.BOOK,"Jak to działa? • przeczytaj",SystemGuideContent.lines(key).toArray(String[]::new)));
        inventory.setItem(47,GuiTheme.button(Material.COMPASS,"Twój następny krok",next,"Karta informacyjna. Akcje są opisane na przyciskach.","Wydatki i oddanie przedmiotów wymagają potwierdzenia."));
    }
}
