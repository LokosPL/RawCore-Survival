package pl.lokos.core.chat;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatMentionFormatTest {
    @Test void nicknameWithoutAtIsAMentionShownAsGreenAtNick(){
        assertTrue(ChatMentionFormat.mentions("siema LokosPL co tam","LokosPL"));
        assertTrue(ChatMentionFormat.mentions("siema lokospl","LokosPL"));
        assertTrue(ChatMentionFormat.mentions("@LokosPL!","LokosPL"));
        assertFalse(ChatMentionFormat.mentions("LokosPLowy","LokosPL"));
        assertFalse(ChatMentionFormat.mentions("xLokosPL","LokosPL"));
        assertEquals("hej @LokosPL i @LokosPL",PlainTextComponentSerializer.plainText()
                .serialize(ChatMentionFormat.render("hej lokospl i @LokosPL",false,"LokosPL")));
    }
    @Test void shortNicknamesNeedExactCase(){
        assertTrue(ChatMentionFormat.mentions("hej Kot","Kot"));
        assertFalse(ChatMentionFormat.mentions("mam kota i kot","Kot"));
    }
}
