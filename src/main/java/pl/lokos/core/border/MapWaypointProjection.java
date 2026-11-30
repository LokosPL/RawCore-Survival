package pl.lokos.core.border;

import java.util.Objects;
import java.util.UUID;

/** Camera-relative guidance and bounded render coordinates. Never reads a destination chunk. */
public final class MapWaypointProjection {
    public static final double RANGE=24,MIN_RANGE=3;
    private static final String[] ARROWS={"↑","↗","→","↘","↓","↙","←","↖"};
    private static final String[] CARDINALS={"S","SW","W","NW","N","NE","E","SE"};
    private MapWaypointProjection(){}
    public record Marker(double x,double y,double z,float scale,double horizontalRange){}
    public record Bearing(String arrow,String cardinal,double relativeYaw){}
    public static Bearing bearing(double dx,double dz,float yaw){
        finite(dx,dz,yaw);
        if(dx==0&&dz==0)throw new IllegalArgumentException("Zero-length waypoint bearing");
        double targetYaw=Math.toDegrees(Math.atan2(-dx,dz));
        double relative=wrap(targetYaw-yaw);
        int arrow=Math.floorMod((int)Math.floor((relative+22.5)/45),8);
        int cardinal=Math.floorMod((int)Math.floor((targetYaw+22.5)/45),8);
        return new Bearing(ARROWS[arrow],CARDINALS[cardinal],relative);
    }
    public static Marker marker(double eyeX,double eyeY,double eyeZ,double targetX,double targetZ,double maximumRange){
        finite(eyeX,eyeY,eyeZ,targetX,targetZ,maximumRange);
        if(maximumRange<MIN_RANGE||maximumRange>RANGE)throw new IllegalArgumentException("Waypoint render range");
        double dx=targetX-eyeX,dz=targetZ-eyeZ,length=Math.hypot(dx,dz);
        if(length==0)throw new IllegalArgumentException("Zero-length waypoint");
        double range=Math.min(maximumRange,Math.max(MIN_RANGE,length));
        float scale=(float)Math.clamp(range/12,.65,2);
        return new Marker(eyeX+dx/length*range,eyeY+2.75,eyeZ+dz/length*range,scale,range);
    }
    public static boolean visibleWorld(UUID playerWorld,UUID targetWorld,boolean allowed){
        return allowed&&Objects.equals(playerWorld,targetWorld)&&playerWorld!=null;
    }
    public static float progress(long initialDistance,long distance){
        if(distance<=0)return 1;
        return (float)Math.clamp(1-distance/(double)Math.max(1,initialDistance),.03,1);
    }
    private static double wrap(double angle){return angle-360*Math.floor((angle+180)/360);}
    private static void finite(double... values){for(double v:values)if(!Double.isFinite(v))throw new IllegalArgumentException("Non-finite waypoint coordinate");}
}
