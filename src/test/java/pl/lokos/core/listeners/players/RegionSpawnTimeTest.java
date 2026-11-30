package pl.lokos.core.listeners.players;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.lokos.core.region.Region;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** API/state tests, not a client-rendering or live Paper/Ghast integration test. */
class RegionSpawnTimeTest {
    private FakeWorld world;
    private Region spawn;
    private RegionPlayerListener.SpawnTimes times;

    @BeforeEach
    void setUp(){
        world=new FakeWorld();
        spawn=region(world,-10,10,-10,10);
        times=new RegionPlayerListener.SpawnTimes();
    }

    @Test
    void enteringUsesAbsoluteNoonOnlyForThatPlayer(){
        FakePlayer player=player(0,0);
        refresh(player);
        assertEquals(1,player.days);
        assertEquals(0,player.resets);
        assertEquals(6000L,player.personal.longValue());
        assertFalse(player.relative);
        assertEquals(18000L,world.time);
    }

    @Test
    void outsidePlayerFollowsActualWorldTimeAndResetsOnlyOnce(){
        FakePlayer player=player(100,100);
        refresh(player);
        world.time=23000;
        refresh(player);
        assertEquals(0,player.days);
        assertEquals(1,player.resets);
        assertEquals(23000L,player.visibleTime());
    }

    @Test
    void repeatedMovementAndFallbackRefreshDoNotResendTime(){
        FakePlayer player=player(0,0);
        for(int tick=0;tick<1000;tick++){
            player.move(world,(tick%10)-5,64+tick%100,(tick%10)-5);
            refresh(player);
        }
        assertEquals(1,player.days);
        assertEquals(0,player.resets);
    }

    @Test
    void enteringLeavingAndReturningTrackActualBlockMembership(){
        FakePlayer player=player(11,0);
        refresh(player);
        player.move(world,10.999,70,0);
        refresh(player);
        assertEquals(6000L,player.visibleTime());
        player.move(world,11,70,0);
        refresh(player);
        assertEquals(18000L,player.visibleTime());
        player.move(world,0,70,0);
        refresh(player);
        assertEquals(2,player.days);
        assertEquals(2,player.resets); // initial outside state and the actual exit
    }

    @Test
    void regionEdgesAndGhastHeightUseExistingInclusiveXzBounds(){
        assertTrue(inside(world,-10,300,-10));
        assertTrue(inside(world,10.999,320,10.999));
        assertTrue(inside(world,0,-60,0));
        assertFalse(inside(world,11,300,0));
        assertFalse(inside(world,0,300,-10.001));
        assertFalse(inside(world,11,300,11));
    }

    @Test
    void negativeCoordinatesAreFlooredRatherThanTruncated(){
        spawn=region(world,-128,-1,-128,-1);
        assertTrue(inside(world,-0.001,200,-0.001));
        assertTrue(inside(world,-128,200,-128));
        assertFalse(inside(world,-128.001,200,-1));
        assertFalse(inside(world,0,200,-1));
    }

    @Test
    void changingDimensionAtIdenticalCoordinatesRestoresDestinationWorldTime(){
        FakePlayer player=player(0,0);
        refresh(player);
        FakeWorld destination=new FakeWorld();
        destination.time=13000;
        player.move(destination,0,70,0);
        times.invalidate(player.player);
        refresh(player);
        refresh(player);
        assertEquals(1,player.days);
        assertEquals(1,player.resets);
        assertEquals(13000L,player.visibleTime());
        assertEquals(18000L,world.time);
        assertEquals(13000L,destination.time);
    }

    @Test
    void returningToSpawnWorldReappliesDayAfterWorldChange(){
        FakePlayer player=player(0,0);
        refresh(player);
        player.move(new FakeWorld(),0,70,0);
        times.invalidate(player.player);
        refresh(player);
        player.move(world,0,70,0);
        times.invalidate(player.player);
        refresh(player);
        assertEquals(2,player.days);
        assertEquals(1,player.resets);
        assertEquals(6000L,player.visibleTime());
    }

