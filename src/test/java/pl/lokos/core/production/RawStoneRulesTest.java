package pl.lokos.core.production;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import static org.junit.jupiter.api.Assertions.*;

class RawStoneRulesTest {
    @Test void noGeneratorFeedsItselfButMostOfTheCoalIsItsOwn(){
        int[] cost={4,6,8,10,12};
        for(int tier=1;tier<=5;tier++){
            assertEquals(cost[tier-1],RawStoneRules.coal(tier));
            for(RawStoneModule module:RawStoneModule.values()){
                double burned=RawStoneRules.burnedHourly(tier,module),dug=module.hourly(tier,"COAL");
                assertTrue(dug<burned,module+" "+tier+": "+dug+" / "+burned);
                assertEquals(burned-dug,RawStoneRules.missingHourly(tier,module),1e-9);
            }
            double share=RawStoneModule.BRAK.hourly(tier,"COAL")/RawStoneRules.burnedHourly(tier,RawStoneModule.BRAK);
            assertTrue(share>.55&&share<.7,"poziom "+tier+": "+share);
            // A stack of coal keeps an ordinary generator going for most of a day of play at least.
            assertTrue(RawStoneRules.missingHourly(tier,RawStoneModule.BRAK)<=9);
        }
        for(int tier=2;tier<=5;tier++)assertTrue(RawStoneModule.BRAK.hourly(tier,"COBBLESTONE")>RawStoneModule.BRAK.hourly(tier-1,"COBBLESTONE")*1.2);
    }
    @Test void exactBasisPointsAndBoundedCombo(){
        var counts=new HashMap<String,Integer>();
        for(int i=0;i<10000;i++){
            int draw=i;
            String material=RawStoneRules.draw(new java.util.Random(0){
                @Override public int nextInt(int bound){assertEquals(10_000,bound);return draw;}
            });
            counts.merge(material,1,Integer::sum);
        }
        assertEquals(9166,counts.get(""));
        assertEquals(400,counts.get("COPPER_INGOT"));
        assertEquals(4,counts.get("DIAMOND"));
        assertFalse(counts.containsKey("RAWSTONE_FRAGMENT"));
        assertEquals(0,RawStoneRules.bonus(99,0));
        assertEquals(1,RawStoneRules.bonus(100,9));
        assertEquals(0,RawStoneRules.bonus(100,10));
        assertEquals(50,RawStoneRules.tier(5).ticks());
    }
}
