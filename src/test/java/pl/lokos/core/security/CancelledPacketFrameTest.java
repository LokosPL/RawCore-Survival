package pl.lokos.core.security;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** A packet cancelled by PacketEvents reaches the guard as an empty buffer; it must never count as a flood. */
class CancelledPacketFrameTest {
    @Test
    void emptyFramesPassThroughWithoutDisconnect() {
        var kicks = new ArrayList<String>();
        var channel = new EmbeddedChannel(ClientPacketHandlers.budgetWithReasons((reason, detail) -> kicks.add(reason + " " + detail),
                InventoryPacketLimits.Wire.unknown(), null));
        for (int i = 0; i < 50; i++) {
            channel.writeInbound(Unpooled.buffer(0));
            channel.writeInbound(Unpooled.wrappedBuffer(new byte[]{0x0c}));
        }
        int forwarded = 0;
        while (channel.readInbound() != null) forwarded++;
        assertEquals(100, forwarded);
        assertTrue(kicks.isEmpty(), kicks.toString());
    }
}
