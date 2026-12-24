package pl.lokos.core.market;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** One promotion clock for the shop, public HUD and the existing automatic chat rotation. */
public final class BuildingShopNotices {
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("dd.MM HH:mm")
            .withZone(ZoneId.of("Europe/Warsaw"));
    private BuildingShopNotices(){}

    public static List<String> hud(long now){
        var active=BuildingShopPromotion.active(now);
        if(active!=null)return List.of("Okazja w sklepie • "+active.category().label()+" −"
                +active.discountPercent()+"% • koniec za "+remaining(active.end()-now)+" • /sklep promocje");
        var next=BuildingShopPromotion.next(now);
        if(next.start()-now<=3_600_000L)return List.of("Okazja w sklepie za "+remaining(next.start()-now)
                +" • "+next.category().label()+" −"+next.discountPercent()+"% • /sklep promocje");
        return List.of();
    }

    public static List<List<String>> chat(long now){
        var active=BuildingShopPromotion.active(now);
        var promotion=active==null?BuildingShopPromotion.next(now):active;
        if(active==null&&promotion.start()-now>86_400_000L)return List.of();
        String timing=active==null?"Start: "+TIME.format(Instant.ofEpochMilli(promotion.start()))
                :"Koniec za "+remaining(promotion.end()-now)+".";
        return List.of(List.of("&#FFB366&lOKAZJA W SKLEPIE • "+(active==null?"NADCHODZI":"TRWA"),
                "&#E8EEF6Kategoria &#FFE47A"+promotion.category().label()+" &#89E5B0−"+promotion.discountPercent()+"%",
                "&#E8EEF6"+timing+" Płacisz pieniędzmi z gry, odbierasz w skrzynce rynku.",
                " ","&8➜ &#FFE47A/market"));
    }

    private static String remaining(long millis){
        long minutes=Math.max(1,(millis+59_999)/60_000);
        return minutes>=60?minutes/60+" h "+minutes%60+" min":minutes+" min";
    }
}
