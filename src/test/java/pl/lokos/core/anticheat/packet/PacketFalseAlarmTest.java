package pl.lokos.core.anticheat.packet;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

/** Honest play that used to look like cheating, and the cheats that must still be found next to it. */
class PacketFalseAlarmTest {
    private static final long MS=1_000_000L;
    private static PacketPlayerData.WorldFrame frame(long tick,int ping){
        return new PacketPlayerData.WorldFrame(tick,0,ping,20,false,false,false,false,0,false,false,0,64,0,true,false);
    }
    private static PacketPlayerData.WorldFrame fight(long tick,int ping,boolean using,List<PacketPlayerData.TargetBox> targets){
        return new PacketPlayerData.WorldFrame(tick,0,ping,20,false,false,false,false,0,false,false,0,64,0,true,false,
                PacketPlayerData.MotionFrame.UNREADY,new PacketPlayerData.CombatFrame(true,0,65.62,0,3,false,using,false,targets));
    }
    @Test void slowClicksAreNotAMachine(){
        var c=new PacketAutoClickerCheck();var cfg=PacketAcSettings.motionDefaults("AUTOCLICKER");var r=new Random(1);long now=0;
        for(int i=0;i<600;i++){now+=(450+r.nextInt(120))*MS;assertEquals(0,c.click(frame(i*10+1,40),cfg,PacketAcSettings.autoClickDefaults(),now,true));}
        assertEquals(0,c.vl());
    }
    @Test void perfectlyEvenFastClicksStillAre(){
        var c=new PacketAutoClickerCheck();var cfg=PacketAcSettings.motionDefaults("AUTOCLICKER");
        for(int i=0;i<200;i++)c.click(frame(i*2+1,40),cfg,PacketAcSettings.autoClickDefaults(),i*80*MS,true);
        assertTrue(c.vl()>=10);
    }
    @Test void twoHitsOfALateConnectionAreNotKillAura(){
        var c=new PacketKillAuraCheck();var cfg=PacketAcSettings.motionDefaults("KILLAURA");
        for(int i=0;i<60;i++){
            c.attack(fight(i*5+1,120,false,List.of()),cfg,100,true,i*5,false);
            c.attack(fight(i*5+1,120,false,List.of()),cfg,101,true,i*5+2,false); // same server tick, two client ticks
            assertFalse(c.duplicateAttack());
        }
        assertEquals(0,c.vl());
        c.attack(fight(400,40,false,List.of()),cfg,100,true,900,false);
        c.attack(fight(400,40,false,List.of()),cfg,101,true,900,false);
        assertTrue(c.duplicateAttack());
    }
    @Test void hitRightAfterLoweringTheShieldIsHonest(){
        var c=new PacketKillAuraCheck();var cfg=PacketAcSettings.motionDefaults("KILLAURA");
        for(int i=0;i<40;i++)c.attack(fight(i*12+1,60,true,List.of()),cfg,100,true,i*12,false);
        assertEquals(0,c.vl());
        for(int i=0;i<40;i++)c.attack(fight(i*12+601,60,true,List.of()),cfg,100,true,i*12+600,true);
        assertTrue(c.vl()>=10);
    }
    @Test void aimIsJudgedWithTheCameraThatFollowsTheHit(){
        var cfg=PacketAcSettings.motionDefaults("HITBOX");var c=new PacketHitboxCheck();
        for(int t=1;t<=60;t++){
            var target=List.of(new PacketPlayerData.TargetBox(42,t,-.3,64,2.7,.3,65.8,3.3));
            assertEquals(0,c.attack(fight(t,60,false,target),cfg,42,25,0,true)); // still turning
            assertEquals(0,c.resolve(cfg,0,0)); // on target in the very next packet
        }
        assertEquals(0,c.vl());
        for(int t=61;t<=90;t++){
            var target=List.of(new PacketPlayerData.TargetBox(42,t,-.3,64,2.7,.3,65.8,3.3));
            c.attack(fight(t,60,false,target),cfg,42,90,0,true);c.resolve(cfg,90,0);
        }
        assertTrue(c.vl()>=10);
    }
    @Test void aChasedPlayerIsHitWhereThePlayerSawHim(){
        var cfg=PacketAcSettings.motionDefaults("REACH");var c=new PacketReachCheck();
        assertEquals(5,PacketReachCheck.rewindTicks(0));assertEquals(9,PacketReachCheck.rewindTicks(200));assertEquals(14,PacketReachCheck.rewindTicks(5000));
        for(int t=20;t<=80;t++){
            var past=new java.util.ArrayList<PacketPlayerData.TargetBox>();
            for(int age=0;age<=9;age++){double z=4.8-.28*age;past.add(new PacketPlayerData.TargetBox(42,t-age,-.3,64,z,.3,65.8,z+.6));}
            assertEquals(0,c.attack(fight(t,200,false,past),cfg,42,true));
        }
        assertEquals(0,c.vl());
    }
    @Test void highPingTakesKnockbackLaterButStillTakesIt(){
        var cfg=PacketAcSettings.motionDefaults("ANTIKB");var lim=PacketAcSettings.knockbackDefaults();
        var honest=new PacketAntiKnockbackCheck();var cheat=new PacketAntiKnockbackCheck();
        for(int h=1;h<=30;h++){
            int base=h*30;honest.impulse(base,.4,.3,0);cheat.impulse(base,.4,.3,0);
            for(int t=1;t<=12;t++){
                long pong=t>=6?base+6:0; // 250 ms there and back
                var f=frame(base+t,250);
                assertEquals(0,honest.tick(f,cfg,lim,t>=5?.4*Math.pow(.6,t-5):0,t>=5?.3:0,0,true,true,pong,true));
                cheat.tick(f,cfg,lim,0,0,0,false,false,pong,true); // stands still and sends nothing
            }
        }
        assertEquals(0,honest.vl());assertTrue(cheat.vl()>=10);
    }
    @Test void frozenConnectionIsNotAFasterClock(){
        var cfg=PacketAcSettings.timerDefaults();
        for(int seconds:new int[]{2,3,5,8}){
            var c=new PacketTimerCheck();long now=1_000*MS,pong=now;
            for(int t=0;t<200;t++){now+=50*MS;if(t%20==0)pong=now;assertEquals(0,c.tickAt(frame(t+1,40),cfg,true,now,pong));}
            now+=seconds*1000L*MS; // nothing arrives, then everything at once
            boolean synced=seconds<=5;
            for(int i=0;i<seconds*20;i++){
                now+=MS/10;
                if(i%20==5){pong=now;synced=true;}
                assertEquals(0,c.tickAt(frame(201+seconds*20L,40),cfg,synced,now,pong),seconds+" s, packet "+i);
            }
            assertEquals(0,c.vl());
        }
    }
    @Test void oneBurstIsSettledAndATenPercentFasterClockIsFound(){
        var cfg=PacketAcSettings.timerDefaults();var c=new PacketTimerCheck();long now=1_000*MS;int alerts=0;
        for(int t=0;t<1200;t++){now+=45_400_000L;if((c.tickAt(frame(1+now/(50*MS),40),cfg,true,now,now)&PacketTimerCheck.ALERT)!=0)alerts++;}
        assertTrue(alerts>0);
        var late=new PacketTimerCheck();now=1_000*MS;
        late.tickAt(frame(1,40),cfg,true,now,now);
        for(int i=0;i<30;i++)late.tickAt(frame(2,40),cfg,true,now,now);
        for(int t=0;t<400;t++){now+=50*MS;late.tickAt(frame(3+t,40),cfg,true,now,now);}
        assertTrue(late.balanceMs()<=cfg.balanceThresholdMs());
        assertEquals(0,late.tickAt(frame(500,40),cfg,true,now+50*MS,now));
    }
    @Test void shiftDoubleClickMovesEveryStackAtOnce(){
        var cfg=PacketAcSettings.motionDefaults("CHESTSTEALER");var lim=PacketAcSettings.chestDefaults();
        long open=1_000*MS;var c=new PacketChestStealerCheck();int tick=1;long now=open+400*MS;
        for(int round=0;round<30;round++){
            now+=600*MS;c.click(chest(tick++,open),cfg,lim,now,3,true,true);
            now+=150*MS;c.click(chest(tick++,open),cfg,lim,now,3,true,true);
            now+=70*MS;
            for(int slot=0;slot<27;slot++){now+=MS/20;assertEquals(0,c.click(chest(tick,open),cfg,lim,now,slot,true,true));assertFalse(c.blocked());}
            tick+=12;
        }
        assertEquals(0,c.vl());
        var thief=new PacketChestStealerCheck();
        for(int chests=0;chests<12;chests++){
            long opened=open+chests*5_000*MS;
            for(int slot=0;slot<27;slot++)thief.click(chest(chests*100+1,opened),cfg,lim,opened+150*MS+slot*MS/20,slot,true,true);
        }
        assertTrue(thief.vl()>=5);
    }
    private static PacketPlayerData.WorldFrame chest(long tick,long opened){
        return new PacketPlayerData.WorldFrame(tick,0,50,20,false,false,true,false,0,false,false,0,64,0,true,false)
                .withInventory(new PacketPlayerData.InventoryFrame(true,opened,true));
    }
    @Test void aJumpAtTheEndDoesNotSlowTheWholeBlock(){
        var cfg=PacketAcSettings.motionDefaults("FASTBREAK");var c=new PacketFastBreakCheck();
        var ground=new PacketPlayerData.MiningFrame(true,1,2,3,.05,false,true,4.5);
        var air=new PacketPlayerData.MiningFrame(true,1,2,3,.01,false,true,4.5);
        for(int i=0;i<10;i++){
            int at=100+i*60;
            c.dig(frame(at,40).withMining(ground),cfg,0,1,2,3,true);
            for(int t=0;t<20;t++)c.sample(ground);
            assertEquals(0,c.dig(frame(at+20,40).withMining(air),cfg,1,1,2,3,true));
            assertFalse(c.denied(1,2,3));
        }
        assertEquals(0,c.vl());
    }
    @Test void jumpBoostNextToAWallIsNotSpider(){
        assertEquals(1.25,PacketSpiderCheck.jumpHeight(0),.01);
        assertTrue(PacketSpiderCheck.jumpHeight(2)>2.4&&PacketSpiderCheck.jumpHeight(2)<2.6);
    }
}
