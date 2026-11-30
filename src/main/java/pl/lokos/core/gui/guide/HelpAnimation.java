package pl.lokos.core.gui.guide;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.gui.GuiSoundService;
import java.util.function.BooleanSupplier;

/** The shared Core opening listener fades only decoration; reader actions are available at once. */
final class HelpAnimation {
    private HelpAnimation(){}
    static BukkitTask open(JavaPlugin plugin,Player player,Inventory inventory,
                           boolean firstOpening,BooleanSupplier allowed,Runnable ready){
        if(!allowed.getAsBoolean())return null;
        player.openInventory(inventory);
        GuiSoundService.play(player,firstOpening?GuiSoundService.Cue.HELP_OPEN:GuiSoundService.Cue.HELP_PAGE);
        ready.run();
        return null;
    }
}
