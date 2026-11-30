package pl.lokos.core.anticheat.packet;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Packet-side physics and evidence regressions without Bukkit or Minecraft. */
class PacketFlyCheckTest {
    private PacketPlayerData ready(int ping,boolean logOnly){
        PacketPlayerData data=new PacketPlayerData();
        data.pendingPing=141;
        data.world=world(1,0,ping,20,false,false,logOnly);
        data.acknowledge(141);
        return data;
    }
    private PacketPlayerData.WorldFrame world(long tick,long grace,int ping,double tps,
                                               boolean support,boolean exempt,boolean logOnly){
        return new PacketPlayerData.WorldFrame(tick,grace,ping,tps,false,exempt,
                support,false,0,false,true,0,64,0,true,logOnly);
    }
    private int sample(PacketPlayerData data,long tick,int ping,double tps,double y,
                       boolean supported,boolean exempt,boolean logOnly){
        data.world=world(tick,0,ping,tps,supported,exempt,logOnly);
        data.move(0,y,0,0,0,true,false,supported);
        return data.finishTick(PacketAcSettings.defaults(1000));
    }

    @Test void vanillaFreeFallWithPing200NeverFlags(){
        var data=ready(200,false);double y=120,dy=0;
        for(int t=1;t<=80;t++){
            if(t%70==0){data.pendingPing=141+t;data.acknowledge(141+t);}
            dy=(dy-.08)*.98;y+=dy;
            int result=sample(data,t,200,20,y,false,false,false);
            assertEquals(0,result,"Vanilla fall at client tick "+t);
        }
        assertEquals(0,data.fly.vl());
    }
    @Test void sparsePositionPacketsNeverBecomeArtificialGravityDeviations(){
        var data=ready(200,false);
        double y=100,dy=0;
        // CLIENT_TICK_END arrives every client tick, position only every
        // second tick. The accumulated delta must not be predicted as 1 tick.
        for(int t=1;t<=100;t++){
            if(t%70==0){data.pendingPing=t+800;data.acknowledge(t+800);}
            data.world=world(t,0,200,20,false,false,false);
            dy=(dy-.08)*.98;
            y+=dy;
            if(t%2==0)data.move(0,y,0,0,0,true,false,false);
            int result=data.finishTick(PacketAcSettings.defaults(1000));
            assertEquals(0,result,"Sparse legitimate motion at tick "+t);
        }
    }
    @Test void sustainedJetpackAscentTriggersMitigationAndEvidence(){
        var data=ready(85,false);double y=90;int mitigations=0,alerts=0;
        for(int tick=1;tick<=50;tick++){
            y+=.12;
            int flags=sample(data,tick,85,20,y,false,false,false);
            if((flags&PacketFlyCheck.MITIGATE)!=0)mitigations++;
            if((flags&PacketFlyCheck.ALERT)!=0)alerts++;
        }
        assertTrue(data.fly.vl()>=10);
        assertTrue(mitigations>0);assertTrue(alerts>0);
    }
    @Test void stationaryAirHoverEventuallyMitigatesAndAlerts(){
        var data=ready(65,false);
        int alerts=0,mitigations=0;
        for(int t=1;t<=45;t++){
            int result=sample(data,t,65,20,90,false,false,false);
            if((result&PacketFlyCheck.ALERT)!=0)alerts++;
            if((result&PacketFlyCheck.MITIGATE)!=0)mitigations++;
        }
        assertTrue(data.fly.vl()>25);
        assertTrue(alerts>=1);
        assertTrue(mitigations>=1);
        assertTrue(data.evidenceJson().contains("\"samples\""));
        assertEquals(40,data.evidenceJson().split("\"tick\"").length-1);
        assertTrue(data.evidenceJson().contains("\"dx\""));
        assertTrue(data.evidenceJson().contains("\"dz\""));
    }
    @Test void firstWeekIsStrictlyAlertOnly(){
        var data=ready(65,true);
        int alerts=0;
        for(int t=1;t<=100;t++){
            if(t%60==0){data.pendingPing=t;data.acknowledge(t);}
            int result=sample(data,t,65,20,90,false,false,true);
            if((result&PacketFlyCheck.ALERT)!=0)alerts++;
            assertEquals(0,result&(PacketFlyCheck.MITIGATE|PacketFlyCheck.BAN_CANDIDATE));
        }
        assertTrue(alerts>0);
    }
    @Test void flyWithRtt500AccumulatesVlAndTriggersManualReview(){
        var data=ready(500,false);
        int alerts=0,mitigations=0;
        for(int t=1;t<=80;t++){
            if(t%60==0){data.pendingPing=t+1400;data.acknowledge(t+1400);}
            int result=sample(data,t,500,20,90,false,false,false);
            if((result&PacketFlyCheck.ALERT)!=0)alerts++;
            if((result&PacketFlyCheck.MITIGATE)!=0)mitigations++;
        }
        assertTrue(data.fly.highPingViolationCount()>=20);
        assertTrue(data.fly.vl()>=25,"RTT 500 ms must not grant immunity");
        assertTrue(alerts>0,"High RTT violations require manual review alert");
        assertTrue(mitigations>0);
    }
    @Test void legalRtt500FallWithJitterDoesNotAccumulateVlOrBan(){
        var data=ready(500,false);
        double y=120,dy=0;
        for(int t=1;t<=660;t++){
            if(t%60==0){data.pendingPing=2000+t;data.acknowledge(2000+t);}
            // 0.05 b/tick residual is below the bounded RTT tolerance.
            dy=(dy-.08)*.98 + (t%2==0?.05:-.05);
            y+=dy;
            int result=sample(data,t,500,20,y,false,false,false);
            assertEquals(0,result&PacketFlyCheck.BAN_CANDIDATE,
                    "Legal 500ms motion cannot be autobanned");
        }
        assertEquals(0,data.fly.vl(),.0001);
    }
    @Test void fortyTickJoinGraceAndUnsupportedPhysicsExempt(){
        var data=ready(50,false);
        for(int t=1;t<=40;t++){
            data.world=world(t,40,50,20,false,false,false);
            data.move(0,90,0,0,0,true,false,false);
            assertEquals(0,data.finishTick(PacketAcSettings.defaults(1000)));
        }
        for(int t=41;t<=100;t++){
            if(t%60==0){data.pendingPing=t;data.acknowledge(t);}
            assertEquals(0,sample(data,t,50,20,90,false,true,false));
        }
        assertEquals(0,data.fly.vl());
    }
    @Test void groundedCleanTicksDecayAtConfiguredRatePerSecond(){
        var data=ready(50,false);
        for(int t=1;t<=15;t++)sample(data,t,50,20,90,false,false,false);
        double vl=data.fly.vl();
        assertTrue(vl>0);
        for(int t=16;t<=20;t++)
            sample(data,t,50,20,90,true,false,false);
        assertEquals(Math.max(0,vl-5*.25/20),data.fly.vl(),.0001);
    }
    @Test void fullyDecayedViolationMustEarnTwoNewWindows(){
        var data=ready(60,false);
        for(int t=1;t<=23;t++)sample(data,t,60,20,90,false,false,false);
        assertTrue(data.fly.vl()>0);
        for(int t=24;t<=1800;t++){
            if(t%70==0){data.pendingPing=1000+t;data.acknowledge(1000+t);}
            sample(data,t,60,20,90,true,false,false);
        }
        assertEquals(0,data.fly.vl());
        boolean premature=false;
        for(int t=1801;t<1901;t++){
            if(t%70==0){data.pendingPing=1000+t;data.acknowledge(1000+t);}
            int result=sample(data,t,60,20,90,false,false,false);
            if((result&PacketFlyCheck.BAN_CANDIDATE)!=0)premature=true;
        }
        assertFalse(premature,"Old window must not authorize a fresh ban");
    }
    @Test void fullThirtySecondsMustPassBeforeFlySanctionCandidate(){
        var data=ready(50,false);
        boolean banned=false;
        for(int t=1;t<=660;t++){
            if(t%70==0){data.pendingPing=200+t;data.acknowledge(200+t);}
            int result=sample(data,t,50,20,90,false,false,false);
            if((result&PacketFlyCheck.BAN_CANDIDATE)!=0){
                assertTrue(t>=600);
                banned=true;
            }
        }
        assertTrue(banned);
    }

