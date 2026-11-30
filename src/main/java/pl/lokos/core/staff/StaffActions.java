package pl.lokos.core.staff;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import pl.lokos.core.helpers.CommandTexts;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Shared implementations only: one Paper BasicCommand per user-visible root. */
public final class StaffActions {
    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final StaffManager service;
    private final InventoryAudit inventoryAudit;
    public StaffActions(JavaPlugin plugin,RankManager ranks,StaffManager service,InventoryAudit audit){
        this.plugin=plugin;this.ranks=ranks;this.service=service;this.inventoryAudit=audit;
    }
    private static String commandText(String id,String fallback,String... variables){
        String text=fallback
                .replace("{command}",id);
        for(int index=0;index+1<variables.length;index+=2)
            text=text.replace("{"+variables[index]+"}",variables[index+1]);
        return text;
    }
    private boolean sub(CommandSender sender,String permission){
        return CoreAccess.permitted(sender,ranks,permission);
    }
    private static Player online(String name){
        return Bukkit.getPlayerExact(name);
    }
    private static Player mustOnline(String name){
        Player player=online(name);
        if(player==null||!player.isOnline())throw new IllegalArgumentException("Gracz "+name+" nie jest online.");
        return player;
    }
    private static Player self(CommandSender sender){
        if(!(sender instanceof Player player))
            throw new IllegalArgumentException("Z konsoli podaj nick gracza.");
        return player;
    }
    /** Wspólny formatter chatowych zgłoszeń: gracz nie może podszyć się pod kolory administracji. */
    public static net.kyori.adventure.text.Component safeHelpop(String template,String sender,String text){
        String format=template.replace("{player}",sender);
        String[] halves=format.split("\\{message\\}",-1);
        net.kyori.adventure.text.Component result=pl.lokos.core.helpers.Colors.color(halves[0]);
        for(int i=1;i<halves.length;i++){
            result=result.append(net.kyori.adventure.text.Component.text(text));
            result=result.append(pl.lokos.core.helpers.Colors.color(halves[i]));
        }
        return result;
    }
    private static boolean enable(String value) {
        return switch(value.toLowerCase(Locale.ROOT)){
            case "on","wlacz","włącz","true"->true;
            case "off","wylacz","wyłącz","false"->false;
            default -> throw new IllegalArgumentException("Użyj wlacz albo wylacz.");
        };
    }
    private static boolean isToggle(String text){
        return List.of("on","off","wlacz","włącz","wylacz","wyłącz").contains(text.toLowerCase(Locale.ROOT));
    }


