package pl.lokos.core.cosmetics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.cosmetics.CosmeticCatalog.Cosmetic;

/**
 * Efekty kosmetyczne: aury (chmurki z deszczem lub śniegiem, wirujące przedmioty), efekty zabicia i wejścia.
 * Wszystko jest czysto wizualne. Cząsteczki widzą gracze w promieniu 40 bloków (właściciel tylko przy włączonym
 * widoku własnych kosmetyków), a wirujące przedmioty to ItemDisplay jako pasażer gracza, bez zapisu na dysku.
 */
final class CosmeticEffects {
    private static final double RANGE_SQ=40.0*40.0;
    private final JavaPlugin plugin;
    private final Predicate<Player> selfView;
    private final Map<UUID,Aura> auras=new HashMap<>();
    private final Map<UUID,Long> lastKill=new HashMap<>();

    private record Orbit(Material item,int count,double radius,double speed,double height,float scale,Particle trail){}
    private static final class Aura {
        final Cosmetic cosmetic;
        final List<ItemDisplay> displays=new ArrayList<>();
        Aura(Cosmetic cosmetic){this.cosmetic=cosmetic;}
    }
    private static Orbit orbit(String id){
        return switch(id){
            case "aura_orbit_diamonds"->new Orbit(Material.DIAMOND,3,.9,.16,-.75,.38f,Particle.END_ROD);
            case "aura_orbit_stars"->new Orbit(Material.NETHER_STAR,4,.95,.13,-.7,.34f,Particle.END_ROD);
            case "aura_orbit_flames"->new Orbit(Material.BLAZE_POWDER,4,.9,.2,-.8,.4f,Particle.FLAME);
            case "aura_orbit_books"->new Orbit(Material.ENCHANTED_BOOK,3,1.0,.1,-.7,.4f,Particle.ENCHANT);
            default->null;
        };
    }

    CosmeticEffects(JavaPlugin plugin,Predicate<Player> selfView){
        this.plugin=plugin;
        this.selfView=selfView;
    }