    @Test void infrequentHoverViolationsAccumulateInsteadOfDecayingPerTick(){
        var data=ready(65,false);
        double y=90;
        for(int t=1;t<=105;t++){
            if(t%60==0){data.pendingPing=2000+t;data.acknowledge(2000+t);}
            if(t%7==0)y+=.2; // One clean tick per seven tick cycle.
            sample(data,t,65,20,y,false,false,false);
        }
        assertTrue(data.fly.vl()>5,
                "Rare violations must outpace FLY.vl_decay=0.25 VL/s");
    }
    @Test void normalJumpJumpBoostAndStepUpDoNotFlagOnTakeoff(){
        for(int level=0;level<=3;level++){
            var data=ready(50,false);
            data.world=new PacketPlayerData.WorldFrame(1,0,50,20,false,false,
                    true,false,level,false,true,0,64,0,true,false);
            data.move(0,64,0,0,0,true,false,true);
            assertEquals(0,data.finishTick(PacketAcSettings.defaults(1000)));
            double y=64+.42+.1*level;
            data.world=new PacketPlayerData.WorldFrame(2,0,50,20,false,false,
                    false,false,level,false,true,0,64,0,true,false);
            data.move(0,y,0,0,0,true,false,false);
            assertEquals(0,data.finishTick(PacketAcSettings.defaults(1000)));
            assertEquals(0,data.fly.deviationStreak());
            double dy=(.42+.1*level-.08)*.98;
            y+=dy;
            data.world=new PacketPlayerData.WorldFrame(3,0,50,20,false,false,
                    false,false,level,false,true,0,64,0,true,false);
            data.move(0,y,0,0,0,true,false,false);
            assertEquals(0,data.finishTick(PacketAcSettings.defaults(1000)));
        }
        var step=ready(50,false);
        sample(step,1,50,20,64,true,false,false);
        assertEquals(0,sample(step,2,50,20,64.6,false,false,false));
        assertEquals(0,step.fly.deviationStreak());
        var edge=ready(50,false);
        sample(edge,1,50,20,64,true,false,false);
        assertEquals(0,sample(edge,2,50,20,64,false,false,false));
        assertEquals(0,sample(edge,3,50,20,64-.0784,false,false,false));
    }
    @Test void zeroPositionPacketTickIsRecordedAndHoverStreakResetsOnMotion(){
        var data=ready(50,false);
        sample(data,1,50,20,64,true,false,false);
        data.world=world(2,0,50,20,false,false,false);
        data.finishTick(PacketAcSettings.defaults(1000));
        String evidence=data.evidenceJson();
        assertTrue(evidence.contains("\"positionPacket\":false"));
        assertTrue(evidence.contains("\"dy\":0.0"));
        for(int t=3;t<=6;t++)sample(data,t,50,20,64,false,false,false);
        assertTrue(data.fly.hoverStreak()>0);
        sample(data,7,50,20,64.2,false,false,false);
        assertEquals(0,data.fly.hoverStreak());
        // An upward anomaly can begin deviationStreak, but a clean gravity
        // continuation must immediately reset it.
        sample(data,8,50,20,64.2+(.2-.08)*.98,false,false,false);
        assertEquals(0,data.fly.deviationStreak());
    }
    @Test void setbackCooldownIsReadFromSettings(){
        var data=ready(50,false);
        int setbacks=0;
        for(int t=1;t<=90;t++){
            if(t%70==0){data.pendingPing=3000+t;data.acknowledge(3000+t);}
            int flags=sample(data,t,50,20,90,false,false,false);
            if((flags&PacketFlyCheck.MITIGATE)!=0)setbacks++;
        }
        // First at VL=5, then at least 40 client ticks between them.
        assertTrue(setbacks>=2);
        assertTrue(setbacks<=3);
    }
    @Test void automaticBansNeedAnExplicitSqlOptIn(){
        // Corrections always run; automatic bans stay off until GLOBAL.enforcement_enabled is set in SQL.
        var defaults=PacketAcSettings.defaults(1000L);
        assertFalse(defaults.enforcementEnabled());
        var values=PacketAcSettings.defaultValues(1000L);
        assertEquals("false",values.get("GLOBAL.enforcement_enabled"));
    }
    @Test void settingsExposeVlDecayAndSetbackCooldown(){
        var defaults=PacketAcSettings.defaults(1000);
        assertEquals(.25,defaults.vlDecay());
        assertEquals(40,defaults.setbackCooldownTicks());
        var values=PacketAcSettings.defaultValues(1000);
        assertEquals("0.25",values.get("FLY.vl_decay"));
        assertEquals("40",values.get("FLY.setback_cooldown_ticks"));
        values.put("FLY.vl_decay","0.5");
        values.put("FLY.setback_cooldown_ticks","60");
        var fromSql=PacketAcSettings.parse(values,1000);
        assertEquals(.5,fromSql.vlDecay());
        assertEquals(60,fromSql.setbackCooldownTicks());
    }
    @Test void velocityGraceRequiresAnAcknowledgedMatchingPong(){
        var data=ready(60,false);
        data.pendingVelocityPing=9001;
        data.world=world(10,0,60,20,false,false,false);
        data.acknowledge(9002);
        assertEquals(0,data.velocityConfirmedAtTick);
        data.acknowledge(9001);
        assertEquals(10,data.velocityConfirmedAtTick);
        assertEquals(0,data.pendingVelocityPing);
    }

}
