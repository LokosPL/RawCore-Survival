package pl.lokos.core.market;

/** Cosmetic positions only; never participates in winner selection or payment. */
public final class PiggybankOrbit {
    public static final int HEADS=6;
    private PiggybankOrbit(){}
    public record Point(double x,double y,double z,float yaw){}
    public static Point at(long millis,int index){
        if(index<0||index>=HEADS)throw new IllegalArgumentException("Pozycja główki.");
        double angle=Math.IEEEremainder(millis/1100d,Math.PI*2)+index*Math.PI*2/HEADS;
        return new Point(Math.cos(angle)*1.25,.55+Math.sin(angle*2)*.08,Math.sin(angle)*1.25,(float)(90+Math.toDegrees(angle)));
    }
}
