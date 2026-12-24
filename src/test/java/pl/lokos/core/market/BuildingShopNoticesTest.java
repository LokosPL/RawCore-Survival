package pl.lokos.core.market;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BuildingShopNoticesTest {
    private static BuildingShopPromotion.Promotion first(){
        return BuildingShopPromotion.forWeek(LocalDate.of(2026,11,16)).getFirst();
    }
    @Test void upcomingThenActiveNoticesUseTheSameBoundariesAsPrices(){
        var promotion=first();
        String upcoming=String.join(" ",BuildingShopNotices.hud(promotion.start()-30*60_000));
        assertTrue(upcoming.contains("za 30 min"));
        assertTrue(upcoming.contains(promotion.category().label()));
        String active=String.join(" ",BuildingShopNotices.hud(promotion.start()));
        assertTrue(active.contains("koniec za 1 h 30 min"));
        assertTrue(active.contains("−"+promotion.discountPercent()+"%"));
        assertTrue(active.contains("/sklep promocje"));
        assertTrue(BuildingShopNotices.hud(promotion.end()).isEmpty());
    }
    @Test void automaticChatAnnouncesOnlyNearbyOrActiveSales(){
        var promotion=first();
        assertTrue(BuildingShopNotices.chat(promotion.start()-2*86_400_000L).isEmpty());
        String upcoming=String.join("\n",BuildingShopNotices.chat(promotion.start()-1).getFirst());
        assertTrue(upcoming.contains("NADCHODZI"));
        String active=String.join("\n",BuildingShopNotices.chat(promotion.start()).getFirst());
        assertTrue(active.contains("TRWA"));
        assertTrue(active.contains("skrzynce rynku"));
        assertFalse(active.contains("----"));
        assertTrue(BuildingShopNotices.chat(promotion.end()).isEmpty());
    }
}
