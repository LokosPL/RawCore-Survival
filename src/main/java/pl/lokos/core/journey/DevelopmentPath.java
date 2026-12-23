package pl.lokos.core.journey;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.plots.PlotEconomy;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

/** The order of plot technologies: what it is for, what is missing, where to get it and what comes next. */
public final class DevelopmentPath {
    /** Everything the path needs, read from the live systems when the panel opens. */
    public record State(PlotsState.Plot plot,int generators,boolean seller,Settlement settlement,int reactor,long workshop){}
    public enum Status { DONE,READY,LOCKED }
    public enum Step {
        GENERATOR(Material.BARREL,"Generator RawStone","Sam wydobywa bruk, rudy i minerały do magazynu."),
        FARMER(Material.GOLDEN_HOE,"Duszek Farmer","Sam zbiera dojrzałe plony i sadzi nowe."),
        SELLER(Material.BLAST_FURNACE,"AutoSprzedawca","Sam sprzedaje nadwyżki z magazynu i zarabia pieniądze."),
        SETTLEMENT(Material.BELL,"Osada","Wspólny rozwój ekipy ze stałym bonusem."),
        DELIVERIES(Material.MINECART,"Dostawy osady","Kurier dostaje pieniądze ze skarbca za przewóz zapasów."),
        REACTOR(Material.RESPAWN_ANCHOR,"Reaktor działki","Daje energię potrzebną do warsztatu."),
        WORKSHOP(Material.ANVIL,"Warsztat działki","Robisz w nim kompasy, toniki i narzędzia na sprzedaż.");
        public final Material icon;public final String title,purpose;
        Step(Material icon,String title,String purpose){this.icon=icon;this.title=title;this.purpose=purpose;}
    }
    private static final String WHITE="&#E8EEF6",GRAY="&#BBC8D7",GOLD="&#FFE47A",GREEN="&#89E5B0",RED="&#FF727F",BLUE="&#70D6E8";
    private DevelopmentPath(){}

    public static Status status(Step step,State s){
        boolean done=switch(step){
            case GENERATOR->s.generators()>0;case FARMER->s.plot().farmer()>0;case SELLER->s.seller();case SETTLEMENT->s.settlement()!=null;
            case DELIVERIES->s.settlement()!=null&&s.settlement().level()>0;case REACTOR->s.reactor()>0;case WORKSHOP->s.workshop()>0;
        };
        return done?Status.DONE:blocker(step,s)==null?Status.READY:Status.LOCKED;
    }
    /** The step that must be finished first; null when nothing blocks this one. */
    public static String blocker(Step step,State s){
        return switch(step){
            case DELIVERIES->s.settlement()==null?"Najpierw załóż osadę.":null;
            case WORKSHOP->s.reactor()<1?"Najpierw zainstaluj reaktor.":null;
            default->null;
        };
    }
    /** The first unfinished step that can be done now, or null when the whole path is finished. */
    public static Step next(State s){
        for(Step step:Step.values())if(status(step,s)==Status.READY)return step;
        return null;
    }
    public static List<String> lines(Step step,State s){
        var out=new ArrayList<String>();Status status=status(step,s);
        out.add(GRAY+step.purpose);
        out.add(WHITE+"Stan: "+switch(status){case DONE->GREEN+"odblokowane";case READY->GOLD+"możesz odblokować";case LOCKED->RED+"zablokowane";});
        if(status==Status.LOCKED)out.add(RED+blocker(step,s));
        if(status!=Status.DONE){out.add(" ");out.addAll(needs(step,s));}
        out.add(" ");out.addAll(gain(step));
        int after=step.ordinal()+1;
        out.add(GRAY+(after<Step.values().length?"Potem: "+Step.values()[after].title:"To ostatni krok tej ścieżki."));
        out.add(BLUE+"Kliknij, aby "+switch(step){
            case GENERATOR,SELLER->status==Status.DONE?"otworzyć przemysł":"zobaczyć recepturę";case FARMER->"otworzyć farmera";
            case SETTLEMENT,DELIVERIES->"otworzyć osadę";case REACTOR->"otworzyć reaktor";case WORKSHOP->"otworzyć "+(s.reactor()<1?"reaktor":"warsztat");});
        return out;
    }
    private static List<String> needs(Step step,State s){
        return switch(step){
            case GENERATOR->List.of(GOLD+"Zrób w stole:",WHITE+"4 bloki żelaza, 2 diamenty, obsydian,",WHITE+"tłok i blok redstone.",GRAY+"Rudy wykopiesz pod ziemią. Potem postaw na działce.");
            case FARMER->{var out=new ArrayList<>(PlotsManager.costLines(s.plot(),PlotEconomy.upgrade("farmer",1)));out.add(GRAY+"Surowce włóż do magazynu działki.");yield out;}
            case SELLER->List.of(GOLD+"Zrób w stole:",WHITE+"4 bloki żelaza, 2 bloki redstone,",WHITE+"diament, lej i beczkę.",GRAY+"Potrzebny jest też port magazynu i leje.");
            case SETTLEMENT->List.of(WHITE+"Koszt: "+GOLD+EconomyManager.format(Settlement.FOUND)+" $",GRAY+"Zarobisz na zleceniach NPC i rynku.",GRAY+"Zakłada właściciel lub zarządca.");
            case DELIVERIES->{
                if(s.settlement()==null)yield List.of(WHITE+"Potrzebny 1. poziom osady.");
                var out=new ArrayList<>(SettlementText.progress(s.settlement()).subList(1,4));out.add(GRAY+"Sposoby zdobywania punktów pokazuje osada.");yield out;
            }
            case REACTOR->List.of(GOLD+"Zrób Serce Reaktora w stole:",WHITE+"8 łusek Smoka i 1 Esencja Otchłani.",GRAY+"Zdobędziesz je w walce ze Smokiem: /otchlan.",GRAY+"Potem zainstaluj je w panelu reaktora.");
            case WORKSHOP->List.of(WHITE+"Energia reaktora, materiały i opłata z receptury.",GRAY+"Reaktor naładujesz Esencjami Otchłani.",GRAY+"Najprostszy wyrób: Kompas meteorytów.");
        };
    }
    private static List<String> gain(Step step){
        return switch(step){
            case GENERATOR->List.of(GREEN+"Zyskasz: surowce bez kopania.");
            case FARMER->List.of(GREEN+"Zyskasz: plony na sprzedaż i jedzenie.");
            case SELLER->List.of(GREEN+"Zyskasz: pieniądze z zamówień graczy i skupu.");
            case SETTLEMENT->List.of(GREEN+"Zyskasz: więcej dostaw, tańszą energię albo",GREEN+"bezpieczniejsze dostawy — zależnie od wyboru.");
            case DELIVERIES->List.of(GREEN+"Zyskasz: "+EconomyManager.format(SettlementText.blank("FORGE",1).bounty())+" $ za dostawę i więcej na wyższych poziomach.");
            case REACTOR->List.of(GREEN+"Zyskasz: warsztat i trzy moduły reaktora.");
            case WORKSHOP->List.of(GREEN+"Zyskasz: wyroby, których nie da się zrobić w stole.");
        };
    }
}
