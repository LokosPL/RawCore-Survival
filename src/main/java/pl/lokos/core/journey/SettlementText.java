package pl.lokos.core.journey;

import java.util.ArrayList;
import java.util.List;
import pl.lokos.core.economy.EconomyManager;

/** Every sentence and number of the settlement panels, taken from the rules in {@link Settlement}. */
public final class SettlementText {
    private static final String WHITE="&#E8EEF6",GRAY="&#BBC8D7",GOLD="&#FFE47A",GREEN="&#89E5B0",RED="&#FF727F",BLUE="&#70D6E8";
    /** Activities in display order: key, what the player does. */
    static final List<String[]> WORK=List.of(new String[]{"harvest","dojrzała roślina zebrana ręcznie"},new String[]{"hunt","zabity potwór z natury"},
            new String[]{"workshop","wyrób z warsztatu działki"},new String[]{"abyss","łup lub wygrana w Otchłani"},
            new String[]{"contract","ukończone zlecenie NPC"},new String[]{"explore","nowy sektor mapy (do 60 dziennie)"});
    private SettlementText(){}
    private static String money(long cents){return EconomyManager.format(cents)+" $";}
    static Settlement blank(String focus,int level){return new Settlement("",focus,level,0,0,0,0);}

    static List<String> points(String focus){
        var rules=blank(focus,0);var out=new ArrayList<String>();
        for(String[] row:WORK)if(rules.weight(row[0])>0)out.add(GREEN+"+"+rules.weight(row[0])+" "+GRAY+row[1]);
        return out;
    }
    static List<String> benefits(Settlement s){
        var out=new ArrayList<String>();
        if(s.level()<1)out.add(RED+"Dostawy: zablokowane do 1. poziomu");
        else{
            out.add(WHITE+"Zapłata za dostawę: "+GOLD+money(s.bounty()));
            out.add(WHITE+"Dostawy na dzień: "+GOLD+s.dailyRuns());
        }
        if(s.focus().equals("FORGE"))out.add(WHITE+"Energia warsztatu: "+GREEN+(s.level()==0?"bez zniżki":"-"+s.energyDiscount()+"%"));
        if(s.focus().equals("WATCH"))out.add(WHITE+"Czas przekazania: "+GREEN+s.channel()+" s");
        return out;
    }
    /** What really changes on the next level, value by value. */
    static List<String> next(Settlement s){
        if(s.level()>=Settlement.MAX_LEVEL)return List.of(GREEN+"Osada ma najwyższy poziom.");
        var up=blank(s.focus(),s.level()+1);var out=new ArrayList<String>();
        out.add(GOLD+"Poziom "+up.level()+" da Wam:");
        if(s.level()==0){out.add(GREEN+"Odblokowane dostawy");out.add(WHITE+"Zapłata za dostawę: "+GOLD+money(up.bounty()));out.add(WHITE+"Dostawy na dzień: "+GOLD+up.dailyRuns());}
        else{out.add(WHITE+"Zapłata za dostawę: "+GOLD+money(s.bounty())+" → "+money(up.bounty()));out.add(WHITE+"Dostawy na dzień: "+GOLD+s.dailyRuns()+" → "+up.dailyRuns());}
        if(s.focus().equals("FORGE"))out.add(WHITE+"Tańsza energia warsztatu: "+GOLD+s.energyDiscount()+"% → "+up.energyDiscount()+"%");
        if(s.focus().equals("WATCH"))out.add(WHITE+"Czas przekazania dostawy: "+GOLD+s.channel()+" s → "+up.channel()+" s");
        var key=Settlement.key(up.level());if(key!=null)out.add(WHITE+"Dla każdego w ekipie: "+GREEN+"klucz do skrzyni "+key.color()+key.title());
        return out;
    }
    static List<String> progress(Settlement s){
        var out=new ArrayList<String>();
        out.add(WHITE+"Poziom: "+GOLD+s.level()+"/"+Settlement.MAX_LEVEL);
        if(s.level()>=Settlement.MAX_LEVEL){out.add(GREEN+"To najwyższy poziom osady.");return out;}
        long work=Math.max(0,s.goal()-s.work()),cash=Math.max(0,s.cost()-s.invested());
        out.add(WHITE+"Punkty aktywności: "+(work==0?GREEN:GOLD)+Math.min(s.work(),s.goal())+"/"+s.goal());
        out.add(WHITE+"Wpłacone pieniądze: "+(cash==0?GREEN:GOLD)+money(Math.min(s.invested(),s.cost()))+" z "+money(s.cost()));
        out.add(RED+"Brakuje: "+(work>0&&cash>0?work+" punktów i "+money(cash):work>0?work+" punktów":money(cash)));
        out.add(" ");
        out.add(GRAY+"Pomagać mogą wszyscy członkowie działki.");
        out.add(GRAY+"Gdy zbierzecie jedno i drugie, osada awansuje sama.");
        return out;
    }
    /** Null when a delivery can start, otherwise the one thing to do first. */
    static String blocker(Settlement s,boolean running){
        if(running)return "Masz już dostawę w drodze.";
        if(s.level()<1)return "Dostawy działają od 1. poziomu osady. Zbierajcie punkty i wpłacajcie na rozbudowę.";
        if(s.stock()<50)return "Brakuje "+(50-s.stock())+" zapasów. Zdobywacie je razem z punktami aktywności.";
        if(s.treasury()<s.bounty())return "Brakuje "+money(s.bounty()-s.treasury())+" w skarbcu na zapłatę dla kuriera.";
        return null;
    }
    static List<String> focusCard(String focus){
        var out=new ArrayList<String>();
        out.add(switch(focus){case "FARM"->GRAY+"Dla ekipy, która dużo uprawia i handluje.";case "FORGE"->GRAY+"Dla ekipy, która robi wyroby w warsztacie.";default->GRAY+"Dla ekipy, która walczy i chodzi do Otchłani.";});
        out.add(switch(focus){case "FARM"->GREEN+"Korzyść: 2 dodatkowe dostawy dziennie";case "FORGE"->GREEN+"Korzyść: warsztat zużywa coraz mniej energii, do -"+blank("FORGE",Settlement.MAX_LEVEL).energyDiscount()+"%";default->GREEN+"Korzyść: krótsza dostawa i mniejsza strata po porażce";});
        out.add(" ");out.add(GOLD+"Punkty aktywności za:");out.addAll(points(focus));
        out.add(" ");out.add(WHITE+"Koszt: "+GOLD+money(Settlement.FOUND));
        out.add(RED+"Wyboru nie da się zmienić.");out.add(BLUE+"Właściciel lub zarządca: kliknij, aby założyć");
        return out;
    }
}
