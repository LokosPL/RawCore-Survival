package pl.lokos.core.staff;

import java.util.*;
import java.util.function.Predicate;

/**
 * Przewidywalny TAB per argument i uprawnienie. Bez Bukkit API; kandydatów
 * graczy dostarcza warstwa wykonania, po odfiltrowaniu ukrytych graczy.
 */
public final class StaffCompletions {
    private StaffCompletions(){}
    public enum Action { TP, VANISH, HELPOP, GAMEMODE, FLY, BROADCAST, INVENTORYOPEN, SPEED }

    public static List<String> forCommand(Action kind,String[] args,
            Collection<String> visiblePlayers,Predicate<String> permitted,boolean playerSender) {
        if(args.length==0 || args.length>4)return List.of();
        String root=args[0].toLowerCase(Locale.ROOT);
        List<String> players=List.copyOf(visiblePlayers);
        List<String> options=new ArrayList<>();
        switch(kind){
            case TP -> {
                if(args.length==1){
                    options.addAll(players);
                    if(permitted.test("core.tp.all"))options.add("*");
                    if(playerSender)options.addAll(List.of("~","0","100","-100"));
                }else if(args.length<=4){
                    boolean wildcard=root.equals("*");
                    boolean other=players.stream().anyMatch(v->v.equalsIgnoreCase(root));
                    boolean maySuggest=wildcard?permitted.test("core.tp.all")
                            :other?permitted.test("core.tp.others"):playerSender;
                    if(args.length==2&&maySuggest&&permitted.test("core.tp.others"))options.addAll(players);
                    if(maySuggest)
                        options.addAll(List.of("~",args.length==3?"64":"0","100","-100"));
                }
            }
            case INVENTORYOPEN -> {
                if(args.length==1){
                    options.add("eq");
                    if(permitted.test("core.inventoryopen.enderchest"))options.add("enderchest");
                }else if(args.length==2 && (
                        root.equals("eq")||root.equals("inventory")||root.equals("ekwipunek")
                        || (root.equals("enderchest")||root.equals("ender")||root.equals("ec"))
                        && permitted.test("core.inventoryopen.enderchest")))
                    options.addAll(players);
            }
            case GAMEMODE -> {
                if(args.length==1){
                    if(playerSender||permitted.test("core.gamemode.others"))options.addAll(List.of("0","1","2","3","survival","creative","adventure","spectator"));
                    if(permitted.test("core.gamemode.others"))options.addAll(players);
                }else if(args.length==2 && permitted.test("core.gamemode.others")){
                    boolean modeFirst;try{StaffParsers.gameMode(args[0]);modeFirst=true;}catch(IllegalArgumentException invalid){modeFirst=false;}
                    options.addAll(modeFirst?players:List.of("0","1","2","3","survival","creative","adventure","spectator"));
                }
            }
            case VANISH, FLY -> {
                String other=kind==Action.VANISH?"core.vanish.others":"core.fly.others";
                if(args.length==1){
                    if(playerSender)options.addAll(List.of("wlacz","wylacz"));
                    if(permitted.test(other))options.addAll(players);
                }else if(args.length==2&&permitted.test(other)){
                    if(Set.of("wlacz","wylacz","włącz","wyłącz","on","off").contains(root))
                        options.addAll(players);
                    else options.addAll(List.of("wlacz","wylacz"));
                }
            }
            case SPEED -> {
                if(args.length==1){
                    if(playerSender)options.addAll(List.of("1","2","3","4","5","6","7","8","9","10","walk","fly"));
                    if(permitted.test("core.speed.others"))options.addAll(players);
                }else if(args.length==2){
                    if(root.equals("walk")||root.equals("fly")||permitted.test("core.speed.others"))
                        options.addAll(List.of("1","2","3","4","5","6","7","8","9","10"));
                }else if(args.length==3 && (root.equals("walk")||root.equals("fly"))
                        && permitted.test("core.speed.others"))options.addAll(players);
            }
            case BROADCAST -> {
                if(args.length==1)options.addAll(List.of("restart","stop","anuluj"));
                else if(args.length==2&&(root.equals("restart")||root.equals("stop")))
                    options.addAll(List.of("30s","1m","3m","5m","10m","30m","1h"));
            }
            case HELPOP -> { /* dowolny tekst, nigdy lista nicków administracji: szybki początek albo odpowiedź ekipy */
                boolean staff=permitted.test("core.helpop.receive");
                if(args.length==1){
                    if(staff&&"odpisz".startsWith(root))options.add("odpisz");
                    options.addAll(pl.lokos.core.network.HelpOpRelay.starters(args));
                }else if(args.length==2&&staff&&root.equals("odpisz"))
                    return pl.lokos.core.network.HelpOpRelay.replyTargets(args[1],players);
            }
        }
        String typed=args[args.length-1].toLowerCase(Locale.ROOT);
        return options.stream().distinct().filter(s->s.toLowerCase(Locale.ROOT).startsWith(typed))
                .sorted(String.CASE_INSENSITIVE_ORDER).limit(70).toList();
    }
}
