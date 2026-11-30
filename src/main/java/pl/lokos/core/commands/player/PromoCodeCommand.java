package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.npc.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** /kod for players; creating and removing requires explicit owner permission. */
public final class PromoCodeCommand implements BasicCommand {
    public static final String OWNER_PERMISSION="core.kod.owner";
    private final JavaPlugin plugin;
    private final PromoCodeService codes;
    private final pl.lokos.core.manager.RankManager ranks;
    public PromoCodeCommand(JavaPlugin plugin,PromoCodeService codes){this(plugin,codes,null);}
    public PromoCodeCommand(JavaPlugin plugin,PromoCodeService codes,pl.lokos.core.manager.RankManager ranks){
        this.plugin=plugin;this.codes=codes;this.ranks=ranks;
    }
    private boolean owner(CommandSender sender){
        return pl.lokos.core.security.CoreAccess.admin(sender,ranks,OWNER_PERMISSION);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(args.length==0){
            Messages.info(sender,"&#D4AF37/kod <KOD> &#BBC8D7— aktywuj rabat w ItemShop na /spawn.");
            if(owner(sender))
                Messages.info(sender,"/kod stworz <KOD> <-10%> <liczba|*> <publiczny|prywatny> | /kod lista | /kod usun <KOD>");
            return;
        }
        String verb=args[0].toLowerCase(Locale.ROOT);
        boolean manage=verb.equals("stworz")||verb.equals("stwórz")||
                verb.equals("lista")||verb.equals("usun")||verb.equals("usuń");
        if(manage&&!owner(sender)){
            Messages.error(sender,"To polecenie jest dostępne tylko dla właściciela.");
            return;
        }
        if(manage){
            if(verb.equals("lista")&&args.length==1){
                codes.repository().list().whenComplete((list,error)->main(()->{
                    if(error!=null){Messages.error(sender,"Nie można teraz wyświetlić kodów. Spróbuj później.");return;}
                    Messages.title(sender,"KODY PROMOCYJNE");
                    if(list.isEmpty())Messages.info(sender,"Brak kodów.");
                    for(var c:list)Messages.info(sender,"&#FFE47A"+c.name()+
                            " &#BBC8D7• -"+c.discount()+"% • wykorzystano "+
                            c.used()+" / "+(c.maxUses()==0?"*":c.maxUses())+
                            " • pozostało "+c.remaining()+
                            " • "+(c.publicVisible()?"PUBLICZNY (bossbar)":"PRYWATNY"));
                }));
                return;
            }
            if((verb.equals("usun")||verb.equals("usuń"))&&args.length==2){
                codes.repository().delete(args[1]).whenComplete((deleted,error)->main(()->{
                    if(error!=null||!Boolean.TRUE.equals(deleted))
                        Messages.error(sender,"Nie znaleziono kodu lub chwilowo nie można go sprawdzić.");
                    else{
                        int revoked=codes.revokeDeleted(args[1]);
                        Messages.success(sender,"Usunięto kod "+args[1]+
                                ". Anulowano aktywny rabat u "+revoked+" graczy.");
                        codes.refreshAnnouncement();
                    }
                }));
                return;
            }
            if((verb.equals("stworz")||verb.equals("stwórz"))&&(args.length==4||args.length==5)){
                try{
                    int percent=Math.abs(Integer.parseInt(args[2].replace("%","")));
                    int uses=args[3].equals("*")?0:Integer.parseInt(args[3]);
                    boolean publicVisible=args.length==4||
                            args[4].equalsIgnoreCase("publiczny")||args[4].equalsIgnoreCase("tak");
                    if(args.length==5&&!Set.of("publiczny","prywatny","tak","nie").contains(args[4].toLowerCase(Locale.ROOT))){
                        Messages.error(sender,"Wybierz: publiczny albo prywatny.");return;
                    }
                    UUID owner=sender instanceof Player player?player.getUniqueId():
                            new UUID(0,1);
                    codes.repository().create(args[1],percent,uses,owner,publicVisible)
                            .whenComplete((created,error)->main(()->{
                                if(error!=null||!Boolean.TRUE.equals(created))
                                    Messages.error(sender,"Nie utworzono kodu. Sprawdź nazwę i duplikaty.");
                                else{
                                    Messages.success(sender,"Utworzono "+args[1]+
                                            " -"+percent+"%, limit: "+
                                            (uses==0?"bez końca":uses)+
                                            (publicVisible?" • reklama na bossbarze":" • bez reklamy"));
                                    codes.refreshAnnouncement();
                                }
                            }));
                }catch(NumberFormatException failure){
                    Messages.error(sender,"Podaj procent 1-80 oraz użycia 1-1000000 albo *.");
                }
                return;
            }
            Messages.error(sender,"Użycie: /kod stworz <kod> <-10%> <użycia|*> <publiczny|prywatny>, /kod lista, /kod usun <kod>");
            return;
        }
        if(!(sender instanceof Player player)||args.length!=1){
            Messages.error(sender,"Użyj /kod <kod> w grze.");
            return;
        }
        codes.select(player.getUniqueId(),args[0]).whenComplete((found,error)->main(()->{
            if(!player.isOnline())return;
            if(error!=null||found==null){
                Messages.error(player,"Nieznany lub wyczerpany kod. Poprzedni rabat wyłączony.");
                return;
            }
            Messages.success(player,"Aktywowano kod "+found.name()+" (-"+found.discount()+
                    "%). Pozostałe użycia: "+found.remaining()+
                    ". Zakupy u NPC na /spawn pokażą nowe ceny.");
        }));
    }
    private void main(Runnable action){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,action);
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!owner(source.getSender()))return List.of();
        // /kod stworz <KOD> <-10%> <liczba|*> <publiczny|prywatny>
        if(args.length==1)return List.of("stworz","lista","usun");
        if(!args[0].equalsIgnoreCase("stworz")&&!args[0].equalsIgnoreCase("stwórz"))return List.of();
        return switch(args.length){
            case 3->List.of("-5%","-10%","-15%","-20%","-25%");
            case 4->List.of("1","10","50","100","*");
            case 5->List.of("publiczny","prywatny");
            default->List.of();
        };
    }
}
