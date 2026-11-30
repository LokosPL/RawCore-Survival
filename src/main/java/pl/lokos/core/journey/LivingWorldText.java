package pl.lokos.core.journey;
import java.math.BigDecimal;
/** Display only; authoritative damage, prices and deadlines remain unchanged. */
public final class LivingWorldText {
    private LivingWorldText(){}
    public static String duration(long millis){long seconds=Math.max(0,millis/1000),hours=seconds/3600,minutes=seconds/60%60;return hours>0?hours+" h "+minutes+" min":minutes>0?minutes+" min "+seconds%60+" s":seconds+" s";}
    public static String health(long units){return BigDecimal.valueOf(Math.max(0,units),2).stripTrailingZeros().toPlainString();}
}
