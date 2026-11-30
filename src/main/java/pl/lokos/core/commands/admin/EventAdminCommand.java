package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.events.*;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.StateChanges;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import pl.lokos.core.staff.StaffParsers;

import java.util.*;
import java.util.concurrent.*;

/** /event (admin) i pojedyncze publiczne komendy /zima itp. */
public final class EventAdminCommand implements BasicCommand {
    private final JavaPlugin plugin;
    private final EventManager service;
    private final RankManager ranks;
    private final String permission;
    private EventRotation rotation;
    public EventAdminCommand withRotation(EventRotation value){rotation=value;return this;}
    public EventAdminCommand(JavaPlugin plugin,EventManager service,RankManager ranks,
                        String permission){
        this.plugin=plugin;this.service=service;this.ranks=ranks;
        this.permission=permission;
    }
    @Override public String permission(){return "core.event.info";}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,"core.event.info");
    }
    private boolean canManage(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,permission)
                && CoreAccess.admin(sender,ranks,"core.event.admin");
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)){Messages.unknown(sender);return;}
        try{
            if(args.length==0){service.sendActiveStatus(sender);return;}
            if(args.length==1&&args[0].equalsIgnoreCase("gui")){
                if(sender instanceof Player player)service.openHub(player);
                else Messages.error(sender,"GUI dostępne tylko w grze.");
                return;
            }
            String action=args[0].toLowerCase(Locale.ROOT);
            if(args.length==1&&action.equals("status")){
                service.sendActiveStatus(sender);return;
            }
            if(args.length==1&&action.equals("lista")){
                Messages.title(sender,"DOSTĘPNE EVENTY");
                for(EventType type:EventType.values())
                    Messages.info(sender,"&#70D6E8"+type.id()+" &#A8B7C9» "+type.description());
                return;
            }
            // Tryb publiczny nie daje prawa do uruchamiania lub wyłączania eventów.
            if(!canManage(sender)){Messages.unknown(sender);return;}
            if(args.length==1&&action.equals("ekonomia")){
                service.sendEconomyStatus(sender);return;
            }
            if(args.length==4&&action.equals("zaplanuj")){
                if(rotation==null)throw new IllegalArgumentException("Kalendarz jest niedostępny.");
                EventType type=EventType.parse(args[1]);
                if(type==null)throw new IllegalArgumentException("Nieznany event.");
                int inMinutes=Integer.parseInt(args[2]);
                int seconds=StaffParsers.duration(args[3],service.config().maxDurationMinutes()*60);
                complete(sender,rotation.schedule(type,inMinutes,seconds),
                        "Zaplanowano "+type.title()+" za "+inMinutes+" min na "+seconds/60+" min.");
                return;
            }
            if(args.length==1&&action.equals("odwolaj")){
                if(rotation==null)throw new IllegalArgumentException("Kalendarz jest niedostępny.");
                complete(sender,rotation.cancelSchedule(),"Anulowano zaplanowany event.");
                return;
            }
            if((args.length==3||args.length==4)&&action.equals("wlacz")){
                EventType type=EventType.parse(args[1]);
                if(type==null)throw new IllegalArgumentException("Nieznany event. Wpisz /event lista.");
                int seconds=StaffParsers.duration(args[2],service.config().maxDurationMinutes()*60);
                int multiplier=args.length==4?EventState.parsePassMultiplier(args[3]):100;
                complete(sender,service.owner(type).start(type,seconds,multiplier),
                        "Uruchomiono event: "+type.title()+" | przepustka x"+(multiplier/100.0)+".");
                return;
            }
            if(args.length==2&&(action.equals("zakoncz")||action.equals("zakończ"))&&args[1].equalsIgnoreCase("sezon")){
                if(service.seasonEvents()==null)throw new IllegalArgumentException("Brak kanału sezonowego.");
                complete(sender,service.seasonEvents().stop(),"Zakończono sezon. Ten sam termin kalendarza nie uruchomi go ponownie.");return;
            }
            if(args.length==1&&(action.equals("zakoncz")||action.equals("zakończ"))){
                complete(sender,(service.active()==null&&service.seasonEvents()!=null?service.seasonEvents():service).stop(),"Zakończono event.");return;
            }
            help(sender);
        }catch(IllegalArgumentException error){Messages.error(sender,error.getMessage());}
    }
    private void help(CommandSender sender){
        Messages.title(sender,"WYDARZENIA");
        Messages.info(sender,"&#70D6E8/event gui &#A8B7C9» Panel wydarzeń");
        Messages.info(sender,"&#70D6E8/event lista &#A8B7C9» Lista wydarzeń");
        Messages.info(sender,"&#70D6E8/event status &#A8B7C9» Aktywny event");
        Messages.info(sender,"&#70D6E8/event wlacz <tryb> <30m|2h|1d> [x1|x1.5|x2|x3]");
        Messages.info(sender,"&#A8B7C9Mnożnik działa tylko podczas eventu na punkty za aktywność.");
        Messages.info(sender,"&#70D6E8/event zakoncz [sezon] &#A8B7C9» Zatrzymaj event lub sezon");
        Messages.info(sender,"&#70D6E8/event ekonomia &#A8B7C9» Audyt emisji nagród z 3 źródeł");
        Messages.info(sender,"&#70D6E8/event zaplanuj <event> <za_minuty> <30m|1h|2h>");
        Messages.info(sender,"&#70D6E8/event odwolaj &#A8B7C9» Anuluj przyszły event");
    }
    private void complete(CommandSender sender,CompletableFuture<Void> future,String msg){
        future.whenComplete((ignored,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(error==null)Messages.success(sender,msg);
                else if(!StateChanges.reportUnchanged(sender,error))
                    {
                        plugin.getLogger().log(java.util.logging.Level.WARNING,
                                "Event setting could not be saved", error);
                        Messages.error(sender,"Nie udało się zapisać wydarzenia. Spróbuj ponownie.");
                    }
            });
        });
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender())||args.length==0)return List.of();
        List<String> result=new ArrayList<>();
        if(args.length==1){
            result.addAll(List.of("gui","status","lista"));
            if(canManage(source.getSender()))result.addAll(List.of("wlacz","zakoncz","zaplanuj","odwolaj","ekonomia"));
        }
        else if(!canManage(source.getSender()))return List.of();
        else if(args.length==2&&args[0].equalsIgnoreCase("wlacz"))result.addAll(EventType.names());
        else if(args.length==2&&args[0].equalsIgnoreCase("zaplanuj"))
            result.addAll(EventType.names());
        else if(args.length==3&&args[0].equalsIgnoreCase("wlacz"))
            result.addAll(List.of("30m","1h","2h","6h","12h","1d","3d","7d"));
        else if(args.length==4&&args[0].equalsIgnoreCase("wlacz"))
            result.addAll(List.of("x1","x1.5","x2","x3"));
        else if(args.length==3&&args[0].equalsIgnoreCase("zaplanuj"))
            result.addAll(List.of("1","5","15","30","60","120","1440"));
        else if(args.length==4&&args[0].equalsIgnoreCase("zaplanuj"))
            result.addAll(List.of("30m","1h","2h","3h"));
        String typed=args[args.length-1].toLowerCase(Locale.ROOT);
        return result.stream().filter(s->s.startsWith(typed)).toList();
    }
}
