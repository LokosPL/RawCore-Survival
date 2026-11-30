package pl.lokos.core.mascots;

import net.kyori.adventure.title.Title;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MascotPetTitlesTest {
    static final class Audience {
        boolean online=true;final List<Title> shown=new ArrayList<>();
        final Player player=(Player)Proxy.newProxyInstance(Player.class.getClassLoader(),new Class<?>[]{Player.class},(p,m,a)->switch(m.getName()){
            case "isOnline"->online;
            case "showTitle"->{shown.add((Title)a[0]);yield null;}
            case "sendMessage","sendActionBar"->throw new AssertionError("Petting must not write to chat/actionbar");
            default->throw new UnsupportedOperationException(m.getName());
        });
    }
    String text(net.kyori.adventure.text.Component c){return PlainTextComponentSerializer.plainText().serialize(c);}
    @Test void acceptedPetIsGoldenTitleWithSharedProgressAndShortTiming(){
        var a=new Audience();MascotPetTitles.accepted(a.player,1,false);var title=a.shown.getFirst();
        assertEquals("DZIĘKUJĘ!",text(title.title()));assertTrue(text(title.subtitle()).contains("1/100"));
        assertEquals(0xFFE47A,title.title().color().value());assertEquals(1600,title.times().stay().toMillis());
    }
    @Test void cooldownUsesTitleAndRoundsUpRatherThanShowingZeroSeconds(){
        var a=new Audience();for(long remaining:new long[]{59000,59001,0})MascotPetTitles.cooldown(a.player,remaining);
        assertEquals("Kolejne głaskanie: 59 s",text(a.shown.get(0).subtitle()));
        assertEquals("Kolejne głaskanie: 60 s",text(a.shown.get(1).subtitle()));
        assertEquals("Kolejne głaskanie: 1 s",text(a.shown.get(2).subtitle()));
    }
    @Test void hundredthPetAnnouncesTheQueuedEventInsteadOfZeroProgress(){
        var a=new Audience();MascotPetTitles.accepted(a.player,0,true);assertTrue(text(a.shown.getFirst().title()).contains("CEL"));
        assertTrue(text(a.shown.getFirst().title()).contains("100/100"));assertTrue(text(a.shown.getFirst().subtitle()).contains("kolejce"));assertFalse(text(a.shown.getFirst().subtitle()).contains("0/100"));
    }
    @Test void failureIsTitleAndOfflinePlayersReceiveNothing(){
        var a=new Audience();MascotPetTitles.failed(a.player);assertEquals(1,a.shown.size());
        a.online=false;MascotPetTitles.accepted(a.player,2,false);MascotPetTitles.cooldown(a.player,1000);MascotPetTitles.failed(a.player);assertEquals(1,a.shown.size());
    }
    @Test void headingsRemainShortEnoughForSmallClientWindows(){
        var a=new Audience();MascotPetTitles.accepted(a.player,1,false);MascotPetTitles.accepted(a.player,0,true);
        MascotPetTitles.cooldown(a.player,60000);MascotPetTitles.failed(a.player);
        for(Title title:a.shown){assertTrue(text(title.title()).length()<=12);assertTrue(text(title.subtitle()).length()<=28);}
    }

    @Test void testingGoalAndCooldownAreRevealedOnFirstClickOnlyThroughTitle(){
        var a=new Audience();MascotPetTitles.accepted(a.player,0,true,1);
        var t=a.shown.getFirst();assertEquals("CEL 1/1",text(t.title()));
        assertTrue(text(t.subtitle()).contains("kolejce"));assertTrue(text(t.subtitle()).contains("60 s"));
    }
    @Test void overheadLabelsContainOnlyTheFourColoredLetters(){
        for(boolean rudi:new boolean[]{true,false}){
            var label=pl.lokos.core.helpers.Colors.color(MascotEvents.name(rudi));
            assertEquals(rudi?"RUDI":"LUMI",text(label));
            assertFalse(MascotEvents.name(rudi).contains("\n"));
        }
    }

}
