package pl.lokos.core.anticheat.packet;

import org.junit.jupiter.api.Test;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class PacketElytraFlyCheckTest {
    private final PacketAcSettings.Motion cfg=PacketAcSettings.motionDefaults("ELYTRAFLY");
    private static PacketPlayerData.WorldFrame frame(long tick,int ping,boolean velocity,long grace){
        var m=new PacketPlayerData.MotionFrame(.1,.6,1,true,false,false,false,false,.6,false,true,true);
        return new PacketPlayerData.WorldFrame(tick,grace,ping,20,false,false,false,false,0,velocity,false,0,64,0,true,false,m);
    }
    private int step(PacketElytraFlyCheck c,long t,double dx,double dy,double dz,float yaw,float pitch){
        return c.tick(frame(t,50,false,0),cfg,dx,dy,dz,yaw,pitch,true,false,true,true,t*50_000_000L);
    }
    /** The same formula, written out with its components, as the client applies it. */
    private static double[] vanilla(double x,double y,double z,float yaw,float pitch){
        double f=Math.toRadians(pitch),g=Math.toRadians(yaw),flat=Math.cos(f),lx=-Math.sin(g)*flat,lz=Math.cos(g)*flat;
        double d=Math.hypot(lx,lz),h=Math.hypot(x,z),c=flat*flat;
        y+=.08*(-1+c*.75);
        if(y<0&&d>0){double k=y*-.1*c;x+=lx*k/d;y+=k;z+=lz*k/d;}
        if(f<0&&d>0){double k=h*-Math.sin(f)*.04;x-=lx*k/d;y+=k*3.2;z-=lz*k/d;}
        if(d>0){x+=(lx/d*h-x)*.1;z+=(lz/d*h-z)*.1;}
        return new double[]{x*.99,y*.98,z*.99};
    }
    @Test void honestFlightsNeverRaiseAnything(){
        // Straight glides, dives, climbs, "pitch 40" waves, wild steering and mouse noise, with the start speed of a rocket.
        for(int seed=0;seed<200;seed++){
            var r=new Random(seed);var c=new PacketElytraFlyCheck();
            double[] v={r.nextDouble()*3.4-1.7,-.3+r.nextDouble()*1.5,r.nextDouble()*3.4-1.7};
            float yaw=r.nextFloat()*360,pitch=-40+r.nextFloat()*80;int style=seed%4;
            for(int t=1;t<=1200;t++){
                if(style==0){yaw+=(float)r.nextGaussian();pitch+=(float)r.nextGaussian()*.6f;}
                else if(style==1)pitch=t/70%2==0?40:-40;
                else if(style==2){yaw+=(float)r.nextGaussian()*25;pitch=(float)(Math.sin(t/9.0)*80);}
                pitch=Math.clamp(pitch,-90,90);
                v=vanilla(v[0],v[1],v[2],yaw,pitch);
                assertEquals(0,step(c,t,v[0],v[1],v[2],yaw,pitch),"seed "+seed+" tick "+t);
            }
            assertEquals(0,c.vl());
        }
    }
    @Test void flyingLevelWithoutARocketIsFoundWithinSeconds(){
        for(double speed:new double[]{0,.4,1.2,2.5})for(float pitch:new float[]{0,-30,10}){
            var c=new PacketElytraFlyCheck();int alert=0;
            for(int t=1;t<=140;t++)if((step(c,t,0,0,speed,0,pitch)&PacketFlyCheck.ALERT)!=0&&alert==0)alert=t;
            assertTrue(alert>0,"speed "+speed+" pitch "+pitch);
            assertTrue(c.vl()>=25);
        }
    }
    @Test void climbingWithoutARocketIsFound(){
        var c=new PacketElytraFlyCheck();
        for(int t=1;t<=100;t++)step(c,t,0,.3,.2,0,-20);
        assertTrue(c.vl()>=20);
    }
    @Test void onePushNowAndThenIsForgiven(){
        var c=new PacketElytraFlyCheck();double[] v={0,0,1};
        for(int t=1;t<=1200;t++){
            v=vanilla(v[0],v[1],v[2],0,20);
            if(t%11==0){v[1]+=.42;v[2]+=.2;} // hopping along the ground with open wings
            step(c,t,v[0],v[1],v[2],0,20);
        }
        assertEquals(0,c.vl());
    }
    @Test void rocketsWaterPushesAndLagSwitchTheCheckOff(){
        var c=new PacketElytraFlyCheck();
        for(int t=1;t<=100;t++){
            assertEquals(0,c.tick(frame(t,50,false,0),cfg,0,1.2,1.7,0,-40,true,false,false,true,t*50_000_000L));
            assertEquals(0,c.tick(frame(t,50,true,0),cfg,0,1.2,1.7,0,-40,true,false,true,true,t*50_000_000L));
            assertEquals(0,c.tick(frame(t,900,false,500),cfg,0,1.2,1.7,0,-40,true,false,true,true,t*50_000_000L));
            assertEquals(0,c.tick(frame(t,50,false,0),cfg,0,1.2,1.7,0,-40,true,false,true,false,t*50_000_000L));
        }
        assertEquals(0,c.vl());
    }
    @Test void aFasterClockIsSeenInTheAirToo(){
        var fast=new PacketElytraFlyCheck();double[] v={0,0,1.5};
        for(int t=1;t<=600;t++){
            v=vanilla(v[0],v[1],v[2],0,30);
            fast.tick(frame(t*2/3,50,false,0),cfg,v[0],v[1],v[2],0,30,true,false,true,true,t*33_000_000L);
        }
        assertTrue(fast.vl()>=10);
    }
}
