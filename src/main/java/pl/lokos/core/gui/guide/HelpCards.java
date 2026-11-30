package pl.lokos.core.gui.guide;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import java.util.List;

/** Read-only handbook icons; their authored components bypass generic click-lore decoration. */
final class HelpCards {
    private HelpCards(){}
    static ItemStack card(Material icon,String title,List<Component> lore){
        ItemStack item=new ItemStack(icon);
        var meta=item.getItemMeta();
        meta.displayName(HelpStyle.itemName(title));
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES,ItemFlag.HIDE_ENCHANTS,ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        meta.setEnchantmentGlintOverride(false);
        item.setItemMeta(meta);
        return item;
    }
    /**
     * Navigation in the same style as every other Core menu: the back arrow (GuiTheme.back, with its sound),
     * gold page arrows and the red close barrier. Content cards keep the handbook colours.
     */
    static ItemStack nav(Material icon,String title){
        String lower=title.toLowerCase(java.util.Locale.ROOT);
        if(icon==Material.BARRIER)return pl.lokos.core.helpers.GuiTheme.button(Material.BARRIER,"&#FF727F"+title);
        if(lower.startsWith("wróć"))return pl.lokos.core.helpers.GuiTheme.back(title);
        return pl.lokos.core.helpers.GuiTheme.button(Material.ARROW,"&#FFE47A"+title);
    }
    static boolean navigation(Material icon,String title){
        String lower=title.toLowerCase(java.util.Locale.ROOT);
        return icon==Material.BARRIER||icon==Material.ARROW&&(lower.startsWith("wróć")||lower.startsWith("poprzednia")||lower.startsWith("następna"));
    }
    static ItemStack card(Material icon,String title,String... lines){
        return card(icon,title,HelpStyle.lore(lines));
    }
}
