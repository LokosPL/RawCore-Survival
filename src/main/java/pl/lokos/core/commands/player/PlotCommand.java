package pl.lokos.core.commands.player;

import pl.lokos.core.plots.PlotsState;

import pl.lokos.core.plots.PlotsManager;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;

import java.util.*;

/** /dzialka is command help; /dzialka or core block opens the plot panel. */
public final class PlotCommand implements BasicCommand {
    private final PlotsManager plots;
    private final pl.lokos.core.skins.PlayerCosmetics cosmetics;
    public PlotCommand(PlotsManager plots){this(plots,null);}
    public PlotCommand(PlotsManager plots,pl.lokos.core.skins.PlayerCosmetics cosmetics){
        this.plots=plots;this.cosmetics=cosmetics;
    }
    /** Money of the plot treasury: /dzialka wplac and /dzialka wyplac. */
    public interface Treasury { void move(Player player,String amount,boolean deposit); }
    private Treasury treasury=(player,amount,deposit)->Messages.info(player,"Skarbiec działki jest jeszcze przygotowywany.");
    public PlotCommand treasury(Treasury value){treasury=value;return this;}
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!(sender instanceof Player p)){
            Messages.info(sender,"/dzialka dostępna tylko dla gracza.");return;
        }
        if(args.length==0){plots.open(p);return;}
        try{
            String cmd=args[0].toLowerCase(Locale.ROOT);
            switch(cmd){
                case "wolne", "wolnemiejsce" -> {
                    if(args.length!=1)throw new IllegalArgumentException("/dzialka wolne");
                    plots.suggestFreeSpots(p);
                }
                case "gui" -> {if(args.length!=1)throw new IllegalArgumentException("/dzialka");
                    plots.open(p);}
                case "status", "info" -> {
                    if(args.length!=1)throw new IllegalArgumentException("/dzialka status");
                    plots.status(p);
                }
                case "top" -> {if(args.length!=1)throw new IllegalArgumentException("/dzialka top");
                    plots.listTop(p);}
                case "punkty" -> {if(args.length!=1)throw new IllegalArgumentException("/dzialka punkty");
                    plots.openPoints(p);}
                case "opusc", "opuść" -> {
                    if(args.length!=1)throw new IllegalArgumentException("/dzialka opusc");
                    plots.leavePlot(p);
                }
                case "dolacz" -> {
                if(args.length!=1)throw new IllegalArgumentException("/dzialka dolacz");
                plots.acceptInvitation(p);
            }
            case "odrzuc" -> {
                if(args.length!=1)throw new IllegalArgumentException("/dzialka odrzuc");
                plots.declineInvitation(p);
            }
            case "dodaj", "zapros" -> {
                    if(args.length!=2)throw new IllegalArgumentException("/dzialka dodaj <nick>");
                    Player target=Bukkit.getPlayerExact(args[1]);
                    if(target==null||(cosmetics!=null&&cosmetics.hiddenFrom(p,target)))
                        throw new IllegalArgumentException("Gracz musi być online.");
                    plots.addMember(p,target);
                }
                case "wyrzuc" -> {
                    if(args.length!=2)throw new IllegalArgumentException("/dzialka wyrzuc <nick>");
                    plots.removeMember(p,member(p,args[1]));
                }
                case "prawa" -> {
                    if(args.length!=3)throw new IllegalArgumentException(
                            "/dzialka prawa <nick> <"+String.join("|",java.util.Arrays.stream(pl.lokos.core.plots.PlotRight.values()).map(pl.lokos.core.plots.PlotRight::id).toList())+">");
                    plots.toggleRight(p,member(p,args[1]),args[2].toLowerCase(Locale.ROOT));
                }
                case "sojusz" -> {
                    if(args.length!=3)throw new IllegalArgumentException(
                            "/dzialka sojusz <zapros|akceptuj|zerwij> <nick>");
                    plots.alliance(p,args[1].toLowerCase(Locale.ROOT),args[2]);
                }
                case "wojna" -> {
                    if(args.length!=3)throw new IllegalArgumentException(
                            "/dzialka wojna <wyzwij|akceptuj> <nick>");
                    plots.war(p,args[1].toLowerCase(Locale.ROOT),args[2]);
                }
                case "skarbiec" -> {if(args.length!=1)throw new IllegalArgumentException("/dzialka skarbiec");plots.openTreasury(p);}
                case "wplac", "wpłać", "wyplac", "wypłać" -> {
                    boolean deposit=cmd.startsWith("wp");
                    if(args.length!=2)throw new IllegalArgumentException("/dzialka "+(deposit?"wplac":"wyplac")+" <kwota>");
                    treasury.move(p,args[1],deposit);
                }
                case "exp" -> {
                    if(args.length!=3)throw new IllegalArgumentException(
                            "/dzialka exp wplac <punkty|wszystko> albo wyplac <1-64 butelek>");
                    boolean all=args[2].equalsIgnoreCase("wszystko");
                    if(args[1].equalsIgnoreCase("wplac"))plots.depositExperience(p,all?Integer.MAX_VALUE:Integer.parseInt(args[2]));
                    else if(args[1].equalsIgnoreCase("wyplac"))plots.bottleExperience(p,all?64:Integer.parseInt(args[2]));
                    else throw new IllegalArgumentException("Użyj wplac albo wyplac.");
                }
                case "ulepsz" -> {
                    if(args.length!=2||!Set.of("tarcza","generator","maskowanie")
                            .contains(args[1].toLowerCase(Locale.ROOT)))
                        throw new IllegalArgumentException(
                                "/dzialka ulepsz <generator|maskowanie>");
                    String upgrade=args[1].equalsIgnoreCase("generator")
                            ?"tarcza":args[1].toLowerCase(Locale.ROOT);
                    plots.upgradeBarrier(p,upgrade);
                }
                case "magazyn-audyt" -> {
                    if(args.length!=2)
                        throw new IllegalArgumentException(
                                "/dzialka magazyn-audyt <id_dzialki> — tylko administracja");
                    plots.warehouseAudit(p,args[1]);
                }
                case "exp-audyt" -> {
                    if(args.length!=2)
                        throw new IllegalArgumentException(
                                "/dzialka exp-audyt <id_dzialki> — tylko administracja");
                    plots.expAudit(p,args[1]);
                }
                case "farmer-status" -> {
                    if(args.length!=2)
                        throw new IllegalArgumentException(
                                "/dzialka farmer-status <id_dzialki> — tylko administracja");
                    plots.pendingFarmerStatus(p,args[1]);
                }
                case "farmer-anuluj" -> {
                    if(args.length!=2)
                        throw new IllegalArgumentException(
                                "/dzialka farmer-anuluj <id_dzialki> — tylko administracja");
                    plots.cancelPendingFarmer(p,args[1]);
                }
                case "sklep" -> {
                    if(args.length!=1)throw new IllegalArgumentException("/dzialka sklep");
                    plots.shop(p);
                }
                case "dziennik" -> {
                    if(args.length!=1)throw new IllegalArgumentException("/dzialka dziennik");
                    plots.audit(p);
                }
                case "usun" -> {
                    if(args.length>2)throw new IllegalArgumentException("/dzialka usun [potwierdz]");
                    plots.delete(p,args.length==2?args[1]:"");
                }
                case "tp", "spawn", "teleportuj" -> {
                    if(args.length!=1)throw new IllegalArgumentException("/dzialka tp");
                    plots.teleport(p);
                }
                default -> help(p);
            }
        }catch(IllegalArgumentException ex){Messages.error(p,ex.getMessage());}
    }
    private UUID member(Player actor,String name){
        PlotsState.Plot plot=plots.memberPlot(actor);
        if(plot==null)throw new IllegalArgumentException("Nie należysz do działki.");
        for(String raw:plot.members().keySet()){
            UUID uuid=UUID.fromString(raw);
            String nick=Optional.ofNullable(Bukkit.getOfflinePlayer(uuid).getName()).orElse(raw);
            if(nick.equalsIgnoreCase(name)||raw.equalsIgnoreCase(name))return uuid;
        }
        throw new IllegalArgumentException("Gracz nie jest członkiem działki.");
    }
    private static void help(CommandSender sender){
        Messages.title(sender,"&#72CFED⌂ DZIAŁKI • PODSTAWOWE KOMENDY");
        for(String line:List.of(
                "&#FFE47A/dzialka &#687A8C— &#A8B7C9Panel działki",
                "&#FFE47A/dzialka status &#687A8C— &#A8B7C9Teren, ochrona, farmer i magazyn",
                "&#FFE47A/dzialka tp / spawn / teleportuj &#687A8C— &#A8B7C9Teleport",
                "&#FFE47AZaplecze I &#687A8C— &#A8B7C9Kliknij łóżko na działce, aby wybrać własne miejsce powrotu",
                "&#FFE47A/dzialka dodaj / zapros <nick> &#687A8C— &#A8B7C9Zaproś gracza",
                "&#FFE47A/dzialka dolacz &#687A8C— &#A8B7C9Dołącz z zaproszenia",
                "&#FFE47A/dzialka opusc &#687A8C— &#A8B7C9Opuść działkę",
                "&#FFE47A/dzialka top &#687A8C— &#A8B7C9Ranking działek",
                "&#FFE47A/dzialka punkty &#687A8C— &#A8B7C9Skąd są punkty, ranga i dary",
                "&#FFE47A/dzialka wolne &#687A8C— &#A8B7C9Znajdź wolny obszar"))
            Messages.line(sender,"&#687A8C» "+line);
        Messages.title(sender,"&#FFBE70RANKING, MAGAZYN I ROZWÓJ");
        for(String line:List.of(
                "&#FFE47A/topki &#687A8C— &#A8B7C9Wszystkie aktualne rankingi",
                "&#FFE47A/dzialka exp wplac <punkty|wszystko> / wyplac <butelki> &#687A8C— &#A8B7C9Doświadczenie w magazynie",
                "&#FFE47A/dzialka dziennik &#687A8C— &#A8B7C9Historia i filtry działań",
                "&#FFE47A/dzialka sklep &#687A8C— &#A8B7C9Specjalne przedmioty",
                "&#FFE47A/dzialka ulepsz <generator|maskowanie> &#687A8C— &#A8B7C9Ochrona",
                "&#FFE47A/dzialka prawa <nick> <prawo> &#687A8C— &#A8B7C9Prawa członka",
                "&#FFE47A/dzialka sojusz <zapros|akceptuj|zerwij> <nick>",
                "&#FFE47A/dzialka wojna <wyzwij|akceptuj> <nick>",
                "&#FFE47A/dzialka usun potwierdz &#687A8C— &#FF727FNieodwracalne"))
            Messages.line(sender,"&#687A8C» "+line);
        Messages.line(sender,"&#A8B7C9Punkty zdobywasz przez realną rozbudowę działki.");
        Messages.line(sender,"&#89E5B0Resztę ustawisz w panelu /dzialka.");
    }
    /** Whitelisted second arguments independent of online players or plot membership. */
    static List<String> secondArgumentOptions(String action){
        if(action==null)return List.of();
        return switch(action.toLowerCase(Locale.ROOT)){
            case "usun" -> List.of("potwierdz");
            case "sojusz" -> List.of("zapros","akceptuj","zerwij");
            case "wojna" -> List.of("wyzwij","akceptuj");
            case "wplac","wyplac" -> List.of("100","500","1000","5000","10000");
            case "exp" -> List.of("wplac","wyplac");
            case "ulepsz" -> List.of("generator","maskowanie");
            default -> List.of();
        };
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length==0)return List.of();
        List<String> values=new ArrayList<>();
        if(args.length==1)values.addAll(List.of("gui","info","status","top","punkty","dodaj","zapros","dolacz","odrzuc","opusc","wolne","wyrzuc","prawa",
                "skarbiec","wplac","wyplac","tp","spawn","teleportuj","sojusz","wojna","exp","ulepsz","sklep",
                "dziennik","usun"));
        if(args.length==1&&source.getSender() instanceof Player staff
                &&plots.canAdmin(staff))
            values.addAll(List.of("farmer-status","farmer-anuluj","exp-audyt","magazyn-audyt"));
        if(args.length==2){
            if((args[0].equalsIgnoreCase("farmer-anuluj")
                    ||args[0].equalsIgnoreCase("farmer-status")
                    ||args[0].equalsIgnoreCase("exp-audyt")
                    ||args[0].equalsIgnoreCase("magazyn-audyt"))
                    &&source.getSender() instanceof Player staff
                    &&plots.canAdmin(staff))
                values.addAll(plots.state().plots().keySet());
            if(args[0].equalsIgnoreCase("dodaj")||args[0].equalsIgnoreCase("zapros")){
                for(Player p:Bukkit.getOnlinePlayers()){
                    if(source.getSender() instanceof Player viewer
                            &&(p.equals(viewer)||!viewer.canSee(p)
                            ||(cosmetics!=null&&cosmetics.hiddenFrom(viewer,p))))continue;
                    values.add(p.getName());
                }
            }else{
                values.addAll(secondArgumentOptions(args[0]));
                if(args[0].equalsIgnoreCase("wyrzuc")||
                        args[0].equalsIgnoreCase("prawa")){
                if(source.getSender() instanceof Player actor){
                    PlotsState.Plot plot=plots.memberPlot(actor);
                    if(plot!=null)for(String raw:plot.members().keySet()){
                        String nick=Bukkit.getOfflinePlayer(UUID.fromString(raw)).getName();
                        values.add(nick==null?raw:nick);
                    }
                }
            }
            }
        }
        if(args.length==3&&args[0].equalsIgnoreCase("prawa"))
            for(var right:pl.lokos.core.plots.PlotRight.values())values.add(right.id());
        if(args.length==3&&(args[0].equalsIgnoreCase("sojusz")
                ||args[0].equalsIgnoreCase("wojna"))){
            for(PlotsState.Plot plot:plots.state().plots().values())
                values.add(plot.ownerName());
        }
        if(args.length==3&&args[0].equalsIgnoreCase("exp")){
            values.addAll(args[1].equalsIgnoreCase("wplac")?List.of("100","500","1000","wszystko"):List.of("1","8","16","32","64"));
        }
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
        return values.stream().filter(v->v.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
