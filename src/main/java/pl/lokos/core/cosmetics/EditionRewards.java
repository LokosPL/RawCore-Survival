package pl.lokos.core.cosmetics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Limitowane kosmetyki na koniec edycji: najładniejsze działki i topki rankingów. Czysta logika (bez Bukkita),
 * dzięki czemu plan da się sprawdzić testem; przyznaje je administrator komendą /voucher edycja przyznaj.
 * Działki: TOP 1 dostaje skrzydła Ogrodu Mistrza i kapelusz, miejsca 2–3 sam kapelusz.
 * Topki: 1. miejsce w którejkolwiek kategorii dostaje koronę i skrzydła Mistrza, miejsca 2–3 puchar i skrzydła Elity
 * (każdy gracz dostaje tylko najlepszy zestaw, bez duplikatów).
 */
public final class EditionRewards {
    private EditionRewards(){}
    public record Award(UUID player,String cosmetic,String reason){}

    static final String PLOT_WINGS="wings_plot_garden",PLOT_HAT="hat_plot_champion";
    static final String CHAMPION_WINGS="wings_rank_champion",CHAMPION_HAT="hat_rank_crown";
    static final String ELITE_WINGS="wings_rank_elite",ELITE_HAT="hat_rank_trophy";

    /**
     * @param plotOwners właściciele działek w kolejności rankingu (1. = najładniejsza); liczy się pierwsze trzy
     * @param rankings kategoria -> gracze w kolejności miejsc (liczy się pierwsze trzy)
     */
    public static List<Award> plan(List<UUID> plotOwners,Map<String,List<UUID>> rankings){
        Map<UUID,Integer> bestRank=new LinkedHashMap<>();
        Map<UUID,String> bestWhere=new LinkedHashMap<>();
        for(var entry:rankings.entrySet()){
            List<UUID> rows=entry.getValue();
            for(int i=0;i<rows.size()&&i<3;i++){
                UUID id=rows.get(i);
                Integer known=bestRank.get(id);
                if(known==null||i+1<known){bestRank.put(id,i+1);bestWhere.put(id,entry.getKey());}
            }
        }
        List<Award> out=new ArrayList<>();
        Map<UUID,Boolean> plotSeen=new LinkedHashMap<>();
        for(int i=0;i<plotOwners.size()&&i<3;i++){
            UUID id=plotOwners.get(i);
            if(id==null||plotSeen.put(id,true)!=null)continue;
            if(i==0)out.add(new Award(id,PLOT_WINGS,"najładniejsza działka edycji"));
            out.add(new Award(id,PLOT_HAT,"TOP "+(i+1)+" działek edycji"));
        }
        for(var entry:bestRank.entrySet()){
            boolean first=entry.getValue()==1;
            String where=bestWhere.get(entry.getKey());
            String reason="TOP "+entry.getValue()+" • "+where;
            out.add(new Award(entry.getKey(),first?CHAMPION_WINGS:ELITE_WINGS,reason));
            out.add(new Award(entry.getKey(),first?CHAMPION_HAT:ELITE_HAT,reason));
        }
        return out;
    }
}
