package pl.lokos.core.production;

import java.util.List;
import java.util.random.RandomGenerator;

public final class RawStoneRules {
    /** @param blocks blocks one minute of work digs */
    public record Tier(int blocks,int dollars) {public int ticks(){return 1200/blocks;}}
    /** @param weights chance per block on every level, in 1/100 000 */
    public record Reward(String material,int... weights) {}
    static final int SCALE=100_000;
    private static final List<Tier> TIERS=List.of(new Tier(8,0),new Tier(10,500),
            new Tier(13,1000),new Tier(16,2000),new Tier(20,3000));
    /** Better levels dig much more ore and only a little more cobblestone, so the warehouse does not drown in stone. */
    private static final List<Reward> DROPS=List.of(new Reward("COPPER_INGOT",3000,3600,4200,4900,5600),new Reward("COAL",1100,1300,1330,1350,1300),
            new Reward("RAW_IRON",800,1200,1700,2350,3100),new Reward("REDSTONE",750,1250,1850,2550,3400),new Reward("LAPIS_LAZULI",500,800,1200,1700,2300),
            new Reward("GOLD_NUGGET",400,750,1250,1850,2600),
            // A generator works day and night, so diamonds and emeralds have to stay a rare surprise.
            new Reward("DIAMOND",4,6,8,10,12),new Reward("EMERALD",0,0,0,5,10));
    private RawStoneRules() {}
    public static Tier tier(int tier){return TIERS.get(tier-1);}
    /** Minutes of work one refuelling gives. */
    public static final int REFUEL_MINUTES=30;
    /** Coal from the plot warehouse for {@link #REFUEL_MINUTES} minutes: 4, 6, 8, 10 and 12. A generator digs only about two thirds of what it burns, so the team has to bring the rest. */
    public static int coal(int tier){return 2+2*tier;}
    /** Coal one generator burns in an hour. */
    static double burnedHourly(int tier,RawStoneModule module){return coal(tier)*60d/REFUEL_MINUTES*module.fuelShare();}
    /** Coal the plot has to add every hour, because the generator does not dig enough of it. */
    static double missingHourly(int tier,RawStoneModule module){return Math.max(0,burnedHourly(tier,module)-module.hourly(tier,"COAL"));}
    static int points(int tier){return pl.lokos.core.plots.PlotScore.generator(tier);}
    static int weight(int tier,String material){for(Reward reward:DROPS)if(reward.material().equals(material))return reward.weights()[tier-1];return 0;}
    /** First level that digs this material. */
    static int unlockedAt(String material){for(int tier=1;tier<=5;tier++)if(weight(tier,material)>0)return tier;return 0;}
    /** Ore and minerals of one level compared to the level before, in percent, without coal. */
    public static long moreOre(int tier){
        double now=0,before=0;
        for(String material:minerals())if(!material.equals("COAL")){now+=RawStoneModule.BRAK.hourly(tier,material);before+=RawStoneModule.BRAK.hourly(tier-1,material);}
        return Math.round((now/before-1)*100);
    }
    public static List<String> minerals(){return DROPS.stream().map(Reward::material).toList();}
    static String draw(RandomGenerator random,RawStoneModule module,int tier){
        int draw=random.nextInt(SCALE);
        for(Reward reward:DROPS){int weight=module.weight(reward.material(),reward.weights()[tier-1]);if(draw<weight)return reward.material();draw-=weight;}
        return "";
    }
    static int bonus(long blocks,int count){return blocks%100==0&&count<10?1:0;}
}
