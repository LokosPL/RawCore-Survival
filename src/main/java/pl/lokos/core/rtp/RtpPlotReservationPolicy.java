package pl.lokos.core.rtp;

import pl.lokos.core.plots.PlotRules;

/** Pure, inclusive candidate-vs-reserved-plot footprint intersection. */
public final class RtpPlotReservationPolicy {
    private RtpPlotReservationPolicy(){}
    public static boolean intersects(PlotRules.Box box,int centerX,int centerZ,int radius){
        if(box==null||radius<0||radius>2)return false;
        long minX=(long)centerX-radius,maxX=(long)centerX+radius;
        long minZ=(long)centerZ-radius,maxZ=(long)centerZ+radius;
        return box.maxX()>=minX&&box.minX()<=maxX
                &&box.maxZ()>=minZ&&box.minZ()<=maxZ;
    }
}
