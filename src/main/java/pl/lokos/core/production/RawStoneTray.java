package pl.lokos.core.production;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Goods that wait inside a generator, because the plot warehouse is full. The generator keeps digging for
 * {@link #MINUTES} minutes, then it jams; as soon as there is room, everything goes to the warehouse at once.
 */
record RawStoneTray(int minutes,Map<String,Integer> goods) {
    static final int MINUTES=10;
    static final RawStoneTray EMPTY=new RawStoneTray(0,Map.of());
    RawStoneTray{
        goods=Map.copyOf(goods);
        if(minutes<0||minutes>MINUTES||minutes==0!=goods.isEmpty())throw new IllegalArgumentException("Błędna taca generatora.");
    }
    boolean full(){return minutes>=MINUTES;}
    int amount(){return goods.values().stream().mapToInt(Integer::intValue).sum();}
    /** What goes to the warehouse now: everything that waited and the fresh goods. */
    Map<String,Integer> with(Map<String,Integer> fresh){
        var out=new HashMap<>(goods);
        fresh.forEach((material,amount)->out.merge(material,amount,Integer::sum));
        return out;
    }
    RawStoneTray wait(Map<String,Integer> fresh){return new RawStoneTray(minutes+1,with(fresh));}
    /** What still waits after a part of the goods went to the warehouse. Fewer goods mean fewer waiting minutes, so the generator digs again. */
    static RawStoneTray rest(Map<String,Integer> goods,Map<String,Integer> stored,int minutes){
        var out=new HashMap<String,Integer>();int all=0,left=0;
        for(var entry:goods.entrySet()){
            int stays=entry.getValue()-stored.getOrDefault(entry.getKey(),0);all+=entry.getValue();
            if(stays>0){out.put(entry.getKey(),stays);left+=stays;}
        }
        return left==0?EMPTY:new RawStoneTray(Math.clamp(Math.ceilDiv(minutes*left,all),1,MINUTES),out);
    }
    String stored(){
        if(minutes==0)return "";
        var out=new StringBuilder().append(minutes).append(';');
        new TreeMap<>(goods).forEach((material,amount)->out.append(material).append(':').append(amount).append(','));
        return out.substring(0,out.length()-1);
    }
    static RawStoneTray read(String text){
        if(text==null||text.isEmpty())return EMPTY;
        int cut=text.indexOf(';');var goods=new HashMap<String,Integer>();
        for(String part:text.substring(cut+1).split(",")){
            int colon=part.indexOf(':');
            goods.put(part.substring(0,colon),Integer.parseInt(part.substring(colon+1)));
        }
        return new RawStoneTray(Integer.parseInt(text.substring(0,cut)),goods);
    }
}
