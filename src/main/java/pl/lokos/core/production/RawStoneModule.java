package pl.lokos.core.production;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/** Specialisations of a RawStone generator from level 3: every one gives something and takes something. */
public enum RawStoneModule {
    BRAK("","bez modułu",100,Map.of(),0,List.of("Zwykła praca bez premii i bez kar.")),
    GORNIK("modul_gornika","Moduł Górnika",125,Map.of("*",80),0,List.of("+25% bruku","-20% rud i minerałów")),
    RUDNIK("modul_rudnika","Moduł Rudnika",60,Map.of("*",140,"DIAMOND",100,"EMERALD",100),0,List.of("+40% węgla, miedzi, żelaza, redstone, lapisu i złota","-40% bruku","Diamenty i szmaragdy bez zmian")),
    OSZCZEDNY("modul_oszczedny","Moduł Oszczędny",90,Map.of("*",90),3,List.of("Co trzecia minuta pracy bez zużycia paliwa","-10% bruku, rud i minerałów")),
    GEOLOG("modul_geologa","Moduł Geologa",50,Map.of("*",70,"LAPIS_LAZULI",200,"GOLD_NUGGET",200,"DIAMOND",150,"EMERALD",150),0,
            List.of("Dwa razy więcej lapisu i złota, +50% diamentów i szmaragdów","-50% bruku","-30% węgla, miedzi, żelaza i redstone"));

    /** Generator level from which a module fits. */
    public static final int REQUIRED_TIER=3;
    private final String item,label;private final int stone,freeEvery;private final Map<String,Integer> percent;private final List<String> effects;
    RawStoneModule(String item,String label,int stone,Map<String,Integer> percent,int freeEvery,List<String> effects){
        this.item=item;this.label=label;this.stone=stone;this.percent=percent;this.freeEvery=freeEvery;this.effects=effects;
    }
    public String item(){return item;}
    public String label(){return label;}
    public List<String> effects(){return effects;}
    static RawStoneModule of(String name){
        for(RawStoneModule module:values())if(module.name().equals(name))return module;
        return BRAK;
    }
    public int stonePercent(){return stone;}
    /** Does the cycle with this number burn fuel? */
    boolean burns(long cycle){return freeEvery==0||cycle%freeEvery!=0;}
    /** Part of the working minutes that burns fuel. */
    double fuelShare(){return freeEvery==0?1:(freeEvery-1d)/freeEvery;}
    int weight(String material,int base){return base*percent.getOrDefault(material,percent.getOrDefault("*",100))/100;}

    /** Everything one minute of work of a generator gives. */
    Map<String,Integer> produce(int tier,RandomGenerator random){
        int blocks=RawStoneRules.tier(tier).blocks();
        Map<String,Integer> output=new HashMap<>();
        output.put("COBBLESTONE",Math.max(1,blocks*stone/100));
        for(int i=0;i<blocks;i++){
            String drop=RawStoneRules.draw(random,this,tier);
            if(!drop.isEmpty())output.merge(drop,1,Integer::sum);
        }
        return output;
    }
    /** Expected items per hour, for the menu. */
    public double hourly(int tier,String material){
        int blocks=RawStoneRules.tier(tier).blocks();
        if(material.equals("COBBLESTONE"))return 60d*Math.max(1,blocks*stone/100);
        return 60d*blocks*weight(material,RawStoneRules.weight(tier,material))/RawStoneRules.SCALE;
    }
}
