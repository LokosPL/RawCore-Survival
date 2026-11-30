package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.rewards.KeyInbox;
import java.util.*;

/** Public premium information; SQL rank and cooldown guard the actual claim. */
public final class PremiumCommand implements BasicCommand {
    private final KeyInbox inbox;
    private pl.lokos.core.premium.PremiumMenu menu;
    public PremiumCommand withMenu(pl.lokos.core.premium.PremiumMenu value){menu=value;return this;}
    public PremiumCommand(KeyInbox inbox){this.inbox=Objects.requireNonNull(inbox);}
    private static String msg(String fallback){
        return fallback
                .replace("{command}","premium")
                .replace("{claim}","odbierz")
                .replace("{ranga}","ranga");
    }
    @Override public String permission(){return null;}
    @Override public boolean canUse(CommandSender sender){return true;}
    @Override public void execute(CommandSourceStack source,String[] args){
        if(!(source.getSender() instanceof Player player)){
            Messages.info(source.getSender(),msg("Komenda /{command} jest dostępna w grze."));
            return;
        }
        if(menu!=null&&args.length==0){menu.open(player);return;}
        if(args.length==1&&args[0].equalsIgnoreCase("odbierz")){inbox.claimPremiumFor(player);return;}
        if(args.length==1&&args[0].equalsIgnoreCase("info")){
            Messages.title(player,msg("&#FFBE70★ RANGI PREMIUM • KORZYŚCI"));
            for(var tier:pl.lokos.core.premium.PremiumTier.paidTiers()){
                Messages.line(player,tier.color()+"» "+tier.title()+" &#A8B7C9• "
                        +pl.lokos.core.economy.EconomyManager.formatWallet(tier.weekCents())+"/tydzień, "
                        +pl.lokos.core.economy.EconomyManager.formatWallet(tier.editionCents())+" na edycję");
                Messages.line(player,"&#A8B7C9   klucz co "+tier.keyLabel()+", karnet "+pl.lokos.core.premium.PremiumTier.multiplier(tier.passPercent())
                        +(tier.questPercent()>100?", zlecenia "+pl.lokos.core.premium.PremiumTier.multiplier(tier.questPercent()):"")
                        +", rynek "+tier.marketLimit()+", domy "+tier.homes());
            }
            Messages.line(player,msg("&#A8B7C9» Pełne opisy i zakup: &#FFE47A/{command}&#A8B7C9, klucz: &#70D6E8/{command} odbierz"));
            return;
        }
        if(args.length!=0){
            if(menu!=null){Messages.info(player,"Wybierz korzyść w menu Premium.");menu.open(player);}
            else {Messages.info(player,"/premium — korzyści rangi");Messages.info(player,"/premium odbierz — klucz Premium");}
            return;
        }
        inbox.claimPremiumFor(player);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length!=1)return List.of();
        return List.of("info","odbierz").stream().filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