    // ---- aury ----
    /** Ustawia (albo zdejmuje, gdy {@code aura}==null) aurę gracza. */
    void sync(Player p,Cosmetic aura){
        remove(p.getUniqueId());
        if(aura==null||!p.isOnline())return;
        Aura state=new Aura(aura);
        Orbit orbit=orbit(aura.id());
        if(orbit!=null)for(int i=0;i<orbit.count();i++){
            Location origin=p.getLocation();origin.setYaw(0f);origin.setPitch(0f);
            ItemDisplay d=p.getWorld().spawn(origin,ItemDisplay.class,e->{
                e.setPersistent(false);
                e.setItemStack(new ItemStack(orbit.item()));
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                e.setViewRange(0.6f);
                e.setBillboard(Display.Billboard.FIXED);
                e.setInterpolationDelay(0);
                e.setInterpolationDuration(2);
            });
            if(!selfView.test(p))p.hideEntity(plugin,d);
            p.addPassenger(d);
            state.displays.add(d);
        }
        auras.put(p.getUniqueId(),state);
    }
    void remove(UUID id){
        Aura old=auras.remove(id);
        if(old!=null)for(ItemDisplay d:old.displays)if(d.isValid())d.remove();
    }
    void close(){
        for(UUID id:new ArrayList<>(auras.keySet()))remove(id);
    }
    void tick(long tick,Predicate<Player> hidden){
        if(auras.isEmpty())return;
        for(var entry:new ArrayList<>(auras.entrySet())){
            Player p=Bukkit.getPlayer(entry.getKey());
            if(p==null||!p.isOnline()){remove(entry.getKey());continue;}
            Aura aura=entry.getValue();
            boolean off=hidden.test(p)||p.isDead()||p.isInWater()||p.isInLava()||p.isGliding()||p.isSwimming()||p.isSleeping();
            for(ItemDisplay d:aura.displays)if(d.isValid())d.setViewRange(off?0f:0.6f);
            if(off)continue;
            String id=aura.cosmetic.id();
            Orbit orbit=orbit(id);
            if(orbit!=null){
                if(tick%2==0)spin(p,aura,orbit,tick);
                continue;
            }
            if(tick%2!=0)continue;
            Location head=p.getLocation().add(0,2.55,0);
            switch(id){
                case "aura_rain_cloud"->{
                    emit(p,Particle.CLOUD,head,3,.32,.04,.32,0,null);
                    emit(p,Particle.FALLING_WATER,head.clone().add(0,-.15,0),4,.3,0,.3,0,null);
                    if(tick%8==0)emit(p,Particle.SPLASH,p.getLocation().add(0,.1,0),3,.35,0,.35,0,null);
                }
                case "aura_snow_cloud"->{
                    emit(p,Particle.CLOUD,head,3,.32,.04,.32,0,null);
                    emit(p,Particle.SNOWFLAKE,head.clone().add(0,-.2,0),4,.38,0,.38,0,null);
                }
                case "aura_storm_cloud"->{
                    emit(p,Particle.LARGE_SMOKE,head,2,.34,.04,.34,0,null);
                    emit(p,Particle.CLOUD,head,2,.3,.03,.3,0,null);
                    emit(p,Particle.FALLING_WATER,head.clone().add(0,-.15,0),3,.3,0,.3,0,null);
                    if(tick%50==0)emit(p,Particle.ELECTRIC_SPARK,head,10,.4,.15,.4,.12,null);
                }
                default->{}
            }
        }
    }
    private void spin(Player p,Aura aura,Orbit orbit,long tick){
        double base=tick*orbit.speed();
        int n=aura.displays.size();
        for(int i=0;i<n;i++){
            ItemDisplay d=aura.displays.get(i);
            if(!d.isValid())continue;
            double angle=base+i*(Math.PI*2/n);
            float bob=(float)(Math.sin(base*1.3+i)*.07);
            Vector3f move=new Vector3f((float)(Math.cos(angle)*orbit.radius()),(float)orbit.height()+bob,(float)(Math.sin(angle)*orbit.radius()));
            Quaternionf turn=new Quaternionf().rotateY((float)(angle*2));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTransformation(new Transformation(move,turn,new Vector3f(orbit.scale(),orbit.scale(),orbit.scale()),new Quaternionf()));
        }
        if(tick%6==0&&!aura.displays.isEmpty()){
            double angle=base;
            Location at=p.getLocation().add(Math.cos(angle)*orbit.radius(),1.05,Math.sin(angle)*orbit.radius());
            emit(p,orbit.trail(),at,1,.05,.05,.05,0.005,null);
        }
    }

    /** Wysyła cząsteczki graczom z promienia 40 bloków; właściciel widzi je tylko przy włączonym widoku własnych kosmetyków. */
    private void emit(Player owner,Particle particle,Location at,int count,double dx,double dy,double dz,double speed,Object data){
        World world=at.getWorld();
        if(world==null)return;
        boolean self=selfView.test(owner);
        for(Player viewer:world.getPlayers()){
            if(viewer==owner&&!self)continue;
            if(viewer.getLocation().distanceSquared(at)>RANGE_SQ)continue;
            viewer.spawnParticle(particle,at,count,dx,dy,dz,speed,data);
        }
    }
    private static void everyone(Location at,Particle particle,int count,double dx,double dy,double dz,double speed,Object data){
        World world=at.getWorld();
        if(world!=null)world.spawnParticle(particle,at,count,dx,dy,dz,speed,data);
    }

