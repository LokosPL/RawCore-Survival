package pl.lokos.core.events;

import org.junit.jupiter.api.Test;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.market.DemandRotation;
import pl.lokos.core.market.MarketOrdersService;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class DemandDiscordPresentationTest {
    private static DemandRotation.Period first(){
        return DemandRotation.period(LocalDate.of(2026,1,5).atStartOfDay(DemandRotation.ZONE).toInstant().toEpochMilli());
    }
    @Test void boostPriceAndUnlimitedLabelAppearOnlyWithinTheAuthoritativeWindow(){
        var boost=DemandRotation.boostFor(first());assertNotNull(boost);
        var demands=DemandRotation.demands(boost.start());
        String before=WeeklyDiscordText.orders(boost.start()-1,demands);
        String active=WeeklyDiscordText.orders(boost.start(),demands);
        String ended=WeeklyDiscordText.orders(boost.end(),demands);
        var base=demands.stream().filter(d->d.material().equals(boost.material())).findFirst().orElseThrow();
        var effective=DemandRotation.effectiveDemand(base,boost.start());
        String name=MarketOrdersService.name(boost.material());
        assertTrue(before.contains(name+" — **"+EconomyManager.format(base.unitCents())+" $/szt.**"));
        assertTrue(active.contains(name+" — **"+EconomyManager.format(effective.unitCents())+" $/szt.** ⚡ **BOOST • WSPÓLNA PULA**"));
        assertTrue(active.contains("**⚡ Boost skupu trwa**"));
        assertTrue(active.contains("<t:"+boost.end()/1000+":R>"));
        assertFalse(before.contains("BOOST • WSPÓLNA PULA"));
        assertFalse(ended.contains("BOOST • WSPÓLNA PULA"));
        assertFalse(ended.contains("**⚡ Boost skupu trwa**"));
        assertTrue(ended.contains(name+" — **"+EconomyManager.format(base.unitCents())+" $/szt.**"));
    }
    @Test void activeMessageReportsActualRemainingPoolAndItsFinancialLimit(){
        var boost=DemandRotation.boostFor(first());assertNotNull(boost);
        String text=WeeklyDiscordText.orders(boost.start(),DemandRotation.demands(boost.start()),12345);
        assertTrue(text.contains("Pozostała pula boosta: **"+EconomyManager.format(12345)+" $**"));
        assertTrue(text.contains("do jej wyczerpania"));
        assertTrue(text.contains("dzienny budżet"));
        assertFalse(text.contains("sprzedajesz bez limitu."));
    }
    @Test void everyRotatingSetAndItsBoostFitInOneUntruncatedDiscordDescription(){
        long cursor=first().start();
        for(int i=0;i<120;i++){
            var rotation=DemandRotation.period(cursor);
            var boost=DemandRotation.boostFor(rotation);
            long now=boost==null?rotation.start():boost.start();
            var demands=DemandRotation.demands(now);
            String text=WeeklyDiscordText.orders(now,demands);
            assertTrue(text.startsWith("**Skup • bieżąca rotacja**"));
            assertTrue(text.contains("**12 aktywnych ofert**"));
            assertTrue(text.contains("co **2–3 dni**"));
            assertTrue(text.contains("<t:"+rotation.end()/1000+":F>"));
            assertEquals(12,text.split("\\$/szt\\.\\*\\*",-1).length-1);
            assertTrue(text.length()<3500,"The actual event transport must retain the whole set");
            assertFalse(text.contains("poniedziałek"));
            assertFalse(text.contains("----"));
            cursor=rotation.end();
        }
    }
}
