package pl.lokos.core.vouchers;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;

/** /voucher odbierz (każdy) oraz /voucher daj &lt;nick&gt; &lt;rodzaj&gt; [kwota] (core.voucher.admin). */
public final class VoucherCommand implements BasicCommand {
    public static final String ADMIN="core.voucher.admin";
    private final VoucherService service;
    private final RankManager ranks;
    private final EconomyManager economy;
    public VoucherCommand(VoucherService service,RankManager ranks,EconomyManager economy){
        this.service=service;this.ranks=ranks;this.economy=economy;
    }
    private pl.lokos.core.cosmetics.CosmeticService cosmetics;
    private java.util.function.Supplier<pl.lokos.core.rankings.TopRankingsCache> rankings=()->null;
    /** Podpina serwis kosmetyków i źródło topek (komendy /voucher kosmetyk oraz /voucher edycja). */
    public void setCosmetics(pl.lokos.core.cosmetics.CosmeticService service,
                             java.util.function.Supplier<pl.lokos.core.rankings.TopRankingsCache> topCache){
        this.cosmetics=service;this.rankings=topCache;
    }
    @Override public String permission(){return null;}
    private boolean admin(CommandSender s){return CoreAccess.permitted(s,ranks,ADMIN);}
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        String sub=args.length==0?"":args[0].toLowerCase(Locale.ROOT);
        if(sub.equals("odbierz")){
            if(sender instanceof Player p)service.claimPending(p);
            else Messages.error(sender,"Ta komenda działa tylko w grze.");
            return;
        }
        if(sub.equals("daj")&&admin(sender)){
            if(args.length<3){Messages.info(sender,"Użycie: /voucher daj <nick> <rodzaj> [kwota]");return;}
            UUID target=economy.resolveKnown(args[1]);
            if(target==null){Messages.error(sender,"Nie znam gracza "+args[1]+".");return;}
            String itemKey="";
            var kind=VoucherKind.parse(args[2]);
            if(kind.isPresent()&&kind.get()==VoucherKind.COSMETIC)kind=java.util.Optional.empty();
            if(kind.isEmpty()&&pl.lokos.core.cosmetics.CosmeticCatalog.known(args[2])){
                kind=java.util.Optional.of(VoucherKind.COSMETIC);itemKey=args[2].toLowerCase(Locale.ROOT);
            }
            if(kind.isEmpty()){Messages.error(sender,"Rodzaje: "+String.join(", ",kinds()));return;}
            long cents=0;
            if(kind.get().currency()){
                cents=args.length>3?MoneyTransferService.parseCents(args[3]):-1;
                if(!VoucherRules.validCurrency(cents)){Messages.error(sender,"Podaj kwotę 1–1 000 000.");return;}
            }
            final long amount=cents;
            final VoucherKind chosen=kind.get();
            final String key=itemKey;
            service.give(target,UUID.randomUUID(),chosen,amount,key,"ADMIN",sender.getName()).whenComplete((ok,e)->
                    Bukkit.getScheduler().runTask(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(VoucherCommand.class),()->{
                        if(e!=null)Messages.error(sender,"Nie udało się wydać vouchera.");
                        else Messages.success(sender,"Wydano voucher "+(key.isEmpty()?chosen.title():key)+" dla "+args[1]+".");
                    }));
            return;
        }
        if(sub.equals("kosmetyk")&&admin(sender)){cosmetic(sender,args);return;}
        if(sub.equals("edycja")&&admin(sender)){edition(sender,args);return;}
        Messages.info(sender,"Użycie: /voucher odbierz"+(admin(sender)?" | /voucher daj <nick> <rodzaj> [kwota] | /voucher kosmetyk daj|zabierz|lista <nick> [id] | /voucher edycja podglad|przyznaj":""));
    }
    private void cosmetic(CommandSender sender,String[] args){
        if(cosmetics==null){Messages.error(sender,"Kosmetyki nie są uruchomione.");return;}
        if(args.length<3){Messages.info(sender,"Użycie: /voucher kosmetyk daj|zabierz <nick> <id> | /voucher kosmetyk lista <nick>");return;}
        UUID target=economy.resolveKnown(args[2]);
        if(target==null){Messages.error(sender,"Nie znam gracza "+args[2]+".");return;}
        String action=args[1].toLowerCase(Locale.ROOT);
        if(action.equals("lista")){
            cosmetics.unlocks(target).whenComplete((owned,error)->later(()->{
                if(error!=null){Messages.error(sender,"Nie udało się wczytać kosmetyków.");return;}
                Messages.info(sender,owned.isEmpty()?"Gracz nie ma kosmetyków.":"Kosmetyki "+args[2]+": "
                        +String.join(", ",owned.entrySet().stream().map(e->e.getKey()+(e.getValue()==0L?" (stałe)":"")).toList()));
            }));
            return;
        }
        if(args.length<4||!pl.lokos.core.cosmetics.CosmeticCatalog.known(args[3])){
            Messages.error(sender,"Podaj id kosmetyku z katalogu (np. hat_pumpkin_swirl).");return;
        }
        String id=args[3].toLowerCase(Locale.ROOT);
        if(action.equals("daj")){
            cosmetics.grant(target,id,"od administracji").whenComplete((added,error)->later(()->{
                if(error!=null)Messages.error(sender,"Nie udało się nadać kosmetyku.");
                else if(Boolean.TRUE.equals(added))Messages.success(sender,"Nadano "+id+" na stałe graczowi "+args[2]+".");
                else Messages.info(sender,args[2]+" ma już "+id+" na stałe.");
            }));
        }else if(action.equals("zabierz")){
            cosmetics.revoke(target,id).whenComplete((removed,error)->later(()->{
                if(error!=null)Messages.error(sender,"Nie udało się odebrać kosmetyku.");
                else Messages.info(sender,Boolean.TRUE.equals(removed)?"Odebrano "+id+" graczowi "+args[2]+".":args[2]+" nie miał "+id+".");
            }));
        }else Messages.error(sender,"Akcje: daj, zabierz, lista.");
    }
    private void edition(CommandSender sender,String[] args){
        if(cosmetics==null){Messages.error(sender,"Kosmetyki nie są uruchomione.");return;}
        var cache=rankings.get();
        if(cache==null){Messages.error(sender,"Rankingi nie są jeszcze gotowe.");return;}
        List<UUID> plotOwners=new java.util.ArrayList<>();
        for(var plot:cache.plotTop()){
            try{plotOwners.add(UUID.fromString(plot.owner()));}catch(IllegalArgumentException ignored){}
        }
        java.util.Map<String,List<UUID>> tops=new java.util.LinkedHashMap<>();
        for(String category:pl.lokos.core.gui.top.TopRankingsMenu.categories()){
            if(category.equals("dzialki")||category.equals("otchlan")||category.equals("admin")||category.equals("smierci"))continue; // nobody earns a crown for dying
            var snapshot=cache.snapshot(category);
            if(snapshot==null)continue;
            tops.put(category,snapshot.top().stream().limit(3).map(pl.lokos.core.rankings.TopRankingsQuery.Entry::uuid).toList());
        }
        var plan=pl.lokos.core.cosmetics.EditionRewards.plan(plotOwners,tops);
        String action=args.length<2?"podglad":args[1].toLowerCase(Locale.ROOT);
        if(action.equals("podglad")){
            Messages.info(sender,"Nagrody edycji ("+plan.size()+") — dane z ostatniej migawki rankingów:");
            for(var award:plan)Messages.info(sender,"&#A8B7C9"+nameOf(award.player())+" &#687A8C→ &#FFE47A"+award.cosmetic()+" &#687A8C("+award.reason()+")");
            Messages.info(sender,"Wpisz /voucher edycja przyznaj, aby nadać je na stałe (powtórzenie niczego nie dubluje).");
            return;
        }
        if(!action.equals("przyznaj")){Messages.error(sender,"Użycie: /voucher edycja podglad|przyznaj");return;}
        if(plan.isEmpty()){Messages.error(sender,"Brak danych w rankingach: spróbuj za minutę.");return;}
        for(var award:plan)cosmetics.grant(award.player(),award.cosmetic(),award.reason());
        plugin().getLogger().info("EDITION REWARDS by "+sender.getName()+": "+plan.size()+" przyznań");
        Messages.success(sender,"Przyznano nagrody edycji ("+plan.size()+" wpisów). Gracze offline zobaczą je w /profil.");
    }
    private static String nameOf(UUID id){var name=Bukkit.getOfflinePlayer(id).getName();return name==null?id.toString().substring(0,8):name;}
    private static org.bukkit.plugin.java.JavaPlugin plugin(){return org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(VoucherCommand.class);}
    private static void later(Runnable task){Bukkit.getScheduler().runTask(plugin(),task);}
    private static List<String> kinds(){
        var out=new java.util.ArrayList<String>();
        for(var k:VoucherKind.values())if(k!=VoucherKind.COSMETIC)out.add(k.name().toLowerCase(Locale.ROOT));
        for(var c:pl.lokos.core.cosmetics.CosmeticCatalog.all())if(c.slot()==pl.lokos.core.cosmetics.CosmeticCatalog.Slot.HAT
                ||c.slot()==pl.lokos.core.cosmetics.CosmeticCatalog.Slot.WINGS)out.add(c.id());
        return out;
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        CommandSender s=source.getSender();
        if(args.length<=1)return admin(s)?List.of("odbierz","daj","kosmetyk","edycja"):List.of("odbierz");
        if(admin(s)&&args[0].equalsIgnoreCase("edycja")&&args.length==2)return List.of("podglad","przyznaj");
        if(admin(s)&&args[0].equalsIgnoreCase("kosmetyk")){
            if(args.length==2)return List.of("daj","zabierz","lista");
            if(args.length==3)return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(n->n.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))).limit(30).toList();
            if(args.length==4)return pl.lokos.core.cosmetics.CosmeticCatalog.all().stream().map(c->c.id())
                    .filter(k->k.startsWith(args[3].toLowerCase(Locale.ROOT))).toList();
            return List.of();
        }
        if(!admin(s)||!args[0].equalsIgnoreCase("daj"))return List.of();
        if(args.length==2)return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n->n.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).limit(30).toList();
        if(args.length==3)return kinds().stream().filter(k->k.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
        if(args.length==4)return List.of("1","10","50","100","500");
        return List.of();
    }
}