    // ---- zabicie ----
    void kill(Cosmetic fx,Player killer,Location at){
        long now=System.currentTimeMillis();
        Long last=lastKill.get(killer.getUniqueId());
        if(last!=null&&now-last<1000L)return;
        lastKill.put(killer.getUniqueId(),now);
        World world=at.getWorld();
        if(world==null)return;
        Location mid=at.clone().add(0,1,0);
        switch(fx.id()){
            case "kill_lightning"->{
                world.strikeLightningEffect(at);
                everyone(mid,Particle.ELECTRIC_SPARK,30,.4,.7,.4,.25,null);
            }
            case "kill_souls"->{
                everyone(mid,Particle.SOUL,28,.35,.6,.35,.06,null);
                everyone(mid,Particle.SOUL_FIRE_FLAME,14,.3,.5,.3,.04,null);
                world.playSound(mid,Sound.PARTICLE_SOUL_ESCAPE,1f,.9f);
            }
            case "kill_fireworks"->{
                everyone(mid,Particle.FIREWORK,45,.35,.5,.35,.18,null);
                everyone(mid,Particle.END_ROD,18,.3,.4,.3,.12,null);
                world.playSound(mid,Sound.ENTITY_FIREWORK_ROCKET_BLAST,.8f,1.1f);
                world.playSound(mid,Sound.ENTITY_FIREWORK_ROCKET_TWINKLE,.7f,1.2f);
            }
            case "kill_coins"->{
                everyone(mid,Particle.ITEM,34,.3,.5,.3,.22,new ItemStack(Material.GOLD_NUGGET));
                everyone(mid,Particle.WAX_OFF,10,.3,.5,.3,.3,null);
                world.playSound(mid,Sound.ENTITY_EXPERIENCE_ORB_PICKUP,.9f,1.5f);
                world.playSound(mid,Sound.ITEM_ARMOR_EQUIP_GOLD,.6f,1.4f);
            }
            default->{}
        }
    }

    // ---- wejście ----
    void join(Cosmetic fx,Player p){
        Location base=p.getLocation().clone();
        World world=base.getWorld();
        if(world==null)return;
        switch(fx.id()){
            case "join_lightning"->{
                world.strikeLightningEffect(base);
                everyone(base.clone().add(0,1,0),Particle.ELECTRIC_SPARK,40,.5,.9,.5,.3,null);
            }
            case "join_fireworks"->{
                for(int i=0;i<3;i++){
                    final int burst=i;
                    Bukkit.getScheduler().runTaskLater(plugin,()->{
                        Location at=base.clone().add(0,1.6+burst*.7,0);
                        everyone(at,Particle.FIREWORK,50,.5,.5,.5,.2,null);
                        world.playSound(at,Sound.ENTITY_FIREWORK_ROCKET_BLAST,.8f,.9f+burst*.15f);
                        world.playSound(at,Sound.ENTITY_FIREWORK_ROCKET_TWINKLE,.7f,1.1f);
                    },burst*7L);
                }
            }
            case "join_portal","join_stars"->new BukkitRunnable(){
                int t=0;
                final boolean portal=fx.id().equals("join_portal");
                @Override public void run(){
                    if(!p.isOnline()||t>=36){cancel();return;}
                    for(int arm=0;arm<2;arm++){
                        double angle=t*.45+arm*Math.PI;
                        double radius=portal?1.1-t*.02:.9;
                        Location at=base.clone().add(Math.cos(angle)*radius,t*.065,Math.sin(angle)*radius);
                        everyone(at,portal?Particle.PORTAL:Particle.END_ROD,portal?6:1,.05,.05,.05,portal?.4:0.0,null);
                    }
                    if(t==0)world.playSound(base,portal?Sound.ENTITY_ENDERMAN_TELEPORT:Sound.BLOCK_AMETHYST_BLOCK_CHIME,.9f,portal?.8f:1.3f);
                    if(t==34)everyone(base.clone().add(0,2.3,0),portal?Particle.REVERSE_PORTAL:Particle.END_ROD,24,.3,.3,.3,portal?.2:.1,null);
                    t++;
                }
            }.runTaskTimer(plugin,0L,1L);
            default->{}
        }
    }
}