    public void tp(CommandSender sender,String[] args){
        if(args.length==0){CommandTexts.help(sender,"tp");return;}
        boolean group=args[0].equals("*");
        if(group&&!sub(sender,"core.tp.all")){Messages.unknown(sender);return;}
        if(args.length==1){
            if(group){
                Player actor=self(sender);
                Location destination=actor.getLocation().clone();
                int count=0;
                for(Player target:Bukkit.getOnlinePlayers()) {
                    if(target.equals(actor))continue;
                    teleport(target,destination);
                    count++;
                }
                Messages.success(sender,commandText("tp","Rozpoczęto teleportację {count} graczy do Ciebie.","count",String.valueOf(count)));
                return;
            }
            Player destination=mustOnline(args[0]);
            if(sender instanceof Player actor){
                if(actor.equals(destination)){
                    Messages.unchanged(sender,commandText("tp","Jesteś już tą osobą."));return;
                }
                teleport(actor,destination.getLocation());
                Messages.info(sender,commandText("tp","Przenoszę do {player}.","player",destination.getName()));
            }else throw new IllegalArgumentException(commandText("tp","Z konsoli użyj /{command} <nick|*> <x> <y> <z>."));
            return;
        }
        if(args.length==2){
            if(!sub(sender,"core.tp.others")){Messages.unknown(sender);return;}
            Player destination=mustOnline(args[1]);
            var targets=group?List.copyOf(Bukkit.getOnlinePlayers()):List.of(mustOnline(args[0]));
            if(targets.isEmpty()){Messages.info(sender,"Brak graczy online.");return;}
            Location location=destination.getLocation().clone();
            for(Player target:targets)if(target.isOnline()&&destination.isOnline())teleport(target,location);
            Messages.success(sender,"Zlecono teleportację do "+destination.getName()+".");return;
        }
        if(args.length!=3 && args.length!=4){
            CommandTexts.help(sender,"tp");return;
        }
        Player actor;
        String[] coords;
        if(args.length==3){
            actor=self(sender);
            coords=args;
        }else{
            if(!group && !sub(sender,"core.tp.others")){Messages.unknown(sender);return;}
            actor=group?null:mustOnline(args[0]);
            coords=Arrays.copyOfRange(args,1,4);
        }
        Collection<? extends Player> targets=group?Bukkit.getOnlinePlayers():List.of(actor);
        if(targets.isEmpty()){Messages.unchanged(sender,commandText("tp","Brak graczy online."));return;}
        Map<Player,Location> planned=new LinkedHashMap<>();
        for(Player target:targets) {
            Location current=target.getLocation();
            // Standardowo współrzędne i świat są względem wykonującego komendę,
            // a z konsoli (bez pozycji) względem wskazanego celu.
            Location origin=sender instanceof Player issuer?issuer.getLocation():current;
            // Wszystkie cele walidujemy PRZED pierwszą teleportacją.
            double x=StaffParsers.coordinate(coords[0],origin.getX(),service.settings().maxTeleportCoordinate());
            double y=StaffParsers.coordinate(coords[1],origin.getY(),service.settings().maxTeleportCoordinate());
            double z=StaffParsers.coordinate(coords[2],origin.getZ(),service.settings().maxTeleportCoordinate());
            if(y<origin.getWorld().getMinHeight()||y>=origin.getWorld().getMaxHeight())
                throw new IllegalArgumentException(commandText("tp","Y poza zakresem wysokości świata {world}.","world",origin.getWorld().getName()));
            Location destination=new Location(origin.getWorld(),x,y,z,current.getYaw(),current.getPitch());
            if(current.getWorld().equals(destination.getWorld())&&current.distanceSquared(destination)<0.01)continue;
            planned.put(target,destination);
        }
        if(planned.isEmpty()){
            Messages.unchanged(sender,commandText("tp","Wszyscy wskazani gracze są już na tych współrzędnych."));return;
        }
        planned.forEach(this::teleport);
        Messages.success(sender,commandText("tp","Rozpoczęto teleportację {count} graczy.","count",String.valueOf(planned.size())));
    }
    private void teleport(Player target,Location destination){
        if(!target.isOnline()||Bukkit.getPlayer(target.getUniqueId())!=target||destination==null||destination.getWorld()==null)return;
pl.lokos.core.helpers.CrossWorldTeleport.prepare(target,destination);
        target.teleportAsync(destination).whenComplete((ok,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(!target.isOnline())return;
                if(error!=null||!Boolean.TRUE.equals(ok))
                    Messages.error(target,commandText("tp","Teleportacja nie powiodła się."));
                else Messages.success(target,commandText("tp","Teleportowano pomyślnie."));
            });
        });
    }

    public void vanish(CommandSender sender,String[] args){
        if(args.length>2){CommandTexts.help(sender,"vanish");return;}
        Player target;
        Boolean selected=null;
        if(args.length==0)target=self(sender);
        else if(isToggle(args[0])){
            selected=enable(args[0]);
            if(args.length==2){
                if(!sub(sender,"core.vanish.others")){Messages.unknown(sender);return;}
                target=mustOnline(args[1]);
            }else target=self(sender);
        }else{
            if(!sub(sender,"core.vanish.others")){Messages.unknown(sender);return;}
            target=mustOnline(args[0]);
            if(args.length==2)selected=enable(args[1]);
        }
        boolean next=selected!=null?selected:!service.manualVanished(target);
        if(next==service.manualVanished(target)){
            Messages.unchanged(sender,next
                    ?commandText("vanish","Vanish jest już włączony.")
                    :commandText("vanish","Vanish jest już wyłączony."));return;
        }
        boolean result=next;
        complete(sender,service.vanish(target,next,sender),
                result?commandText("vanish","Włączono vanish.")
                        :target.getGameMode()==GameMode.SPECTATOR?"Wyłączono ręczny vanish. Tryb obserwatora nadal Cię ukrywa.":commandText("vanish","Wyłączono vanish."));
        if(sender!=target)Messages.info(target,result
                ?commandText("vanish","Vanish został włączony przez administrację.")
                :commandText("vanish","Vanish został wyłączony przez administrację."));
    }

    public void helpop(CommandSender sender,String[] args){
        Player player=self(sender);
        if(service.staffChecks()!=null&&service.staffChecks().helpop(player,args))return;
        if(args.length==0){CommandTexts.help(sender,"helpop");return;}
        // Administration answers a report from any mode: "/helpop odpisz <nick> <odpowiedź>".
        var relay=service.networkHelpop();
        if(relay!=null&&args[0].equalsIgnoreCase("odpisz")&&service.helpopStaff(player)){
            if(args.length<3){Messages.usage(sender,"/helpop odpisz <nick> <odpowiedź>");return;}
            String answer=String.join(" ",java.util.Arrays.copyOfRange(args,2,args.length));
            if(relay.reply(player,args[1],answer))Messages.success(sender,"Odpowiedź wysłana do "+args[1]+".");
            else Messages.error(sender,"Nie wysłano odpowiedzi. Sprawdź nick i treść.");
            return;
        }
        String text=String.join(" ",args).trim();
        if(text.isBlank()||text.length()>service.settings().helpopMaxLength())
            throw new IllegalArgumentException(commandText("helpop","Zgłoszenie musi mieć 1-{max} znaków.","max",String.valueOf(service.settings().helpopMaxLength())));
        List<? extends Player> receivers=Bukkit.getOnlinePlayers().stream()
                .filter(service::helpopStaff).toList();
        var network=service.networkHelpop();
        // With the network relay the administration of every mode receives the report, so nobody here is fine.
        if(receivers.isEmpty()&&network==null){
            Messages.error(sender,commandText("helpop","Brak administracji online mogącej odebrać zgłoszenie."));return;
        }
        if(!service.helpopAllowed(player.getUniqueId(),System.currentTimeMillis())
                && !sub(player,"core.helpop.bypass.cooldown")){
            long wait=service.helpopWait(player.getUniqueId(),System.currentTimeMillis());
            if(wait>0){pl.lokos.core.helpers.WaitTime.tell(player,"wyślesz kolejne zgłoszenie do administracji",wait);return;}
            Messages.unchanged(sender,commandText("helpop","Poczekaj przed następnym zgłoszeniem do administracji."));return;
        }
        if(network!=null){
            network.send(player,text);
            Messages.success(sender,commandText("helpop","Wysłano zgłoszenie do administracji (Survival). Odpowiedź dostaniesz na czacie."));
            return;
        }
        net.kyori.adventure.text.Component rendered=
                safeHelpop(service.settings().helpopFormat(),player.getName(),text);
        for(Player viewer:receivers){viewer.sendMessage(rendered);StaffAlertText.sound(viewer);}
        Messages.success(sender,commandText("helpop","Wysłano zgłoszenie do administracji."));
    }

    public void gamemode(CommandSender sender,String[] args){
        if(args.length<1||args.length>2){CommandTexts.help(sender,"gamemode");return;}
        Player target;GameMode mode;
        if(args.length==1){target=self(sender);mode=StaffParsers.gameMode(args[0]);}
        else{
            GameMode first=null;
            try{first=StaffParsers.gameMode(args[0]);}catch(IllegalArgumentException ignored){}
            if(first!=null){mode=first;target=mustOnline(args[1]);}
            else{target=mustOnline(args[0]);mode=StaffParsers.gameMode(args[1]);}
        }
        if(!target.equals(sender)&&!sub(sender,"core.gamemode.others")){
            Messages.unknown(sender);return;
        }
        if(target.getGameMode()==mode){Messages.unchanged(sender,commandText("gamemode","Ten gracz ma już tryb {mode}.","mode",StaffParsers.gameModeName(mode)));return;}
        target.setGameMode(mode);
        if(target.getGameMode()!=mode){Messages.error(sender,"Zmiana trybu została zablokowana przez bieżący stan gracza.");return;}
        if(sender==target)Messages.success(sender,"Twój tryb gry: "+StaffParsers.gameModeName(mode)+".");
        else Messages.success(sender,commandText("gamemode","Ustawiono tryb {mode} dla {player}.","mode",StaffParsers.gameModeName(mode),"player",target.getName()));
        if(sender!=target)Messages.info(target,commandText("gamemode","Twój tryb gry: {mode}.","mode",StaffParsers.gameModeName(mode)));
    }

    public void fly(CommandSender sender,String[] args){
        if(args.length>2){CommandTexts.help(sender,"fly");return;}
        Player target;
        Boolean desired=null;
        if(args.length==0)target=self(sender);
        else if(isToggle(args[0])) {
            desired=enable(args[0]);
            if(args.length==2){
                if(!sub(sender,"core.fly.others")){Messages.unknown(sender);return;}
                target=mustOnline(args[1]);
            }else target=self(sender);
        }else{
            target=mustOnline(args[0]);
            if(target!=sender && !sub(sender,"core.fly.others")){Messages.unknown(sender);return;}
            if(args.length==2)desired=enable(args[1]);
        }
        boolean enabled=desired!=null?desired:!target.getAllowFlight();
        if(target.getAllowFlight()==enabled){
            Messages.unchanged(sender,enabled
                    ?commandText("fly","Latanie jest już włączone.")
                    :commandText("fly","Latanie jest już wyłączone."));return;
        }
        if(!enabled && (target.getGameMode()==GameMode.CREATIVE||target.getGameMode()==GameMode.SPECTATOR))
            throw new IllegalArgumentException(commandText("fly","Nie można wyłączyć latania w tym trybie gry."));
        if(!enabled)target.setFlying(false);
        target.setAllowFlight(enabled);
        Messages.success(sender,commandText("fly",enabled?"Włączono latanie dla {player}.":"Wyłączono latanie dla {player}.","player",target.getName()));
        if(target!=sender)Messages.info(target,commandText("fly",enabled?"Włączono Ci latanie.":"Wyłączono Ci latanie."));
        service.audit(sender instanceof Player p?p:target,
                (sender==target?"":("ustawił "+target.getName()+": "))
                        +(enabled?"włączył fly":"wyłączył fly"),"core.fly.monitor");
    }

    public void broadcast(CommandSender sender,String[] args){
        if(args.length==1&&args[0].equalsIgnoreCase("anuluj")){
            Messages.info(sender,service.cancelMaintenance()
                    ?commandText("broadcast","Anulowano zaplanowane prace serwisowe.")
                    :commandText("broadcast","Nie ma zaplanowanego restartu ani wyłączenia."));
            return;
        }
        if(args.length>=1&&(args[0].equalsIgnoreCase("restart")
                ||args[0].equalsIgnoreCase("stop"))){
            if(args.length<2||args.length>3)throw new IllegalArgumentException(
                    commandText("broadcast","Użyj /{command} restart <3m|10 sekund> lub /{command} stop <3m>; /{command} anuluj."));
            String maintenanceTime=String.join(" ",Arrays.copyOfRange(args,1,args.length));
            int delay=StaffParsers.duration(maintenanceTime,3600);
            service.scheduleMaintenance(args[0].equalsIgnoreCase("restart")
                    ?MaintenanceShutdown.Operation.RESTART:MaintenanceShutdown.Operation.STOP,delay);
            Messages.success(sender,commandText("broadcast","{operation} serwera za {seconds} sekund. Anulowanie: /{command} anuluj.","operation",args[0].equalsIgnoreCase("restart")
                            ?commandText("broadcast","Restart")
                            :commandText("broadcast","Wyłączenie"),"seconds",String.valueOf(delay)));
            return;
        }
        if(args.length==0){
            CommandTexts.help(sender,"broadcast");
            return;
        }
        // /broadcast wylacz is deliberately removed: one-shot Titles do not
        // remain on a BossBar and therefore cannot be manually disabled.
        if(args.length==1&&(args[0].equalsIgnoreCase("wylacz")
                ||args[0].equalsIgnoreCase("wyłącz"))){
            throw new IllegalArgumentException("Usunięto /broadcast wylacz. Użyj /broadcast <treść>.");
        }
        String text=String.join(" ",args).strip();
        service.broadcast(text);
        Messages.success(sender,"Wyświetlono ogłoszenie na ekranach graczy.");

    }

    public void inventory(CommandSender sender,String[] args){
        if(args.length!=2){CommandTexts.help(sender,"inventoryopen");return;}
        Player viewer=self(sender);
        Player target=mustOnline(args[1]);
        String type=args[0].toLowerCase(Locale.ROOT);
        Inventory opened;
        switch(type){
            case "eq","inventory","ekwipunek" -> opened=target.getInventory();
            case "enderchest","ender","ec" ->{
                if(!sub(sender,"core.inventoryopen.enderchest")){Messages.unknown(sender);return;}
                opened=target.getEnderChest();
            }
            default -> {CommandTexts.help(sender,"inventoryopen");return;}
        }
        viewer.openInventory(opened);
        inventoryAudit.track(viewer,opened,type.startsWith("end")||type.equals("ec"));
        Messages.info(sender,commandText("inventoryopen","Otworzono {type} gracza {player}.","type",type,"player",target.getName()));
    }

    public void speed(CommandSender sender,String[] args){
        if(args.length<1||args.length>3){CommandTexts.help(sender,"speed");return;}
        Player target;
        String mode;
        String value;
        if(args.length==1){
            target=self(sender);mode=target.isFlying()?"fly":"walk";value=args[0];
        }else if(args[0].equalsIgnoreCase("walk")||args[0].equalsIgnoreCase("fly")){
            mode=args[0].toLowerCase(Locale.ROOT);
            value=args[1];
            target=args.length==3?mustOnline(args[2]):self(sender);
        }else if(args.length==2){
            target=mustOnline(args[0]);mode=target.isFlying()?"fly":"walk";value=args[1];
        }else{
            CommandTexts.help(sender,"speed");return;
        }
        if(target!=sender&&!sub(sender,"core.speed.others")){Messages.unknown(sender);return;}
        float speed=StaffParsers.speed(value);
        float current=mode.equals("fly")?target.getFlySpeed():target.getWalkSpeed();
        if(Math.abs(current-speed)<0.0001f){Messages.unchanged(sender,commandText("speed","Prędkość jest już tak ustawiona."));return;}
        if(mode.equals("fly"))target.setFlySpeed(speed);else target.setWalkSpeed(speed);
        String kind=mode.equals("fly")?"lotu":"chodzenia";
        if(sender!=target)service.audit(sender,"ustawił prędkość "+kind+" "+value+"/10 dla &e"+target.getName(),"core.speed.monitor");
        Messages.success(sender,sender==target?"Prędkość "+kind+": "+value+"/10.":"Ustawiono prędkość "+kind+" "+value+"/10 graczowi "+target.getName()+".");
        if(sender!=target)Messages.info(target,"Twoja prędkość "+kind+": "+value+"/10.");
    }

    private void complete(CommandSender sender,CompletableFuture<Void> future,String text){
        future.whenComplete((v,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(error==null)Messages.success(sender,text);
                else{
                    Throwable cause=pl.lokos.core.helpers.StateChanges.root(error);
                    if(cause instanceof IllegalArgumentException)
                        Messages.unchanged(sender,cause.getMessage());
                    else {
                        plugin.getLogger().log(java.util.logging.Level.WARNING,
                                "Staff command change failed", cause);
                        Messages.error(sender,"Nie udało się zapisać zmiany. Sprawdź konsolę.");
                    }
                }
            });
        });
    }


    public Collection<String> suggest(StaffCompletions.Action action,CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(args.length==0)return List.of();
        Collection<String> visible=new ArrayList<>();
        for(Player player:Bukkit.getOnlinePlayers()){
            if(sender instanceof Player viewer){
                if(!viewer.canSee(player)||player.equals(viewer))continue;
            }
            visible.add(player.getName());
        }
        return StaffCompletions.forCommand(action,args,visible,node->sub(sender,node),
                sender instanceof Player);
    }
}
