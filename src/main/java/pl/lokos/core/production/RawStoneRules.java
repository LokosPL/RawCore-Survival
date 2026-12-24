package pl.lokos.core.production;

import java.util.List;
import java.util.random.RandomGenerator;

public final class RawStoneRules {
    public record Tier(int ticks,int dollars) {}
    public record Reward(String material,int weight) {}
    private static final List<Tier> TIERS=List.of(new Tier(150,0),new Tier(109,1000),
            new Tier(80,2500),new Tier(63,5000),new Tier(50,10000));
    private static final List<Reward> DROPS=List.of(new Reward("COPPER_INGOT",400),new Reward("COAL",110),
            new Reward("RAW_IRON",100),new Reward("REDSTONE",100),new Reward("LAPIS_LAZULI",70),
            new Reward("GOLD_NUGGET",50),new Reward("DIAMOND",4));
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
    static int points(int tier){return 250*tier;}
    static int weight(String material){for(Reward reward:DROPS)if(reward.material().equals(material))return reward.weight();return 0;}
    public static List<String> minerals(){return DROPS.stream().map(Reward::material).toList();}
    public static String draw(RandomGenerator random){return draw(random,RawStoneModule.BRAK);}
    static String draw(RandomGenerator random,RawStoneModule module){
        int draw=random.nextInt(10_000);
        for(Reward reward:DROPS){int weight=module.weight(reward.material(),reward.weight());if(draw<weight)return reward.material();draw-=weight;}
        return "";
    }
    static int bonus(long blocks,int count){return blocks%100==0&&count<10?1:0;}
}
