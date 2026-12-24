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
            assertTrue(share>.6&&share<.7,"poziom "+tier+": "+share);
            // A stack of coal keeps an ordinary generator going for most of a day of play at least.
            assertTrue(RawStoneRules.missingHourly(tier,RawStoneModule.BRAK)<=9);
        }
        for(int tier=2;tier<=5;tier++)assertTrue(RawStoneModule.BRAK.hourly(tier,"COBBLESTONE")>RawStoneModule.BRAK.hourly(tier-1,"COBBLESTONE")*1.2);
    }
    @Test void everyLevelDigsMuchMoreOreThanTheLastOneAndTheFourthAddsEmeralds(){
        for(int tier=2;tier<=5;tier++){
            assertTrue(RawStoneRules.moreOre(tier)>=50,"poziom "+tier+": +"+RawStoneRules.moreOre(tier)+"%");
            for(String material:RawStoneRules.minerals())
                assertTrue(RawStoneModule.BRAK.hourly(tier,material)>=RawStoneModule.BRAK.hourly(tier-1,material),material+" "+tier);
        }
        assertEquals(4,RawStoneRules.unlockedAt("EMERALD"));
        assertEquals(1,RawStoneRules.unlockedAt("DIAMOND"));
        // Four of the best generators: a handful of gems a day, never a stack.
        assertTrue(4*RawStoneModule.BRAK.hourly(5,"DIAMOND")*24<=14,"diamenty dalej warto kopać samemu");
        assertTrue(4*RawStoneModule.BRAK.hourly(5,"EMERALD")*24<=12,"szmaragdy też");
    }
    @Test void exactBasisPointsAndBoundedCombo(){
        for(int tier=1;tier<=5;tier++){
            var counts=new HashMap<String,Integer>();int level=tier;
            for(int i=0;i<RawStoneRules.SCALE;i++){
                int draw=i;
                counts.merge(RawStoneRules.draw(new java.util.Random(0){
                    @Override public int nextInt(int bound){assertEquals(RawStoneRules.SCALE,bound);return draw;}
                },RawStoneModule.BRAK,level),1,Integer::sum);
            }
            for(String material:RawStoneRules.minerals())assertEquals(RawStoneRules.weight(tier,material),counts.getOrDefault(material,0),material+" "+tier);
            assertFalse(counts.containsKey("RAWSTONE_FRAGMENT"));
        }
        assertEquals(0,RawStoneRules.bonus(99,0));
        assertEquals(1,RawStoneRules.bonus(100,9));
        assertEquals(0,RawStoneRules.bonus(100,10));
    }
}
