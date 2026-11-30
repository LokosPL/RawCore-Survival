package pl.lokos.core.journey;
import org.junit.jupiter.api.Test;
import pl.lokos.core.events.EventType;
import static org.junit.jupiter.api.Assertions.*;
class LivingWorldTextTest {
    @Test void countdownShowsSecondsInsteadOfZeroMinutes(){assertEquals("0 s",LivingWorldText.duration(-1));assertEquals("59 s",LivingWorldText.duration(59999));assertEquals("1 min 1 s",LivingWorldText.duration(61000));assertEquals("1 h 1 min",LivingWorldText.duration(3660000));}
    @Test void supportThresholdPreservesQuarterHitPointPrecision(){assertEquals("20",LivingWorldText.health(80*25));assertEquals("20.25",LivingWorldText.health(81*25));assertEquals("0.01",LivingWorldText.health(1));assertEquals("0",LivingWorldText.health(-1));}
    @Test void guideDescribesAllNineEventsUsingExistingInstructions(){assertEquals(9,EventType.values().length);for(var e:EventType.values()){assertEquals(3,e.instructions().size());assertFalse(e.guide().isBlank());assertTrue(e.instructions().stream().allMatch(s->s!=null&&!s.isBlank()));assertThrows(UnsupportedOperationException.class,()->e.instructions().clear());}}
}
