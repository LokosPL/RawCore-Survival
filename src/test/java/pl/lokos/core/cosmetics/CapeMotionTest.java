package pl.lokos.core.cosmetics;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** The cloak of an armour set has to move like the cape of the game: rest, run, fall, step aside. */
class CapeMotionTest {
    private static CapeMotion walk(int ticks,double dx,double dy,double dz,float body,boolean ground){
        var motion=new CapeMotion();for(int i=0;i<=ticks;i++)motion.step(dx*i,70+dy*i,dz*i,body,ground,false);return motion;
    }
    @Test void aStandingPlayerHasAQuietCape(){
        var still=walk(40,0,0,0,30,true);
        assertEquals(CapeMotion.REST,still.lean,.01f);assertEquals(0f,still.side,.01f);
        var low=new CapeMotion();for(int i=0;i<40;i++)low.step(0,70,0,0,true,true);
        assertEquals(CapeMotion.REST+CapeMotion.CROUCH,low.lean,.01f);
    }
    @Test void theFasterThePlayerRunsTheHigherItFlies(){
        // South at yaw 0: walking 0.216, sprinting 0.281 blocks in a tick. The cape sways a little with every step.
        float walking=0,sprinting=0;
        var a=new CapeMotion();var b=new CapeMotion();
        for(int i=0;i<200;i++){a.step(0,70,.216*i,0,true,false);b.step(0,70,.281*i,0,true,false);if(i>=100){walking+=a.lean/100;sprinting+=b.lean/100;}}
        assertTrue(walking>30&&walking<45,"walking "+walking);assertTrue(sprinting>walking+5&&sprinting<60,"sprinting "+sprinting);
        assertTrue(walk(100,0,0,-.216,0,true).lean<CapeMotion.REST+5,"walking backwards never pushes it through the body");
        assertEquals(walk(100,0,0,.216,0,false).lean,walk(100,.216,0,0,-90,false).lean,.01f,"the same in every direction");
    }
    @Test void fallingLiftsItAndASideStepSwingsItTheOtherWay(){
        assertTrue(walk(30,0,-.6,0,0,false).lean>20);
        // At yaw 0 the left side of the player is east (+x): moving there leaves the cloth on the right.
        assertTrue(walk(60,.1,0,0,0,true).side<-3);assertTrue(walk(60,-.1,0,0,0,true).side>3);
    }
    private static Vector3f hem(float yaw,float lean,float side,boolean crouched){
        var pose=ArmorCapes.pose(yaw,lean,side,crouched);
        return new Vector3f(0,-1,0).mul(pose.getScale()).rotate(pose.getLeftRotation()).add(pose.getTranslation());
    }
    @Test void itHangsBehindTheBackWhereverThePlayerLooks(){
        var south=hem(0,CapeMotion.REST,0,false);assertTrue(south.z<-.25f&&Math.abs(south.x)<.01f&&south.y<-1.2f,south.toString());
        var west=hem(90,CapeMotion.REST,0,false);assertTrue(west.x>.25f&&Math.abs(west.z)<.01f,west.toString()); // looks to -x, so the back is at +x
        assertTrue(hem(0,50,0,false).y>south.y&&hem(0,50,0,false).z<south.z,"a run lifts the hem backwards");
        assertTrue(hem(0,CapeMotion.REST,8,false).x>0&&hem(0,CapeMotion.REST,-8,false).x<0,"left is +x at yaw 0");
        var crouched=hem(0,CapeMotion.REST+CapeMotion.CROUCH,0,true);assertTrue(crouched.z<south.z,crouched.toString());
    }
    @Test void everyCloakHasItsModel()throws Exception{
        Path pack=Path.of("../RawCore-Network/resourcepack/source/assets/core");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(pack));
        for(String item:ArmorCapes.ITEMS){
            assertTrue(Files.isRegularFile(pack.resolve("items/"+item+"_cape.json")),item);assertTrue(Files.isRegularFile(pack.resolve("models/item/"+item+"_cape.json")),item);
            assertTrue(Files.isRegularFile(pack.resolve("textures/item/art_"+item+"_cape.png")),item);
        }
    }
}
