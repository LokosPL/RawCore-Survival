package pl.lokos.core.gui;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class GuiFrameFadeTest {
    @Test void rendererUpdatesWinDuringAndAfterAnimation(){
        Map<Integer,String> slots=new HashMap<>(Map.of(0,"frame",4,"loading",8,"frame"));
        GuiFrameFade<String> fade=new GuiFrameFade<>(Map.of(0,"frame",8,"frame"));
        fade.frame(slots::get,slots::put,s->"dark");
        // An asynchronous renderer installs an actionable item over a former blank decoration slot.
        slots.put(0,"claim reward");slots.put(4,"fresh SQL balance");
        fade.frame(slots::get,slots::put,s->"light");
        fade.stop(slots::get,slots::put);
        assertEquals("claim reward",slots.get(0));
        assertEquals("fresh SQL balance",slots.get(4));
        assertEquals("frame",slots.get(8));
    }

    @Test void closeRestoresOnlyOwnedFramesAndCannotBeResumed(){
        Map<Integer,String> slots=new HashMap<>(Map.of(0,"frame",8,"frame"));
        GuiFrameFade<String> fade=new GuiFrameFade<>(Map.copyOf(slots));
        fade.frame(slots::get,slots::put,s->"dark");
        slots.put(8,"new page");
        fade.stop(slots::get,slots::put);
        assertEquals(Map.of(0,"frame",8,"new page"),slots);
        fade.frame(slots::get,slots::put,s->"stale task");
        fade.stop(slots::get,slots::put);
        assertEquals(Map.of(0,"frame",8,"new page"),slots);
    }

    @Test void aRendererMayClearASlotWithoutAnOldFrameRestoringIt(){
        Map<Integer,String> slots=new HashMap<>(Map.of(0,"frame"));
        GuiFrameFade<String> fade=new GuiFrameFade<>(Map.copyOf(slots));
        fade.frame(slots::get,slots::put,s->"dark");
        slots.remove(0);
        fade.frame(slots::get,slots::put,s->"light");
        fade.stop(slots::get,slots::put);
        assertTrue(slots.isEmpty());
    }
    @Test void independentWavePositionsStillRespectFreshAsyncActions(){
        Map<Integer,String> slots=new HashMap<>(Map.of(0,"neutral",4,"neutral",8,"neutral"));
        GuiFrameFade<String> fade=new GuiFrameFade<>(Map.copyOf(slots));
        fade.frame(slots::get,slots::put,(slot,original)->slot==4?"gold":"dark");
        assertEquals("gold",slots.get(4));assertEquals("dark",slots.get(0));
        slots.put(8,"new claim");
        fade.frame(slots::get,slots::put,(slot,original)->"mint-"+slot);
        fade.stop(slots::get,slots::put);
        assertEquals("new claim",slots.get(8));assertEquals("neutral",slots.get(0));assertEquals("neutral",slots.get(4));
    }
}
