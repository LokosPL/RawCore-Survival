package pl.lokos.core.cosmetics;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class EditionRewardsTest {
    static UUID u(int n){return new UUID(0,n);}
    @Test void plotWinnerGetsWingsAndHatOthersOnlyHat(){
        var plan=EditionRewards.plan(List.of(u(1),u(2),u(3),u(4)),Map.of());
        assertTrue(plan.stream().anyMatch(a->a.player().equals(u(1))&&a.cosmetic().equals("wings_plot_garden")));
        assertEquals(1,plan.stream().filter(a->a.player().equals(u(2))).count());
        assertTrue(plan.stream().noneMatch(a->a.player().equals(u(4))));
    }
    @Test void bestRankingPlaceDecidesTheSetWithoutDuplicates(){
        var plan=EditionRewards.plan(List.of(),new LinkedHashMap<>(Map.of("a",List.of(u(1),u(2)),"b",List.of(u(2),u(1)))));
        var one=plan.stream().filter(a->a.player().equals(u(1))).map(EditionRewards.Award::cosmetic).toList();
        assertTrue(one.contains("wings_rank_champion")&&one.contains("hat_rank_crown")&&!one.contains("wings_rank_elite"));
        assertEquals(2,one.size());
    }
    @Test void secondAndThirdGetEliteSet(){
        var plan=EditionRewards.plan(List.of(),Map.of("a",List.of(u(1),u(2),u(3),u(4))));
        assertTrue(plan.stream().anyMatch(a->a.player().equals(u(3))&&a.cosmetic().equals("wings_rank_elite")));
        assertTrue(plan.stream().noneMatch(a->a.player().equals(u(4))));
    }
    @Test void everyAwardedCosmeticIsAnEditionOne(){
        var plan=EditionRewards.plan(List.of(u(1),u(2),u(3)),Map.of("a",List.of(u(1),u(2),u(3))));
        for(var a:plan)assertEquals(CosmeticCatalog.Source.EDITION,CosmeticCatalog.get(a.cosmetic()).source(),a.cosmetic());
    }
}
