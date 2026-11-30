package pl.lokos.core.gui;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class GuiRejectionCooldownTest {
    @Test void repeatedClicksDoNotExtendTheRejectionWindowOrSpamOtherPlayers(){
        var cooldown=new GuiRejectionCooldown(2000);UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        assertTrue(cooldown.allow(first,"access",100));
        for(long now=101;now<2100;now++)assertFalse(cooldown.allow(first,"access",now));
        assertTrue(cooldown.allow(second,"access",150));
        assertTrue(cooldown.allow(first,"access",2100));
    }
    @Test void NewReasonsAndNewSessionsRemainReadable(){
        var cooldown=new GuiRejectionCooldown(2000);UUID player=UUID.randomUUID();
        assertTrue(cooldown.allow(player,"access",100));assertTrue(cooldown.allow(player,"funds",101));
        cooldown.forget(player);assertTrue(cooldown.allow(player,"access",102));
    }
    @Test void backwardsClockDoesNotTurnEveryClickIntoANewNotice(){
        var cooldown=new GuiRejectionCooldown(2000);UUID player=UUID.randomUUID();
        assertTrue(cooldown.allow(player,"access",10000));assertFalse(cooldown.allow(player,"access",1000));
        assertFalse(cooldown.allow(player,"access",2000));assertTrue(cooldown.allow(player,"access",3000));
    }
}
