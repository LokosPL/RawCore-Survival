package pl.lokos.core.commands.player;

import pl.lokos.core.helpers.Messages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.manager.SidebarPanel;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.manager.RankVisualManager;

/** /sidebar exclusively toggles the invoking player's saved preference. */
public final class SidebarCommand implements BasicCommand {
    private final RankVisualManager visuals;
    private final pl.lokos.core.manager.RankManager ranks;
    private final String permission;
    private final String label;

    public SidebarCommand(RankVisualManager visuals) {
        this(visuals,null,null,"sidebar");
    }
    public SidebarCommand(RankVisualManager visuals,
                          pl.lokos.core.manager.RankManager ranks,String permission) {
        this(visuals,ranks,permission,"sidebar");
    }
    public SidebarCommand(RankVisualManager visuals,
                          pl.lokos.core.manager.RankManager ranks,String permission,String label) {
        this.visuals=java.util.Objects.requireNonNull(visuals);
        this.ranks=ranks;
        this.permission=permission;
        this.label=java.util.Objects.requireNonNull(label);
    }
    private static String message(String fallback){
        return fallback
                .replace("{command}","sidebar")
                .replace("{reload}","reload");
    }
    @Override
    public boolean canUse(CommandSender sender){
        return ranks==null||permission==null||!(sender instanceof Player player)
                ||pl.lokos.core.security.CoreAccess.allowed(player,ranks,permission,false);
    }

    @Override
    public void execute(CommandSourceStack stack,String[] args) {
        CommandSender sender=stack.getSender();
        if(args.length!=0){
            Messages.usage(sender,"/sidebar");
            return;
        }
        if(!(sender instanceof Player player)){
            Messages.error(sender,"Ta komenda jest dostępna tylko w grze. Administrator: /reload.");
            return;
        }
        if(!canUse(player)){
            Messages.unknown(player);
            return;
        }
        boolean enabled=visuals.toggleSidebar(player);
        SidebarPanel.Settings style=visuals.sidebarAppearance();
        if(enabled)Messages.success(player,"Sidebar został włączony.");
        else Messages.info(player,"Sidebar został wyłączony.");
    }
}