    @Test
    void teleportRespawnAndClientLoadInvalidationsCoalesceUntilReconciliation(){
        FakePlayer player=player(0,0);
        refresh(player);
        times.invalidate(player.player);
        times.invalidate(player.player);
        times.invalidate(player.player);
        refresh(player);
        refresh(player);
        assertEquals(2,player.days);
        assertEquals(0,player.resets);
    }

    @Test
    void shutdownBeforeDeferredWorldOrRespawnRefreshStillResetsOwnedDaylight(){
        FakePlayer player=player(0,0);
        refresh(player);
        times.invalidate(player.player);
        times.resetAll(id->player.player);
        assertEquals(1,player.resets);
        assertNull(player.personal);
        times.resetAll(id->{fail("Cleanup must clear ownership and invalidation state");return null;});
    }

    @Test
    void quittingDuringDeferredRefreshResetsAndForgetsThePreviousSession(){
        FakePlayer player=player(0,0);
        refresh(player);
        times.invalidate(player.player);
        times.remove(player.player);
        assertEquals(1,player.resets);
        FakePlayer reconnect=new FakePlayer(world,player.id,0,70,0);
        times.invalidate(reconnect.player);
        refresh(reconnect);
        assertEquals(1,reconnect.days);
        assertEquals(0,reconnect.resets);
    }

    @Test
    void quittingOutsideDoesNotResetTimeAgain(){
        FakePlayer player=player(100,100);
        refresh(player);
        times.invalidate(player.player);
        times.remove(player.player);
        assertEquals(1,player.resets);
        times.resetAll(id->{fail("Quit must remove state");return null;});
    }

    @Test
    void newListenerStateAfterRestartDoesNotAssumeClientAlreadyHasDaylight(){
        FakePlayer player=player(0,0);
        refresh(player);
        times.resetAll(id->player.player);
        times=new RegionPlayerListener.SpawnTimes();
        refresh(player);
        assertEquals(2,player.days);
        assertEquals(1,player.resets);
        assertEquals(18000L,world.time);
    }

    @Test
    void removalOrReassignmentOfSpawnRestoresWorldTimeWithoutPlayerMovement(){
        FakePlayer player=player(0,0);
        refresh(player);
        spawn=null;
        refresh(player);
        assertEquals(18000L,player.visibleTime());
        spawn=region(world,-10,10,-10,10);
        refresh(player);
        spawn=region(world,100,110,100,110);
        refresh(player);
        assertEquals(2,player.days);
        assertEquals(2,player.resets);
    }

    @Test
    void missingSpawnWorldOrLocationDoesNotCountAsInside(){
        assertFalse(RegionPlayerListener.insideSpawn(null,new Location(world.world,0,70,0)));
        assertFalse(RegionPlayerListener.insideSpawn(spawn,null));
        assertFalse(RegionPlayerListener.insideSpawn(spawn,new Location(null,0,70,0)));
        assertFalse(RegionPlayerListener.insideSpawn(spawn,new Location(new FakeWorld().world,0,70,0)));
    }

    @Test
    void shutdownContinuesResettingOtherPlayersWhenOneApiCallFails(){
        FakePlayer failing=player(0,0),healthy=player(1,1);
        refresh(failing);
        refresh(healthy);
        times.invalidate(failing.player);
        failing.failReset=true;
        Map<UUID,Player> online=Map.of(failing.id,failing.player,healthy.id,healthy.player);
        assertThrows(IllegalStateException.class,()->times.resetAll(online::get));
        assertEquals(1,failing.resets);
        assertEquals(1,healthy.resets);
        assertNull(healthy.personal);
        times.resetAll(id->{fail("Failed cleanup must not retain players");return null;});
    }

    @Test
    void disconnectedPlayerMissingFromLookupIsForgottenOnShutdown(){
        FakePlayer player=player(0,0);
        refresh(player);
        times.invalidate(player.player);
        times.resetAll(id->null);
        times.resetAll(id->{fail("Missing player must not remain tracked");return null;});
        assertEquals(0,player.resets);
    }

    @Test
    void unsuccessfulApiUpdateIsNotCachedAndIsRetried(){
        FakePlayer player=player(0,0);
        player.failDay=true;
        times.invalidate(player.player);
        assertThrows(IllegalStateException.class,()->refresh(player));
        player.failDay=false;
        refresh(player);
        refresh(player);
        assertEquals(2,player.days); // one failure, one successful application
        assertEquals(6000L,player.visibleTime());
    }

