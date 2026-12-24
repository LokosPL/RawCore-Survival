package pl.lokos.core.production;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.economy.IncomeBudget;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.plots.PlotTreasury;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

/** Skarbiec działki: the common money of the team. Every movement commits the plot and the player's account together. */
public final class TreasuryService {
    private static final long[] AMOUNTS={100_00L,1_000_00L,10_000_00L};
    private final JavaPlugin plugin;
    private final PlotsManager plots;
    private final EconomyManager economy;
    private final ProductionMenu menus;
    private final BiConsumer<Player,String> back;
    private final java.util.Set<UUID> busy=new java.util.HashSet<>();

    public TreasuryService(JavaPlugin plugin,PlotsManager plots,EconomyManager economy,ProductionMenu menus,BiConsumer<Player,String> back){
        this.plugin=plugin;this.plots=plots;this.economy=economy;this.menus=menus;this.back=back;
    }
    private static String money(long cents){return EconomyManager.format(cents)+" $";}
    private static String limit(long cents){return cents==PlotTreasury.UNLIMITED?"bez limitu":cents==0?"nie może wypłacać":money(cents)+" dziennie";}
    private static String today(){return IncomeBudget.day(System.currentTimeMillis());}
    private PlotTreasury treasury(String id){return plots.state().meta(id).treasury();}
    /** Only the team: an administrator looking at a plot must not take its money. */
    private PlotsState.Plot team(Player player,String id){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plot.memberOrOwner(player.getUniqueId()))throw new ProductionMenu.Gone();
        return plot;
    }
    private static String name(UUID id){
        Player online=Bukkit.getPlayer(id);
        String known=online!=null?online.getName():Bukkit.getOfflinePlayer(id).getName();
        return known==null?id.toString().substring(0,8):known;
    }

    public void open(Player player,String id){
        menus.open(player,54,"Skarbiec działki",view->{
            var plot=team(player,id);var treasury=treasury(id);UUID me=player.getUniqueId();
            boolean manager=plot.manager(me);long free=treasury.available(me,manager,today()),wallet=economy.money(me),limit=treasury.limit(me,manager);
            view.put(4,Material.GOLD_BLOCK,"&#FFE47ASkarbiec działki",List.of("&#E8EEF6W skarbcu: &#FFE47A"+money(treasury.cents()),
                    "&#E8EEF6Możesz teraz wypłacić: "+(free>0?"&#89E5B0":"&#FF727F")+money(free),
                    "&#E8EEF6Twój limit: &#FFE47A"+limit(limit)+(limit>0?" &#BBC8D7(dziś wypłacono "+money(treasury.spentToday(me,today()))+")":""),
                    "&#BBC8D7AutoSprzedawca zarobił łącznie: "+money(treasury.earned())),null);
            int[] out={19,20,21,22},in={28,29,30,31};
            for(int i=0;i<AMOUNTS.length;i++){
                long amount=AMOUNTS[i];
                boolean can=free>=amount,has=wallet>=amount&&treasury.cents()+amount<=PlotTreasury.MAX_CENTS;
                view.put(out[i],can?Material.LIME_DYE:Material.GRAY_DYE,(can?"&#89E5B0":"&#BBC8D7")+"Wypłać "+money(amount),
                        List.of(can?"&#70D6E8Kliknij, aby wypłacić":limit==0?"&#FF727FNie masz prawa wypłacać. Ustawia je właściciel.":treasury.cents()<amount?"&#FF727FW skarbcu nie ma tylu pieniędzy.":"&#FF727FTo więcej niż Twój dzisiejszy limit."),
                        can?(p,c)->withdraw(p,id,amount):null);
                view.put(in[i],has?Material.GOLD_INGOT:Material.GRAY_DYE,(has?"&#FFE47A":"&#BBC8D7")+"Wpłać "+money(amount),
                        List.of("&#E8EEF6Masz przy sobie: &#FFE47A"+money(wallet),has?"&#70D6E8Kliknij, aby wpłacić":"&#FF727FNie masz tylu pieniędzy."),has?(p,c)->deposit(p,id,amount):null);
            }
            view.put(22,free>0?Material.EMERALD:Material.GRAY_DYE,(free>0?"&#89E5B0":"&#BBC8D7")+"Wypłać wszystko, co możesz",
                    List.of("&#E8EEF6Dostaniesz: &#FFE47A"+money(free),free>0?"&#70D6E8Kliknij, aby wypłacić":"&#FF727FTeraz nie możesz nic wypłacić."),
                    free>0?(p,c)->withdraw(p,id,free):null);
            view.put(31,Material.NAME_TAG,"&#9CF2FFInna kwota",List.of("&#E8EEF6Wpłata: &#FFE47A/dzialka wplac <kwota>","&#E8EEF6Wypłata: &#FFE47A/dzialka wyplac <kwota>","&#BBC8D7Przykład: /dzialka wyplac 250"),null);
            int people=plot.members().size()+1;long share=treasury.share(people);
            view.put(24,Material.CAKE,"&#FFE47APodziel po równo",List.of("&#BBC8D7Dzieli cały skarbiec między właściciela i członków,","&#BBC8D7także tych, których nie ma teraz na serwerze.",
                    "&#E8EEF6Osoby: &#FFE47A"+people+" &#BBC8D7• &#E8EEF6każda dostanie: &#FFE47A"+money(share),
                    !manager?"&#FF727FDzieli właściciel albo zarządca.":share<1?"&#FF727FNie ma czego dzielić.":"&#70D6E8Kliknij, aby przejść do potwierdzenia"),
                    manager&&share>0?(p,c)->confirmSplit(p,id):null);
            view.put(33,Material.COMPARATOR,"&#9CF2FFKto i ile może wypłacać",List.of("&#E8EEF6Każdy członek: &#FFE47A"+limit(treasury.memberDaily()),
                    "&#E8EEF6Osobne ustawienia: &#FFE47A"+treasury.limits().size(),manager?"&#70D6E8Kliknij, aby zmienić":"&#BBC8D7Zmienia właściciel albo zarządca."),manager?(p,c)->limits(p,id):null);
            view.put(48,Material.WRITABLE_BOOK,"&#9CF2FFHistoria",history(treasury,10),null);
            view.put(50,Material.BOOK,"&#9CF2FFJak to działa?",List.of("&#E8EEF61. &#BBC8D7Zarobek AutoSprzedawcy trafia tutaj, a nie do jednej osoby.",
                    "&#E8EEF62. &#BBC8D7Każdy z ekipy może coś wpłacić.","&#E8EEF63. &#BBC8D7Członkowie wypłacają do dziennego limitu.",
                    "&#E8EEF64. &#BBC8D7Właściciel i zarządcy wypłacają bez limitu.","&#BBC8D7Limit odnawia się o północy.",
                    "&#BBC8D7Gdy działka zniknie, pieniądze dostaje właściciel."),null);
            view.back(49,"Wróć do działki",p->plots.show(p,id,"main"));
        });
    }
    private static List<String> history(PlotTreasury treasury,int most){
        var out=new ArrayList<String>();
        if(treasury.log().isEmpty())out.add("&#BBC8D7Nic się tu jeszcze nie działo.");
        var time=java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(IncomeBudget.ZONE);
        for(var entry:treasury.log().subList(0,Math.min(most,treasury.log().size()))){
            boolean plus=entry.kind()==PlotTreasury.Kind.SPRZEDAZ||entry.kind()==PlotTreasury.Kind.WPLATA;
            String text=switch(entry.kind()){case SPRZEDAZ->"AutoSprzedawca";case WPLATA->entry.who()+" wpłaca";case WYPLATA->entry.who()+" wypłaca";case PODZIAL->"Podział: "+entry.who();};
            out.add("&#BBC8D7"+time.format(java.time.Instant.ofEpochMilli(entry.at()))+" &#E8EEF6"+text+" "+(plus?"&#89E5B0+":"&#FFB366-")+money(entry.cents()));
        }
        return out;
    }
    private void confirmSplit(Player player,String id){
        menus.open(player,27,"Podział skarbca",view->{
            var plot=team(player,id);int people=plot.members().size()+1;long share=treasury(id).share(people);
            boolean can=plot.manager(player.getUniqueId())&&share>0;
            view.put(13,Material.CAKE,"&#FFE47APodzielić skarbiec?",List.of("&#E8EEF6Osoby: &#FFE47A"+people,"&#E8EEF6Każda dostanie: &#FFE47A"+money(share),"&#FFB366Tego nie da się cofnąć."),null);
            view.put(11,can?Material.LIME_CONCRETE:Material.GRAY_CONCRETE,can?"&#89E5B0Tak, podziel":"&#BBC8D7Nie ma czego dzielić",List.of(can?"&#70D6E8Kliknij, aby wypłacić każdemu":"&#BBC8D7Wróć do skarbca."),can?(p,c)->split(p,id,people,share):null);
            view.put(15,Material.RED_CONCRETE,"&#FF727FNie, wróć",List.of("&#70D6E8Kliknij, aby wrócić"),(p,c)->open(p,id));
        });
    }
    private void limits(Player player,String id){
        menus.open(player,54,"Wypłaty ze skarbca",view->{
            var plot=team(player,id);var treasury=treasury(id);
            if(!plot.manager(player.getUniqueId()))throw new ProductionMenu.Gone();
            view.put(4,Material.COMPARATOR,"&#9CF2FFLimit dla każdego członka",List.of("&#E8EEF6Teraz: &#FFE47A"+limit(treasury.memberDaily()),
                    "&#BBC8D7Dotyczy wszystkich bez własnego ustawienia.","&#70D6E8Lewy klik: więcej","&#70D6E8Prawy klik: mniej"),
                    (p,c)->rule(p,id,t->t.withMemberDaily(step(t.memberDaily(),c.isRightClick()?-1:1))));
            int slot=9;
            for(String raw:plot.members().keySet().stream().sorted().toList()){
                if(slot>=45)break;
                UUID member=UUID.fromString(raw);boolean boss=plot.manager(member);Long own=treasury.limits().get(raw);
                view.put(slot++,Material.PLAYER_HEAD,"&#FFE47A"+name(member),boss?List.of("&#89E5B0Zarządca: wypłaca bez limitu.")
                        :List.of("&#E8EEF6Może wypłacić: &#FFE47A"+limit(treasury.limit(member,false)),own==null?"&#BBC8D7Limit jak dla wszystkich.":"&#FFB366Własne ustawienie.",
                        "&#E8EEF6Dziś wypłacono: &#FFE47A"+money(treasury.spentToday(member,today())),"&#70D6E8Lewy klik: więcej","&#70D6E8Prawy klik: mniej","&#70D6E8Shift + klik: jak dla wszystkich"),
                        boss?null:(p,c)->rule(p,id,t->t.withLimit(member,c.isShiftClick()?null:step(t.limit(member,false),c.isRightClick()?-1:1))));
            }
            if(plot.members().isEmpty())view.put(22,Material.GRAY_DYE,"&#BBC8D7Nie masz jeszcze ekipy",List.of("&#BBC8D7Zaproś kogoś: /dzialka dodaj <nick>"),null);
            view.back(49,"Wróć do skarbca",p->open(p,id));
        });
    }
    static long step(long now,int direction){
        long[] steps=PlotTreasury.DAILY_STEPS;int at=0;
        for(int i=0;i<steps.length;i++)if(steps[i]==now)at=i;
        return steps[Math.clamp(at+direction,0,steps.length-1)];
    }

    // ---- movements ---------------------------------------------------------------------------------------------------

    private PlotsState.Plot mine(Player player){
        var plot=plots.memberPlot(player);
        if(plot==null)Messages.error(player,"Nie należysz do działki.");
        return plot;
    }
    public void command(Player player,String amount,boolean deposit){
        var plot=mine(player);if(plot==null)return;
        long cents=EconomyManager.parseCents(amount);
        if(cents<1)throw new IllegalArgumentException("Podaj kwotę większą od zera, np. 250.");
        if(deposit)deposit(player,plot.id(),cents);else withdraw(player,plot.id(),cents);
    }
    private void withdraw(Player player,String id,long amount){
        UUID me=player.getUniqueId();String who=player.getName();
        move(player,id,Map.of(me,new EconomyManager.Payee(who,amount)),(plot,treasury)->treasury.withdraw(me,who,amount,plot.manager(me),today(),System.currentTimeMillis()),
                "Wypłacono ze skarbca: "+money(amount)+".");
    }
    private void deposit(Player player,String id,long amount){
        UUID me=player.getUniqueId();String who=player.getName();
        if(economy.money(me)<amount){Messages.error(player,"Nie masz tylu pieniędzy. Brakuje "+money(amount-economy.money(me))+".");return;}
        move(player,id,Map.of(me,new EconomyManager.Payee(who,-amount)),(plot,treasury)->treasury.deposit(who,amount,System.currentTimeMillis()),
                "Wpłacono do skarbca: "+money(amount)+".");
    }
    private void split(Player player,String id,int people,long share){
        var plot=plots.state().plots().get(id);if(plot==null)return;
        UUID me=player.getUniqueId();String who=player.getName();
        var payees=new LinkedHashMap<UUID,EconomyManager.Payee>();
        payees.put(UUID.fromString(plot.owner()),new EconomyManager.Payee(plot.ownerName(),share));
        // An unknown name is written as the player id, which never overwrites the stored nick.
        for(String raw:plot.members().keySet()){
            String nick=Bukkit.getOfflinePlayer(UUID.fromString(raw)).getName();
            payees.put(UUID.fromString(raw),new EconomyManager.Payee(nick==null?raw:nick,share));
        }
        var team=java.util.Set.copyOf(plot.members().keySet());String owner=plot.owner();
        if(payees.size()!=people){Messages.info(player,"Skład ekipy się zmienił. Sprawdź kwotę ponownie.");return;}
        move(player,id,payees,(current,treasury)->{
            if(!current.manager(me)||!current.owner().equals(owner)||!current.members().keySet().equals(team))throw new IllegalArgumentException("Skład ekipy się zmienił. Sprawdź kwotę ponownie.");
            return treasury.split(who,people,share,System.currentTimeMillis());
        },"Podzielono skarbiec: "+people+" os. po "+money(share)+".");
        open(player,id);
    }
    @FunctionalInterface private interface Movement { PlotTreasury apply(PlotsState.Plot plot,PlotTreasury treasury); }
    private void move(Player player,String id,Map<UUID,EconomyManager.Payee> payees,Movement movement,String done){
        UUID me=player.getUniqueId();
        if(!busy.add(me)){Messages.info(player,"Poprzednia operacja jeszcze się zapisuje.");return;}
        economy.settleWithState(payees,UUID.randomUUID(),plots.document(),old->{
            var plot=old.plots().get(id);
            if(plot==null||!plot.memberOrOwner(me))throw new IllegalArgumentException("Nie należysz już do tej działki.");
            return old.withMeta(id,m->m.withTreasury(movement.apply(plot,m.treasury())));
        }).whenComplete((ok,error)->main(()->{
            busy.remove(me);
            if(error!=null){explain(player,error);return;}
            if(player.isOnline()){
                Messages.success(player,done);player.playSound(player.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.8f,1.4f);menus.refresh(player);
            }
            for(var entry:payees.entrySet())if(!entry.getKey().equals(me)&&entry.getValue().cents()>0){
                Player other=Bukkit.getPlayer(entry.getKey());
                if(other!=null)Messages.success(other,player.getName()+" podzielił skarbiec działki. Dostajesz "+money(entry.getValue().cents())+".");
            }
        }));
    }
    private void rule(Player player,String id,UnaryOperator<PlotTreasury> edit){
        UUID me=player.getUniqueId();
        if(!busy.add(me))return;
        plots.document().updateCommitted(old->{
            var plot=old.plots().get(id);
            if(plot==null||!plot.manager(me))throw new IllegalArgumentException("Limity zmienia właściciel albo zarządca.");
            return old.withMeta(id,m->m.withTreasury(edit.apply(m.treasury())));
        }).whenComplete((ok,error)->main(()->{busy.remove(me);if(error!=null)explain(player,error);else menus.refresh(player);}));
    }
    private void explain(Player player,Throwable error){
        Throwable cause=error;while(cause.getCause()!=null)cause=cause.getCause();
        if(cause instanceof EconomyManager.InsufficientFundsException){if(player.isOnline())Messages.error(player,"Nie masz tylu pieniędzy.");return;}
        if(!(cause instanceof IllegalArgumentException))plugin.getLogger().log(Level.WARNING,"Skarbiec działki",error);
        if(player.isOnline()){Messages.error(player,cause instanceof IllegalArgumentException&&cause.getMessage()!=null?cause.getMessage():"Nie udało się zapisać operacji. Sprawdź saldo i spróbuj ponownie.");menus.refresh(player);}
    }
    private void main(Runnable action){if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,action);}
}
