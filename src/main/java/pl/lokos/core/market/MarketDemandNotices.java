package pl.lokos.core.market;

import pl.lokos.core.economy.EconomyManager;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** The same rotating orders and boost clock in the calendar, announcements and HUD. */
public final class MarketDemandNotices {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(DemandRotation.ZONE);
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("HH:mm").withZone(DemandRotation.ZONE);
    private static final String OFFERED=DemandRotation.OFFERS+" surowce z puli "+WeeklyDemand.ROTATING_SIZE;
    /** The chat shows only the best paid ones; the whole list is in the shop. */
    private static final int SHOWN=6;
    private MarketDemandNotices(){}
    public static List<String> orderLines(long now){
        var period=DemandRotation.period(now);
        var out=new ArrayList<String>();
        out.add("&#E8EEF6"+OFFERED+". Zmiana: &#FFE47A"+DATE.format(Instant.ofEpochMilli(period.end())));
        out.add("&#BBC8D7Najwyższe ceny:");
        for(var demand:DemandRotation.demands(now).stream().map(base->DemandRotation.effectiveDemand(base,now))
                .sorted(Comparator.comparingLong(WeeklyDemand.Demand::unitCents).reversed()).limit(SHOWN).toList()){
            out.add("&#8D99A8• &#E8EEF6"+MarketOrdersService.name(demand.material())+" &#FFE47A"
                    +EconomyManager.format(demand.unitCents())+" $/szt."
                    +(DemandRotation.unlimited(demand.material(),now)?" &#89E5B0BOOST • WSPÓLNA PULA":""));
        }
        out.add("&#E8EEF6Wszystkie ceny i sprzedaż: &#FFE47A/sklep rotacja");
        return List.copyOf(out);
    }
    public static List<String> day(LocalDate day){
        long now=day.atTime(12,0).atZone(DemandRotation.ZONE).toInstant().toEpochMilli();
        var period=DemandRotation.period(now);
        var out=new ArrayList<String>();
        if(Instant.ofEpochMilli(period.start()).atZone(DemandRotation.ZONE).toLocalDate().equals(day)){
            out.add("Nowa rotacja skupu • "+OFFERED);
            out.add("Od 00:00 do "+DATE.format(Instant.ofEpochMilli(period.end()))+" • /sklep rotacja");
        }
        var boost=DemandRotation.boostFor(period);
        if(boost!=null&&Instant.ofEpochMilli(boost.start()).atZone(DemandRotation.ZONE).toLocalDate().equals(day)){
            out.add("Boost skupu • "+MarketOrdersService.name(boost.material()));
            out.add(TIME.format(Instant.ofEpochMilli(boost.start()))+"–"+TIME.format(Instant.ofEpochMilli(boost.end()))
                    +" • +"+boost.percent()+"% • pula "+EconomyManager.format(DemandRotation.BOOST_POOL_CENTS)+" $");
        }
        for(var sale:BuildingShopPromotion.forWeek(day))
            if(Instant.ofEpochMilli(sale.start()).atZone(DemandRotation.ZONE).toLocalDate().equals(day)){
                out.add("Okazja w sklepie • "+sale.category().label()+" −"+sale.discountPercent()+"%");
                out.add(TIME.format(Instant.ofEpochMilli(sale.start()))+"–"+TIME.format(Instant.ofEpochMilli(sale.end()))+" • /sklep promocje");
            }
        return List.copyOf(out);
    }
    public static List<String> hud(long now){
        var boost=DemandRotation.boost(now);
        if(boost==null)return List.of();
        return List.of("Boost skupu • "+MarketOrdersService.name(boost.material())+" +"+boost.percent()
                +"% • do wyczerpania puli • "+left(boost.end()-now)+" • /sklep rotacja");
    }
    public static List<List<String>> chat(long now){
        var period=DemandRotation.period(now);var boost=DemandRotation.boost(now);
        return List.of(boost==null?List.of("&#FFB366&lSKUP • ROTACJA",
                "&#E8EEF6"+OFFERED+". Nowy zestaw co 2–3 dni.",
                "&#E8EEF6Zmiana ofert: &#FFE47A"+DATE.format(Instant.ofEpochMilli(period.end()))," ","&8➜ &#FFE47A/sklep rotacja")
                :List.of("&#FFB366&lBOOST SKUPU • TERAZ",
                "&#FFE47A"+MarketOrdersService.name(boost.material())+" &#89E5B0+"+boost.percent()+"% • do wyczerpania puli",
                "&#E8EEF6Pula wydarzenia: &#FFE47A"+EconomyManager.format(DemandRotation.BOOST_POOL_CENTS)+" $",
                "&#E8EEF6Do końca: &#FFE47A"+left(boost.end()-now)," ","&8➜ &#FFE47A/sklep rotacja"));
    }
    public static String boostDiscord(long now){
        return boostDiscord(now,DemandRotation.BOOST_POOL_CENTS);
    }
    public static String boostDiscord(long now,long remainingCents){
        var boost=Objects.requireNonNull(DemandRotation.boost(now));
        var demand=DemandRotation.effectiveDemand(DemandRotation.find(boost.periodKey(),boost.material()),now);
        return "**"+MarketOrdersService.name(boost.material())+"**\n\nCena skupu: **"
                +EconomyManager.format(demand.unitCents())+" $/szt.** (+"+boost.percent()+"% do ceny rotacji)\n\n"
                +"Bez osobistego limitu sztuk, do wyczerpania wspólnej puli **"
                +EconomyManager.format(Math.clamp(remainingCents,0,DemandRotation.BOOST_POOL_CENTS))+" $** lub do <t:"+boost.end()/1000+":t>.\n\n"
                +"Obowiązuje wspólny dzienny budżet nagród i osobisty limit dochodu.\n\n"
                +"Sprzedasz w `/sklep` → **Rotacja skupu**.";
    }
    private static String left(long millis){long m=Math.max(1,(millis+59999)/60000);return m>=60?m/60+" h "+m%60+" min":m+" min";}
}
