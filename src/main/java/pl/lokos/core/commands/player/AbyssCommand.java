package pl.lokos.core.commands.player;

import pl.lokos.core.abyss.AbyssDragonElement;
import pl.lokos.core.abyss.AbyssManager;
import pl.lokos.core.abyss.AbyssReactorManager;
import pl.lokos.core.abyss.AbyssGui;
import pl.lokos.core.abyss.AbyssHologramService;
import pl.lokos.core.abyss.NetherAdmissionController;
import pl.lokos.core.abyss.NetherScheduleService;
import java.time.DayOfWeek;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;

/** Staff-only diagnostics; player progression lives in /wydarzenia. */
public final class AbyssCommand implements BasicCommand {
    private final AbyssManager abyss;
    private final AbyssReactorManager reactors;
    private final AbyssGui gui;
    private final RankManager ranks;
    private final AbyssHologramService holograms;
    public AbyssCommand(AbyssManager abyss,AbyssReactorManager reactors,AbyssGui gui,
                        RankManager ranks,AbyssHologramService holograms){
        this.abyss=abyss;this.reactors=reactors;this.gui=gui;this.ranks=ranks;
        this.holograms=Objects.requireNonNull(holograms);
    }
    /** Exploration and raid entry are available to every authenticated player. */
    @Override public boolean canUse(CommandSender sender){return true;}
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(sender instanceof Player player && abyss.authenticationBlocked(player)){
            Messages.error(sender,"Ta funkcja jest teraz niedostępna.");return;
        }
        if(args.length==0){
            if(sender instanceof Player player)gui.open(player);
            else Messages.info(sender,abyss.status());
            return;
        }
        String action=args[0].toLowerCase(Locale.ROOT);
        if(action.equals("status")){
            if(args.length!=1){Messages.info(sender,"Użycie: /otchlan status");return;}
            NetherAdmissionController gate=abyss.netherAdmission();
            Messages.info(sender,gate==null
                    ?"OTCHŁAŃ • CHWILOWO NIEDOSTĘPNA"
                    :gate.status());
            if(abyss.enabled())Messages.info(sender,abyss.status());
            return;
        }
        if(action.equals("diagnoza")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){
                Messages.unknown(sender);return;
            }
            if(args.length!=1){Messages.info(sender,"Użycie: /otchlan diagnoza");return;}
            NetherAdmissionController gate=abyss.netherAdmission();
            if(gate==null){Messages.error(sender,"Nether: kontroler nie zainicjalizowany.");return;}
            Messages.title(sender,"OTCHŁAŃ • AUDYT DOSTĘPU");
            for(String line:gate.diagnosticLines())Messages.info(sender,line);
            Messages.info(sender,"Bez zmian SQL, plików, .lock ani UUID. Recovery: runbook PR #3.");
            return;
        }
        if(action.equals("wrota")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){Messages.unknown(sender);return;}
            if(args.length==1){Messages.info(sender,abyss.buildGate());return;}
            if(args.length==2&&args[1].equalsIgnoreCase("cofnij")){Messages.info(sender,abyss.undoGate());return;}
            Messages.info(sender,"Użycie: /otchlan wrota  lub  /otchlan wrota cofnij");return;
        }
        if(action.equals("podglad")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){Messages.unknown(sender);return;}
            if(sender instanceof Player player)abyss.preview(player);else Messages.error(sender,"To polecenie wymaga gracza.");
            return;
        }
        if(action.equals("smok")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){Messages.unknown(sender);return;}
            var element=args.length==2?DRAGONS.get(args[1].toLowerCase(Locale.ROOT)):null;
            if(element==null){Messages.info(sender,"Użycie: /otchlan smok <"+String.join("|",DRAGONS.keySet())+">. Otwiera wrota Endu bez rytuału.");return;}
            abyss.openByStaff(sender,element);return;
        }
        if(action.equals("hologram")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){
                Messages.unknown(sender);return;
            }
            if(args.length!=2||!args[1].equalsIgnoreCase("ustaw")){
                Messages.info(sender,"Użycie: /otchlan hologram ustaw");return;
            }
            if(!(sender instanceof Player player)){
                Messages.error(sender,"Spójrz na blok w grze i wpisz /otchlan hologram ustaw.");
                return;
            }
            holograms.setAtTarget(player);
            return;
        }
        if(action.equals("nether")&&args.length==2){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){
                Messages.unknown(sender);return;
            }
            NetherAdmissionController gate=abyss.netherAdmission();
            if(gate==null){Messages.error(sender,"Harmonogram nie jest gotowy.");return;}
            NetherScheduleService.Mode mode=switch(args[1].toLowerCase(Locale.ROOT)){
                case "otworz" -> NetherScheduleService.Mode.OPEN;
                case "zamknij" -> NetherScheduleService.Mode.CLOSED;
                case "auto" -> NetherScheduleService.Mode.AUTO;
                default -> null;
            };
            if(mode==null){Messages.info(sender,"Użycie: /otchlan nether <otworz|zamknij|auto>");return;}
            gate.acknowledge(sender,gate.mode(mode));
            return;
        }
        if(action.equals("harmonogram")){
            NetherAdmissionController gate=abyss.netherAdmission();
            if(gate==null){Messages.error(sender,"Harmonogram jeszcze niegotowy.");return;}
            if(args.length==1){
                Messages.info(sender,"⛧ Nether: "+gate.status());
                for(DayOfWeek day:DayOfWeek.values())
                    Messages.info(sender,day+": "
                            +gate.days().getOrDefault(day.name(),"—"));
                return;
            }
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){
                Messages.unknown(sender);return;
            }
            if(args.length<3){
                Messages.info(sender,"/otchlan harmonogram ustaw <dzien> <HH:mm-HH:mm>");
                Messages.info(sender,"/otchlan harmonogram wylacz <dzien>");
                return;
            }
            DayOfWeek day=parseDay(args[2]);
            if(day==null){Messages.error(sender,"Nieznany dzień tygodnia.");return;}
            try {
                if(args[1].equalsIgnoreCase("wylacz")&&args.length==3){
                    gate.acknowledge(sender,gate.day(day,"wylacz"));
                }else if(args[1].equalsIgnoreCase("ustaw")&&(args.length==4||args.length==5)){
                    String hours=args.length==5?args[3]+"-"+args[4]:args[3];
                    gate.acknowledge(sender,gate.day(day,hours));
                }else Messages.info(sender,"Użycie: /otchlan harmonogram ustaw <dzien> <18:00-00:00>");
            }catch(IllegalArgumentException invalid){
                Messages.error(sender,"Błędne okno: "+invalid.getMessage());
            }
            return;
        }
        if(action.equals("skrytka")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){
                Messages.unknown(sender);return;
            }
            if(args.length!=3||!Set.of("wydano","nie_wydano")
                    .contains(args[2].toLowerCase(Locale.ROOT))){
                Messages.error(sender,"Użycie: /otchlan skrytka <nonce> <wydano|nie_wydano>");return;
            }
            try{
                String nonce=UUID.fromString(args[1]).toString();
                abyss.reconcileTreasure(sender,nonce,args[2].equalsIgnoreCase("wydano"));
            }catch(IllegalArgumentException invalid){
                Messages.error(sender,"Nieprawidłowy UUID rezerwacji skrytki.");
            }
            return;
        }
        if(action.equals("audyt")||action.equals("rozlicz")){
            if(!CoreAccess.admin(sender,ranks,"core.event.admin")){
                Messages.unknown(sender);return;
            }
            if(action.equals("audyt")){
                if(args.length!=1){Messages.info(sender,"Użycie: /otchlan audyt");return;}
                abyss.listDeliveries(sender);
                abyss.auditTreasures(sender);
                reactors.audit(sender);
                return;
            }
            if(args.length!=3||!Set.of("wydano","nie_wydano").contains(args[2].toLowerCase(Locale.ROOT))){
                Messages.error(sender,"Użycie: /otchlan rozlicz <uuid> <wydano|nie_wydano>");return;
            }
            try{
                UUID playerId=UUID.fromString(args[1]);
                abyss.reconcileDelivery(sender,playerId,args[2].equalsIgnoreCase("wydano"));
            }catch(IllegalArgumentException invalid){
                Messages.error(sender,"Nieprawidłowy UUID gracza.");
            }
            return;
        }
        if(!(sender instanceof Player player)){Messages.error(sender,"To polecenie wymaga gracza.");return;}
        if((Set.of("nether","wejdz","rytual","nagrody").contains(action)&&args.length!=1)
                ||(action.equals("reaktor")&&args.length>2)){
            Messages.error(sender,"Nieprawidłowe argumenty. Użyj /otchlan bez dodatkowych parametrów.");
            return;
        }
        if(action.equals("reaktor")&&!abyss.enabled()){
            Messages.error(sender,"Reaktor Otchłani jest obecnie wyłączony.");return;
        }
        switch(action){
            // Keep staff diagnostics but never skip exploration or the physical gate
            // for ordinary players.
            case "nether" -> {
                if(CoreAccess.admin(sender,ranks,"core.event.admin"))abyss.nether(player);
                else Messages.info(sender,"Do Piekła wejdziesz portalem w świecie survival.");
            }
            case "wejdz" -> {
                if(CoreAccess.admin(sender,ranks,"core.event.admin"))abyss.enter(player);
                else Messages.info(sender,"Odnajdź Wrota Endu przy odległym ołtarzu. Pomaga Kompas Szczeliny.");
            }
            case "rytual" -> {
                if(CoreAccess.admin(sender,ranks,"core.event.admin"))abyss.ritual(player);
                else Messages.info(sender,"Użyj Amuletu Przebudzenia na rdzeniu w centrum Ołtarza Otchłani.");
            }
            case "nagrody" -> abyss.claim(player);
            case "reaktor" -> reactors.command(player,args.length>1?args[1].toLowerCase(Locale.ROOT):"status");
            default -> Messages.info(sender,"/otchlan [status|rytual|nagrody|reaktor] — Piekło i End odwiedzaj fizycznie.");
        }
    }
    private static final java.util.Map<String,AbyssDragonElement> DRAGONS=new java.util.LinkedHashMap<>(java.util.Map.of("plomieni",AbyssDragonElement.FLAME,"plagi",AbyssDragonElement.PLAGUE,"zamieci",AbyssDragonElement.FROST,
            "burzy",AbyssDragonElement.STORM,"pustki",AbyssDragonElement.VOID,"dusz",AbyssDragonElement.SOUL));
    private static DayOfWeek parseDay(String name){
        if(name==null)return null;
        return switch(name.toLowerCase(Locale.ROOT)){
            case "pon","poniedzialek","monday" -> DayOfWeek.MONDAY;
            case "wt","wto","wtorek","tuesday" -> DayOfWeek.TUESDAY;
            case "sr","sro","sroda","środa","wednesday" -> DayOfWeek.WEDNESDAY;
            case "czw","czwartek","thursday" -> DayOfWeek.THURSDAY;
            case "pt","pia","piatek","piątek","friday" -> DayOfWeek.FRIDAY;
            case "sob","sobota","saturday" -> DayOfWeek.SATURDAY;
            case "nie","niedz","niedziela","sunday" -> DayOfWeek.SUNDAY;
            default -> null;
        };
    }
    public static List<String> matching(Collection<String> choices,String typed){
        if(typed==null)return List.of();
        String prefix=typed.toLowerCase(Locale.ROOT);
        return choices.stream().filter(s->s.startsWith(prefix)).toList();
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(args.length==1){
            List<String> options=new ArrayList<>(List.of("status","harmonogram",
                    "rytual","nagrody","reaktor"));
            if(CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
                options.addAll(List.of("nether","wejdz"));
            if(CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
                options.addAll(List.of("audyt","diagnoza","rozlicz","skrytka","hologram","wrota","podglad","smok"));
            return matching(options,args[0]);
        }
        if(args.length==2&&args[0].equalsIgnoreCase("wrota")&&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("cofnij"),args[1]);
        if(args.length==2&&args[0].equalsIgnoreCase("smok")&&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.copyOf(DRAGONS.keySet()),args[1]);
        if(args.length==2&&args[0].equalsIgnoreCase("hologram")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("ustaw"),args[1]);
        if(args.length==2&&args[0].equalsIgnoreCase("nether")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("otworz","zamknij","auto"),args[1]);
        if(args.length==2&&args[0].equalsIgnoreCase("harmonogram")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("ustaw","wylacz"),args[1]);
        if(args.length==3&&args[0].equalsIgnoreCase("harmonogram")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("pon","wt","sr","czw","pt","sob","nie"),args[2]);
        if(args.length==4&&args[0].equalsIgnoreCase("harmonogram")&&args[1].equalsIgnoreCase("ustaw")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("18:00-00:00","19:00-23:00","20:00-22:00"),args[3]);
        if(args.length==3&&args[0].equalsIgnoreCase("rozlicz")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("wydano","nie_wydano"),args[2]);
        if(args.length==3&&args[0].equalsIgnoreCase("skrytka")
                &&CoreAccess.admin(source.getSender(),ranks,"core.event.admin"))
            return matching(List.of("wydano","nie_wydano"),args[2]);
        if(args.length==2&&args[0].equalsIgnoreCase("reaktor"))
            return matching(List.of("status","instaluj","laduj","ulepsz","obserwatorium",
                    "obserwuj","kuznia","destylator","destyluj","napraw"),args[1]);
        return List.of();
    }
}
