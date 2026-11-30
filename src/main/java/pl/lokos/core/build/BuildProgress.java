package pl.lokos.core.build;

/** Honest estimates: tick budgets at 20 TPS, then observed wall-clock speed. */
public final class BuildProgress {
    private BuildProgress(){}
    public static long seconds(long blocks,int perTick){
        if(blocks<0||perTick<1)throw new IllegalArgumentException();
        return (blocks+20L*perTick-1)/(20L*perTick);
    }
    public static long remaining(long total,long done,long elapsedNanos,int perTick){
        if(total<0||done<0||done>total||elapsedNanos<0)throw new IllegalArgumentException();
        if(done==0)return seconds(total,perTick);
        return (long)Math.ceil((total-done)*(elapsedNanos/1_000_000_000d)/done);
    }
    public static String time(long seconds){
        seconds=Math.max(1,seconds);
        return seconds<60?seconds+" s":seconds/60+" min "+seconds%60+" s";
    }
}
