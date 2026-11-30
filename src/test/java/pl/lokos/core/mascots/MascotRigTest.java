package pl.lokos.core.mascots;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class MascotRigTest {
    static final class Part {
        Entity entity,vehicle;Location at;boolean valid=true;int removed,teleports,transforms,rotations;float view;Transformation pose;
        Part(Class<? extends Entity> type,Location at){
            this.at=at.clone();entity=(Entity)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,a)->switch(m.getName()){
                case "getLocation"->this.at.clone();case "getWorld"->this.at.getWorld();case "isValid"->valid;case "getVehicle"->vehicle;
                case "setRotation"->{rotations++;this.at.setYaw((float)a[0]);yield null;}
                case "setViewRange"->{view=(float)a[0];yield null;}
                case "setTransformation"->{transforms++;pose=(Transformation)a[0];yield null;}
                case "remove"->{removed++;valid=false;yield null;}
                case "teleport","teleportAsync"->{teleports++;throw new AssertionError("Rig must never teleport any entity");}
                default->{if(m.getReturnType()==void.class)yield null;throw new UnsupportedOperationException(m.getName());}
            });
        }
    }
    static final class Scene {
        final List<Part> parts=new ArrayList<>();boolean accept=true,deferred;int mounted,age;
        final World world=(World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},(p,m,a)->{
            if(m.getName().equals("spawn")){
                Part part=new Part((Class<? extends Entity>)a[1],(Location)a[0]);parts.add(part);
                ((Consumer<Entity>)a[2]).accept(part.entity);return part.entity;
            }throw new UnsupportedOperationException(m.getName());
        });
        final Location feet=new Location(world,.5,65,.5);
        final Mob carrier=(Mob)Proxy.newProxyInstance(Mob.class.getClassLoader(),new Class<?>[]{Mob.class},(p,m,a)->switch(m.getName()){
            case "getTicksLived"->age;
            case "getWorld"->world;case "getLocation"->feet.clone();case "isValid"->true;
            case "addPassenger"->{
                if(!accept)yield false;mounted++;
                Part part=parts.stream().filter(s->s.entity==a[0]).findFirst().orElseThrow();part.vehicle=(Entity)p;if(!deferred)part.at=feet.clone().add(0,.7,0);yield true;
            }
            case "teleport","teleportAsync"->throw new AssertionError("Carrier must never teleport");
            default->throw new UnsupportedOperationException(m.getName());
        });
        void nativeStep(double x,double y,double z){age+=2;feet.add(x,y,z);for(Part p:parts)if(p.valid&&p.vehicle==carrier)p.at=feet.clone().add(0,.7,0);}
    }
    @Test void partsFollowNativePassengerMovementAndOnlyLocalPosesChange(){
        var s=new Scene();try(var rig=new MascotRig(s.carrier,true,name->null)){
            assertEquals(9,s.parts.size());assertEquals(9,s.mounted);
            assertEquals(.52*.85,s.parts.getFirst().pose.getTranslation().y+.7,.0001);
            for(int tick=2;tick<=200;tick+=2){s.nativeStep(.08,tick==40?.5:0,0);rig.animate(s.feet,tick,true,false);}
            assertTrue(rig.valid());assertEquals(9,s.parts.size());
            for(Part p:s.parts){assertSame(s.carrier,p.vehicle);assertEquals(0,p.teleports);assertEquals(0,p.removed);}
        }
        for(Part p:s.parts)assertEquals(1,p.removed);
    }
    @Test void aMissingPartIsRepairedWithoutReplacingTheOtherEight(){
        var s=new Scene();try(var rig=new MascotRig(s.carrier,false,name->null)){
            s.parts.get(2).valid=false;rig.repair();assertTrue(rig.valid());assertEquals(10,s.parts.size());
            for(int i=0;i<9;i++)assertEquals(0,s.parts.get(i).removed);
            assertTrue(rig.owns(s.parts.get(9).entity));assertSame(s.carrier,s.parts.get(9).vehicle);
        }
    }
    @Test void aFailedMountCleansEveryCreatedPartWithoutMovingTheCarrier(){
        var s=new Scene();s.accept=false;
        assertThrows(IllegalStateException.class,()->new MascotRig(s.carrier,true,name->null));
        assertEquals(1,s.parts.size());assertEquals(1,s.parts.getFirst().removed);
        assertEquals(.5,s.feet.getX());assertEquals(65,s.feet.getY());
    }
    @Test void animatedPawsStayAboveTheGroundPlane()throws Exception{
        var catalog=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(System.getProperty("rawcraft.workspace",".."),"resourcepack/releases/catalog.json"))).getAsJsonArray();
        var file=catalog.get(0).getAsJsonObject().get("file").getAsString();
        try(var pack=new java.util.zip.ZipFile(java.nio.file.Path.of(System.getProperty("rawcraft.workspace",".."),"resourcepack/releases",file).toFile())){
            var mesh=com.google.gson.JsonParser.parseString(new String(pack.getInputStream(pack.getEntry("assets/core/models/item/mascot_rudi_leg_left.json")).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            var s=new Scene();try(var rig=new MascotRig(s.carrier,true,name->null)){
                for(boolean dance:new boolean[]{false,true})for(int tick=0;tick<120;tick+=2){
                    if(!dance)s.nativeStep(.04,0,0);
                    rig.animate(s.feet,tick,!dance,dance);
                    for(int index:new int[]{4,5}){
                        var pose=s.parts.get(index).pose;
                        for(var element:mesh.getAsJsonArray("elements")){
                            var box=element.getAsJsonObject();var from=box.getAsJsonArray("from");var to=box.getAsJsonArray("to");
                            for(int corner=0;corner<8;corner++){
                                float x=(float)(((corner&1)==0?from:to).get(0).getAsDouble()-8)/16;
                                float y=(float)(((corner&2)==0?from:to).get(1).getAsDouble()-8)/16;
                                float z=(float)(((corner&4)==0?from:to).get(2).getAsDouble()-8)/16;
                                var point=new org.joml.Vector3f(x,y,z).mul(pose.getScale()).rotate(pose.getLeftRotation()).add(pose.getTranslation());
                                assertTrue(point.y+.7>=-.001,"Paw clipped into floor at tick "+tick);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test void blockedMovingAndExcitedResultsNeverDriveStationaryLegs(){
        var scene=new Scene();try(var rig=new MascotRig(scene.carrier,true,name->null)){
            for(int tick=2;tick<=1400;tick+=2){
                rig.animate(scene.feet,tick,true,tick>1000);
                for(int leg:new int[]{4,5}){
                    var pose=scene.parts.get(leg).pose;
                    assertEquals(0,pose.getLeftRotation().angle(),.00001);
                    assertEquals(.1875*.85-.7,pose.getTranslation().y,.00001,"Stationary paws must not bounce during an event");
                }
            }
        }
    }
    @Test void identicalTravelHasIdenticalGaitDespiteDifferentClockAndIdleDuration(){
        var a=new Scene();var b=new Scene();try(var ra=new MascotRig(a.carrier,true,name->null);var rb=new MascotRig(b.carrier,true,name->null)){
            for(int step=1;step<=30;step++){
                a.nativeStep(.05,0,0);b.nativeStep(.05,0,0);
                ra.animate(a.feet,step*2,true,false);rb.animate(b.feet,step*1000,true,false);
                for(int leg:new int[]{4,5})assertEquals(a.parts.get(leg).pose.getLeftRotation(),b.parts.get(leg).pose.getLeftRotation());
            }
            ra.animate(a.feet,100000,true,false);assertEquals(0,a.parts.get(4).pose.getLeftRotation().angle(),.00001);
        }
    }
    @Test void actualClientFixedRotationKeepsTailBehindTorsoAtEveryHeadingAndAnimationPhase()throws Exception{
        var catalog=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(System.getProperty("rawcraft.workspace",".."),"resourcepack/releases/catalog.json"))).getAsJsonArray();
        for(var release:catalog){
            try(var pack=new java.util.zip.ZipFile(java.nio.file.Path.of(System.getProperty("rawcraft.workspace",".."),"resourcepack/releases",release.getAsJsonObject().get("file").getAsString()).toFile())){
                for(boolean rudi:new boolean[]{true,false}){
                    var mesh=com.google.gson.JsonParser.parseString(new String(pack.getInputStream(pack.getEntry("assets/core/models/item/mascot_"+(rudi?"rudi":"lumi")+"_tail.json")).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                    float fixed=(float)Math.toRadians(mesh.getAsJsonObject("display").getAsJsonObject("fixed").getAsJsonArray("rotation").get(1).getAsDouble());
                    var scene=new Scene();try(var rig=new MascotRig(scene.carrier,rudi,name->null)){
                        for(int yaw:new int[]{0,45,90,180,270})for(int tick=0;tick<120;tick+=4){
                            scene.feet.setYaw(yaw);rig.animate(scene.feet,tick,false,true);var part=scene.parts.get(6);var pose=part.pose;
                            // Minecraft order: entity R(-yaw), T, left/scale/right, native Y(pi), FIXED model transform.
                            var tip=new org.joml.Vector3f(0,9f/16,13f/16).rotateY(fixed).rotateY((float)Math.PI)
                                    .rotate(pose.getRightRotation()).mul(pose.getScale()).rotate(pose.getLeftRotation())
                                    .add(pose.getTranslation()).rotateY((float)Math.toRadians(-part.at.getYaw()));
                            double forward=tip.x*-Math.sin(Math.toRadians(yaw))+tip.z*Math.cos(Math.toRadians(yaw));
                            assertTrue(forward<-.65,"Tail points through front: yaw="+yaw+" tick="+tick+" projection="+forward);
                        }
                    }
                }
            }
        }
    }

    @Test void labelUsesOneStableLocalPoseDespiteWalkingStairsTurningAndStalePassengerSnapshots(){
        var s=new Scene();try(var rig=new MascotRig(s.carrier,true,name->null)){
            var label=s.parts.get(8);assertEquals(1,label.transforms);assertEquals(.8f,label.view);
            float height=label.pose.getTranslation().y;int rotations=label.rotations;
            for(int tick=2;tick<=200;tick+=2){
                s.feet.add(.12,tick%10==0?.5:0,.03);s.feet.setYaw(tick*3);s.age+=2;
                // Snapshot intentionally lags behind the native vehicle, including a stale vertical position.
                rig.animate(s.feet,tick,true,false);
                assertEquals(height,label.pose.getTranslation().y);assertEquals(0,label.pose.getTranslation().x);assertEquals(0,label.pose.getTranslation().z);
            }
            assertEquals(1,label.transforms,"Caption interpolation must not restart on every movement frame");assertEquals(rotations,label.rotations);
        }
    }
    @Test void deferredNativeMountCalibratesOnceBeforeMakingTheLabelVisibleAndRecalibratesAfterRemount(){
        var s=new Scene();s.deferred=true;try(var rig=new MascotRig(s.carrier,false,name->null)){
            var label=s.parts.get(8);assertEquals(0,label.view);assertNull(label.pose);
            s.nativeStep(.1,.5,0);rig.animate(s.feet,2,true,false);
            assertEquals(.8f,label.view);assertEquals(2.1-.7,label.pose.getTranslation().y,.00001);assertEquals(1,label.transforms);
            label.vehicle=null;rig.animate(s.feet,4,false,false);assertEquals(0,label.view);
            s.nativeStep(0,0,0);rig.animate(s.feet,6,false,false);
            assertEquals(.8f,label.view);assertEquals(2,label.transforms);
        }
    }

}
