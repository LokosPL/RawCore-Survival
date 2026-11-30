package pl.lokos.core.market;

/** Pure pagination math for all market sellers displayed in the piggybank GUI. */
public final class PiggybankPagePolicy {
    public static final int PER_PAGE=21;
    private PiggybankPagePolicy(){}
    public static int pages(int total){
        if(total<0)throw new IllegalArgumentException("Negative seller count");
        return total==0?1:(total-1)/PER_PAGE+1;
    }
    public static int clamp(int requested,int total){
        return Math.clamp(requested,0,pages(total)-1);
    }
    public static int start(int requested,int total){
        return clamp(requested,total)*PER_PAGE;
    }
    public static int end(int requested,int total){
        return Math.min(total,start(requested,total)+PER_PAGE);
    }
}
