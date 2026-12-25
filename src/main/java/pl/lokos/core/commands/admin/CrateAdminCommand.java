package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.crates.*;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;

/** Komenda admina; gracze bez permisji tylko klikają postawione skrzynie. */
public final class CrateAdminCommand implements BasicCommand {
    private final CrateManager manager;
    private final RankManager ranks;
    private final String permission;
    public CrateAdminCommand(CrateManager manager,RankManager ranks,String permission){
        this.manager=manager;this.ranks=ranks;this.permission=permission;
    }
    @Override public String permission(){return permission;}
    @Override public boolean canUse(CommandSender sender){
        // Uprawnienie komendy może zostać dostosowane w JSON.
        // Operacje tworzące klucze i usuwające skrzynie zawsze wymagają
        // osobnego administracyjnego node'a Core, również przy TAB i aliasach.
        return CoreAccess.permitted(sender,ranks,permission)
                && CoreAccess.admin(sender,ranks,"core.skrzynia.admin");
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        try{
            if(args.length==0){help(sender);return;}
            if(args.length==1&&args[0].equalsIgnoreCase("gui")){
                if(!(sender instanceof Player player)){
                    Messages.error(sender,"GUI dostępne tylko w grze.");return;
                }
                manager.adminMenu(player);
                return;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("status")){
                Messages.info(sender,manager.giveawayStatus());
                return;
            }
            if(args.length<=2&&args[0].equalsIgnoreCase("rozdanie")){
                if(args.length==2&&!args[1].equalsIgnoreCase("stop"))throw new IllegalArgumentException("Użyj: /skrzynia rozdanie albo /skrzynia rozdanie stop.");
                manager.keyRain(sender,args.length==1);
                return;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("lista")){
                Messages.info(sender,"Postawione skrzynie: "+manager.state().crates().size());
                return;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("usun")){
                if(!(sender instanceof Player player)){
                    Messages.error(sender,"Wskazanie skrzyni wymaga gracza.");return;
                }
                Block target=player.getTargetBlockExact(6);
                if(target==null)throw new IllegalArgumentException("Spójrz na skrzynię w odległości 6 bloków.");
                // Wynik operacji zostanie potwierdzony dopiero po zapisie na dysku.
                manager.remove(player,target);
                return;
            }
            if(args.length==1&&args[0].equalsIgnoreCase("anuluj")){
                manager.cancelGiveaway().whenComplete((done,error)->{
                    if(!manager.plugin().isEnabled())return;
                    Bukkit.getScheduler().runTask(manager.plugin(),()->{
                        if(error!=null)Messages.error(sender,
                                "Nie udało się potwierdzić anulowania. Poproś administratora o pomoc.");
                        else if(done)Messages.success(sender,"Anulowano rozdanie.");
                        else Messages.info(sender,"Brak aktywnego rozdania.");
                    });
                });
                return;
            }
            if(args.length==5&&args[0].equalsIgnoreCase("klucz")&&args[2].equals("*")){
                CrateType kind=CrateType.parse(args[1]);
                if(kind==null)throw new IllegalArgumentException("Nieznana skrzynia.");
                int amount=Integer.parseInt(args[3]),seconds=Integer.parseInt(args[4]);
                manager.scheduleGiveaway(kind,amount,seconds).whenComplete((ok,error)->{
                    if(!manager.plugin().isEnabled())return;
                    Bukkit.getScheduler().runTask(manager.plugin(),()->{
                        if(error!=null)Messages.error(sender,
                                "Nie potwierdzono zapisania nagród. Poproś administratora o pomoc.");
                        else Messages.success(sender,"Zaplanowano "+amount+
                                "x "+kind.title()+" dla online za "+seconds+" s.");
                    });
                });
                return;
            }
            if(args.length>=3&&args.length<=4&&args[0].equalsIgnoreCase("klucz")){
                CrateType kind=CrateType.parse(args[1]);
                if(kind==null)throw new IllegalArgumentException("Nieznany typ skrzyni.");
                Player target=Bukkit.getPlayerExact(args[2]);
                if(target==null)throw new IllegalArgumentException("Gracz musi być online.");
                int amount=args.length==4?Integer.parseInt(args[3]):1;
                manager.queueAdminKeys(target.getUniqueId(),kind,amount).whenComplete((done,error)->{
                    if(!manager.plugin().isEnabled())return;
                    Bukkit.getScheduler().runTask(manager.plugin(),()->{
                        if(error!=null){
                            manager.plugin().getLogger().log(java.util.logging.Level.WARNING,
                                    "Nie zatwierdzono kluczy admina dla "+target.getUniqueId(),error);
                            Messages.error(sender,"Nie udało się potwierdzić wydania kluczy.");
                        }else{
                            Messages.success(sender,"Zapisano "+amount+" kluczy "+kind.title()+
                                    " dla "+target.getName()+" w /odbierz.");
                            if(target.isOnline()){
                                Messages.success(target,
                                    "Otrzymałeś "+amount+" kluczy "+kind.title()+". Otwórz /odbierz.");
                                pl.lokos.core.gui.CoreSounds.play(target,pl.lokos.core.gui.CoreSounds.KEYS_GIVEN,1f,1f);
                            }
                        }
                    });
                });
                return;
            }
            help(sender);
        }catch(NumberFormatException ex){Messages.error(sender,"Podaj poprawną liczbę 1-64.");}
        catch(IllegalArgumentException ex){Messages.error(sender,ex.getMessage());}
        catch(IllegalStateException ex){
            manager.plugin().getLogger().log(java.util.logging.Level.SEVERE,
                    "KEY_ADMIN_GRANT_AMBIGUOUS actor="+sender.getName()+"; manual review required",ex);
            Messages.error(sender,"Niepewne wydanie kluczy. Sprawdź logi przed ponowną próbą.");
        }
    }
    private static void help(CommandSender sender){
        Messages.title(sender,"SKRZYNIE — PANEL ADMINISTRATORA");
        Messages.line(sender,"&#70D6E8/skrzynia &#A8B7C9— pomoc i przykłady");
        Messages.line(sender,"&#70D6E8/skrzynia gui &#A8B7C9— panel stawiania i rozdawania kluczy");
        Messages.line(sender,"&#70D6E8/skrzynia lista &#A8B7C9— liczba postawionych skrzyń");
        Messages.line(sender,"&#70D6E8/skrzynia status &#A8B7C9— stan rozdawania nagród");
        Messages.line(sender,"&#70D6E8/skrzynia usun &#A8B7C9— usuń skrzynię, na którą patrzysz");
        Messages.line(sender,"&#70D6E8/skrzynia klucz <typ> <nick> [1-64]");
        Messages.line(sender,"&#70D6E8/skrzynia klucz <typ> * <1-64> <sekundy> — rozdanie online");
        Messages.line(sender,"&#70D6E8/skrzynia rozdanie [stop] &#A8B7C9— 10 minut: klucze zwykłe i specjalne pojawiają się na spawnie");
        Messages.line(sender,"&#70D6E8/skrzynia anuluj — anulowanie rozdania");
        Messages.line(sender,"&#A8B7C9Typy: &#FFE47A"+String.join(", ",CrateType.names()));
        Messages.line(sender,"&#A8B7C9W GUI: &#70D6E8LPM &#A8B7C9= blok skrzyni, &#FFE47APPM &#A8B7C9= klucz, &#FFE47AShift+PPM &#A8B7C9= 16 kluczy.");
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender())||args.length==0)return List.of();
        List<String> values=new ArrayList<>();
        if(args.length==1)values.addAll(List.of("gui","lista","status","usun","klucz","rozdanie","anuluj"));
        else if(args.length==2&&args[0].equalsIgnoreCase("rozdanie"))values.add("stop");
        else if(args.length==2&&args[0].equalsIgnoreCase("klucz"))
            values.addAll(CrateType.names());
        else if(args.length==3&&args[0].equalsIgnoreCase("klucz")){
            for(Player p:Bukkit.getOnlinePlayers())
                if(!(source.getSender() instanceof Player viewer)||viewer.canSee(p))
                    values.add(p.getName());
            values.add("*");
        }else if(args.length==4&&args[0].equalsIgnoreCase("klucz"))
            values.addAll(List.of("1","2","4","8","16","32","64"));
        else if(args.length==5&&args[0].equalsIgnoreCase("klucz")&&args[2].equals("*"))
            values.addAll(List.of("0","10","30","60","120","300","600",
                    "1800","3600","86400","604800"));
        String typed=args[args.length-1].toLowerCase(Locale.ROOT);
        return values.stream().filter(s->s.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }
}
