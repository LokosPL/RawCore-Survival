package pl.lokos.core.cosmetics;

import pl.lokos.core.cosmetics.CosmeticCatalog.Slot;

/**
 * The camera of the cosmetic preview, without Bukkit: a few hand-placed shots per kind of cosmetic, joined by a smooth curve
 * (Catmull-Rom). Angle 0 looks the figure in the face, 180 is its back.
 */
final class CosmeticStage {
    private CosmeticStage(){}
    /** @param look height of the point the camera looks at, above the feet */
    record Shot(double at,double angle,double radius,double height,double look){}

    private static final Shot[] HAT={new Shot(0,28,3.2,1.65,1.25),new Shot(.2,8,1.95,1.95,1.95),new Shot(.5,-172,1.95,2.25,1.95),
            new Shot(.8,-340,1.95,2.0,1.95),new Shot(1,-360,3.1,1.7,1.3)};
    private static final Shot[] WINGS={new Shot(0,0,3.6,1.5,1.2),new Shot(.18,-45,3.4,1.6,1.25),new Shot(.45,-180,3.1,1.75,1.3),
            new Shot(.66,-206,2.6,1.9,1.35),new Shot(.86,-322,3.2,1.5,1.2),new Shot(1,-360,3.6,1.5,1.15)};
    private static final Shot[] ARMOR={new Shot(0,24,3.3,1.55,1.0),new Shot(.5,-170,2.8,1.4,1.0),new Shot(1,-350,3.1,1.5,1.0)};
    private static final Shot[] NICK={new Shot(0,-38,2.7,1.9,1.9),new Shot(.5,0,2.3,2.0,2.0),new Shot(1,38,2.7,1.9,1.9)};
    private static final Shot[] KILL={new Shot(0,58,4.4,1.8,1.0),new Shot(.5,86,3.9,1.6,1.0),new Shot(1,116,4.4,1.8,1.0)};
    private static final Shot[] JOIN={new Shot(0,-42,4.3,1.8,1.2),new Shot(.5,0,3.7,1.6,1.2),new Shot(1,42,4.2,1.8,1.2)};

    static Shot[] shots(Slot slot){
        return switch(slot){
            case HAT->HAT;case WINGS->WINGS;case DISCO_ARMOR->ARMOR;case DISCO_NICK->NICK;case KILL_FX->KILL;case JOIN_FX->JOIN;
        };
    }
    /** Length of the film in ticks. */
    static int length(Slot slot){
        return switch(slot){case WINGS->190;case HAT,DISCO_ARMOR->160;case DISCO_NICK->120;case KILL_FX,JOIN_FX->150;};
    }
    /** The farthest the camera goes from the figure. */
    static double reach(Slot slot){
        double most=0;
        for(Shot shot:shots(slot))most=Math.max(most,shot.radius());
        return most;
    }
    static Shot frame(Slot slot,double at){
        Shot[] all=shots(slot);
        double t=Math.max(0,Math.min(1,at));
        int i=0;
        while(i<all.length-2&&t>all[i+1].at())i++;
        Shot a=all[Math.max(0,i-1)],b=all[i],c=all[i+1],d=all[Math.min(all.length-1,i+2)];
        double u=(t-b.at())/(c.at()-b.at());
        return new Shot(t,curve(a.angle(),b.angle(),c.angle(),d.angle(),u),curve(a.radius(),b.radius(),c.radius(),d.radius(),u),
                curve(a.height(),b.height(),c.height(),d.height(),u),curve(a.look(),b.look(),c.look(),d.look(),u));
    }
    private static double curve(double a,double b,double c,double d,double u){
        return .5*(2*b+(c-a)*u+(2*a-5*b+4*c-d)*u*u+(3*b-a-3*c+d)*u*u*u);
    }
    /** Yaw and pitch from a point to another one, as Minecraft counts them. */
    static float[] aim(double dx,double dy,double dz){
        return new float[]{(float)Math.toDegrees(Math.atan2(-dx,dz)),(float)-Math.toDegrees(Math.atan2(dy,Math.hypot(dx,dz)))};
    }
}
