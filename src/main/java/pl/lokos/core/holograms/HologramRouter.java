package pl.lokos.core.holograms;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import org.bukkit.command.CommandSender;
import pl.lokos.core.helpers.Messages;

/**
 * Jedno polecenie /hologram dla dwóch systemów: nowych, własnych hologramów oraz starych hologramów Otchłani
 * (stworz otchlan, usun/przesun &lt;8 znaków hex&gt;). Każdy system zachowuje swoje uprawnienie.
 */
public final class HologramRouter implements BasicCommand {
    private final BasicCommand custom,abyss;
    private final Predicate<CommandSender> customAllowed,abyssAllowed;
    private final Predicate<String> customHasId;
    public HologramRouter(BasicCommand custom,Predicate<CommandSender> customAllowed,
                          BasicCommand abyss,Predicate<CommandSender> abyssAllowed,
                          Predicate<String> customHasId){
        this.custom=custom;this.customAllowed=customAllowed;
        this.abyss=abyss;this.abyssAllowed=abyssAllowed;this.customHasId=customHasId;
    }
    @Override public boolean canUse(CommandSender sender){return customAllowed.test(sender)||abyssAllowed.test(sender);}
    @Override public String permission(){return null;}
    private boolean toAbyss(String[] a){
        if(a.length==0)return false;
        String sub=a[0].toLowerCase(Locale.ROOT);
        if(sub.equals("stworz")&&a.length==2&&a[1].equalsIgnoreCase("otchlan"))return true;
        return (sub.equals("usun")||sub.equals("przesun"))&&a.length==2
                &&a[1].matches("[a-f0-9]{8}")&&!customHasId.test(a[1].toLowerCase(Locale.ROOT));
    }
    @Override public void execute(CommandSourceStack source,String[] args) throws CommandSyntaxException{
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        boolean both=args.length==1&&(args[0].equalsIgnoreCase("lista")||args[0].equalsIgnoreCase("odswiez"));
        if(toAbyss(args)){
            if(!abyssAllowed.test(sender)){Messages.unknown(sender);return;}
            abyss.execute(source,args);return;
        }
        if(both){
            if(customAllowed.test(sender))custom.execute(source,args);
            if(abyssAllowed.test(sender))abyss.execute(source,args);
            return;
        }
        if(!customAllowed.test(sender)){
            if(args.length==0&&abyssAllowed.test(sender)){abyss.execute(source,args);return;}
            Messages.unknown(sender);return;
        }
        custom.execute(source,args);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        LinkedHashSet<String> out=new LinkedHashSet<>();
        if(customAllowed.test(sender))out.addAll(custom.suggest(source,args));
        if(abyssAllowed.test(sender))out.addAll(abyss.suggest(source,args));
        return new ArrayList<>(out);
    }
}
