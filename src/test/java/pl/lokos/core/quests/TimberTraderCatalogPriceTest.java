package pl.lokos.core.quests;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import pl.lokos.core.market.BuildingShopCatalog;
import pl.lokos.core.market.BuildingShopPromotion;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class TimberTraderCatalogPriceTest {
    private static TimberTrader.Offer offer(Material material,int amount,long old){return new TimberTrader.Offer(material,amount,old,"Towar");}
    @Test void ordinaryNpcSuppliesUseTheSameCatalogWithOnlyTwentyPercentConvenienceFee(){
        long now=LocalDate.of(2026,11,22).atTime(12,0).atZone(BuildingShopPromotion.ZONE).toInstant().toEpochMilli();
        assertNull(BuildingShopPromotion.active(now));
        for(var supply:java.util.List.of(offer(Material.FURNACE,1,12000),offer(Material.TORCH,32,12000),
                offer(Material.WHEAT_SEEDS,32,8000),offer(Material.BONE_MEAL,32,20000),offer(Material.COOKED_BEEF,8,16000))){
            var product=BuildingShopCatalog.product(supply.material().name());assertNotNull(product);
            long central=BuildingShopCatalog.price(product,now)*supply.amount();
            assertEquals((central*120+99)/100,TimberTrader.price(supply,now));
        }
        assertEquals(120,TimberTrader.price(offer(Material.FURNACE,1,12000),now));
        assertEquals(1152,TimberTrader.price(offer(Material.TORCH,32,12000),now));
    }
    @Test void catalogPromotionsApplyToNpcSuppliesWithoutCompoundingTheConvenienceFee(){
        var sale=BuildingShopPromotion.forWeek(LocalDate.of(2026,11,16)).getFirst();
        var product=BuildingShopCatalog.products(sale.category()).getFirst();
        var supply=offer(Material.valueOf(product.material()),1,999999);
        long expected=(BuildingShopCatalog.price(product,sale.start())*120+99)/100;
        assertEquals(expected,TimberTrader.price(supply,sale.start()));
        var alreadyPriced=offer(supply.material(),1,expected);
        assertEquals(expected,TimberTrader.price(alreadyPriced,sale.start()));
    }
}
