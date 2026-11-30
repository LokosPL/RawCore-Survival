package pl.lokos.core.chat;

import org.junit.jupiter.api.*;
import pl.lokos.core.config.GeneralConfig;
import static org.junit.jupiter.api.Assertions.*;

/** Every stock automatic message gets the common look (icon, title, lines, command); events get the event sound. */
class AnnouncementLookTest {
    @BeforeEach void stock(){GeneralConfig.install(new GeneralConfig());AutoAnnouncementCatalog.setEventActive(()->true);AutoAnnouncementCatalog.setLiveNotices(java.util.List::of);}
    @AfterEach void reset(){GeneralConfig.install(new GeneralConfig());AutoAnnouncementCatalog.setEventActive(()->false);}

    @Test void stockMessagesUseTheCommonCard(){
        assertTrue(AutoAnnouncementCatalog.size()>0);
        for(int i=0;i<AutoAnnouncementCatalog.size();i++){
            var notice=AutoAnnouncementCatalog.notice(i);
            assertNotNull(notice,"Wiadomość "+i+": "+AutoAnnouncementCatalog.lines(i));
            assertFalse(notice.title().isBlank());
            assertTrue(notice.command().startsWith("/")||notice.command().contains("."),notice.command());
            assertTrue(notice.icon().startsWith("[")&&ChatEmotes.glyph(notice.icon())!=null,notice.icon());
            assertNotNull(AutoAnnouncementCatalog.render(notice,null));
        }
    }

    @Test void eventTopicsAreRecognised(){
        assertTrue(AutoAnnouncementCatalog.eventTopic("NOCNE ZLECENIA • TERAZ"));
        assertTrue(AutoAnnouncementCatalog.eventTopic("WYDARZENIA • NAJBLIŻSZY PLAN"));
        assertTrue(AutoAnnouncementCatalog.eventTopic("OTCHŁAŃ • AKTUALNY DOSTĘP"));
        assertFalse(AutoAnnouncementCatalog.eventTopic("SKARBONKA SERWERA"));
        assertEquals("[noc]",AutoAnnouncementCatalog.icon("NOCNE BONUSY"));
        assertEquals("[otchlan]",AutoAnnouncementCatalog.icon("OTCHŁAŃ • AKTUALNY DOSTĘP"));
        assertEquals("[moneta]",AutoAnnouncementCatalog.icon("SKARBONKA"));
    }

    @Test void liveNoticesBecomeEventCards(){
        var live=LiveWorldAnnouncements.messages(java.util.List.of(),java.util.List.of(),null,System.currentTimeMillis());
        AutoAnnouncementCatalog.setLiveNotices(()->live);
        int events=0;
        for(int i=0;i<AutoAnnouncementCatalog.size();i++){var n=AutoAnnouncementCatalog.notice(i);if(n!=null&&n.event())events++;}
        assertTrue(events>0);
    }
}