    @Test
    void fortyInsideFortyOutsideAndTwoExitsNeverChangeWorldTime(){
        List<FakePlayer> players=new ArrayList<>();
        for(int i=0;i<80;i++){
            FakePlayer player=player(i<40?0:100,0);
            players.add(player);
            refresh(player);
        }
        for(int i=0;i<2;i++){
            players.get(i).move(world,11,250,0);
            refresh(players.get(i));
        }
        assertEquals(38L,players.stream().filter(p->p.visibleTime()==6000).count());
        assertEquals(42L,players.stream().filter(p->p.visibleTime()==18000).count());
        for(FakePlayer player:players)refresh(player);
        assertEquals(40,players.stream().mapToInt(p->p.days).sum());
        assertEquals(42,players.stream().mapToInt(p->p.resets).sum());
        assertEquals(18000L,world.time);
    }

    @Test
    void originalApplyHelperStillSuppressesUnchangedStatus(){
        FakePlayer player=player(0,0);
        Map<UUID,Boolean> states=new HashMap<>();
        RegionPlayerListener.applySpawnTime(player.player,true,states);
        RegionPlayerListener.applySpawnTime(player.player,true,states);
        RegionPlayerListener.applySpawnTime(player.player,false,states);
        RegionPlayerListener.applySpawnTime(player.player,false,states);
        assertEquals(1,player.days);
        assertEquals(1,player.resets);
    }

    private FakePlayer player(double x,double z){return new FakePlayer(world,UUID.randomUUID(),x,70,z);}
    private void refresh(FakePlayer player){
        times.update(player.player,RegionPlayerListener.insideSpawn(spawn,player.player.getLocation()));
    }
    private boolean inside(FakeWorld world,double x,double y,double z){
        return RegionPlayerListener.insideSpawn(spawn,new Location(world.world,x,y,z));
    }
    private static Region region(FakeWorld world,int minX,int maxX,int minZ,int maxZ){
        return new Region("spawn",world.id,minX,maxX,minZ,maxZ,null,null,Map.of(),null);
    }

    private static final class FakeWorld {
        final UUID id=UUID.randomUUID();
        long time=18000;
        final World world=(World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},
                (proxy,method,args)->switch(method.getName()){
                    case "getUID"->id;
                    case "getTime"->time;
                    case "setTime","setFullTime"->throw new AssertionError("World time must never be changed");
                    case "equals"->proxy==args[0];
                    case "hashCode"->System.identityHashCode(proxy);
                    case "toString"->"TestWorld["+id+"]";
                    default->throw new UnsupportedOperationException(method.getName());
                });
    }

    private static final class FakePlayer {
        final UUID id;
        final Player player;
        FakeWorld world;
        Location at;
        Long personal;
        boolean relative,failDay,failReset;
        int days,resets;

        FakePlayer(FakeWorld world,UUID id,double x,double y,double z){
            this.id=id;
            move(world,x,y,z);
            player=(Player)Proxy.newProxyInstance(Player.class.getClassLoader(),new Class<?>[]{Player.class},
                    (proxy,method,args)->{
                        return switch(method.getName()){
                            case "getUniqueId"->this.id;
                            case "getLocation"->at.clone();
                            case "setPlayerTime"->{
                                days++;
                                if(failDay)throw new IllegalStateException("Failed personal time update");
                                personal=(Long)args[0];relative=(Boolean)args[1];yield null;
                            }
                            case "resetPlayerTime"->{
                                resets++;
                                if(failReset)throw new IllegalStateException("Failed personal time reset");
                                personal=null;yield null;
                            }
                            case "equals"->proxy==args[0];
                            case "hashCode"->System.identityHashCode(proxy);
                            case "toString"->"TestPlayer["+this.id+"]";
                            default->throw new UnsupportedOperationException(method.getName());
                        };
                    });
        }
        void move(FakeWorld world,double x,double y,double z){
            this.world=world;
            at=new Location(world.world,x,y,z);
        }
        long visibleTime(){return personal==null?world.time:personal;}
    }
}
