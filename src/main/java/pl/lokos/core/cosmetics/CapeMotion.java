package pl.lokos.core.cosmetics;

/**
 * How the cape of the game itself moves (AbstractClientPlayer.moveCloak and CapeLayer), one call for every tick: an invisible
 * point trails behind the player and the cloth leans towards it. Pure arithmetic, no server needed.
 */
final class CapeMotion {
    /** Backward lean at rest and the additional one of a crouching player, in degrees. */
    static final float REST=6f,CROUCH=25f;
    private static final float WALKED=.6f;
    private double x,y,z,trailX,trailY,trailZ;
    private float bob,walked;
    private boolean started;
    /** Backward lean (0 = straight down) and the swing to the left side of the player, in degrees. */
    float lean=REST,side;

    /** @param body yaw of the body in degrees */
    void step(double nowX,double nowY,double nowZ,float body,boolean ground,boolean crouching){
        if(!started||Math.abs(nowX-trailX)>10||Math.abs(nowY-trailY)>10||Math.abs(nowZ-trailZ)>10){
            started=true;x=trailX=nowX;y=trailY=nowY;z=trailZ=nowZ;
        }
        double moved=Math.hypot(nowX-x,nowZ-z);
        x=nowX;y=nowY;z=nowZ;
        trailX+=(x-trailX)*.25;trailY+=(y-trailY)*.25;trailZ+=(z-trailZ)*.25;
        walked+=(float)(moved*WALKED);
        bob+=((ground?(float)Math.min(.1,moved):0f)-bob)*.4f;
        double yaw=Math.toRadians(body),dx=trailX-x,dy=trailY-y,dz=trailZ-z;
        double left=dx*Math.cos(yaw)+dz*Math.sin(yaw),front=-dx*Math.sin(yaw)+dz*Math.cos(yaw);
        float lift=(float)Math.clamp(dy*10,-6,32)+(float)Math.sin(walked*6)*32f*bob;
        lean=REST+(float)Math.clamp(-front*100,0,150)/2f+lift+(crouching?CROUCH:0f);
        side=(float)Math.clamp(left*100,-20,20)/2f;
    }
}
