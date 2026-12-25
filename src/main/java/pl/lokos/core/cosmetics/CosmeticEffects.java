package pl.lokos.core.cosmetics;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import pl.lokos.core.cosmetics.CosmeticCatalog.Cosmetic;

/**
 * Efekty jednorazowe: przy zabiciu i przy wejściu na serwer. Są krótkie i celowo lekkie (kilkanaście cząsteczek,
 * bez encji i bez pracy w każdym ticku), a efekt zabicia ma przerwę, żeby farmienie mobów nie zalewało klientów
 * cząsteczkami. Pioruna przy zabiciu nie ma: serwer ma już własny.
 */
final class CosmeticEffects {
    private static final long KILL_PAUSE_MS=2_000L;
    private final JavaPlugin plugin;
    private final Map<UUID,Long> lastKill=new HashMap<>();

    CosmeticEffects(JavaPlugin plugin){
        this.plugin=plugin;
    }

    /** {@code only}: a preview shows the effect to one player; null is everybody around. */
    private static void show(Player only,Location at,Particle particle,int count,double dx,double dy,double dz,double speed,Object data){
        World world=at.getWorld();
        if(world==null)return;
        if(only!=null)only.spawnParticle(particle,at,count,dx,dy,dz,speed,data);
        else world.spawnParticle(particle,at,count,dx,dy,dz,speed,data);
    }
    private static void sound(Player only,Location at,Sound sound,float volume,float pitch){
        if(only!=null)only.playSound(at,sound,volume,pitch);
        else if(at.getWorld()!=null)at.getWorld().playSound(at,sound,volume,pitch);
    }

    void forget(UUID id){
        lastKill.remove(id);
    }

    // ---- zabicie ----
    void kill(Cosmetic fx,Player killer,Location at){
        long now=System.currentTimeMillis();
        Long last=lastKill.get(killer.getUniqueId());
        if(last!=null&&now-last<KILL_PAUSE_MS)return;
        lastKill.put(killer.getUniqueId(),now);
        kill(fx,at,null);
    }
    void kill(Cosmetic fx,Location at,Player only){
        World world=at.getWorld();
        if(world==null)return;
        Location mid=at.clone().add(0,1,0);
        switch(fx.id()){
            case "kill_souls"->{
                show(only,mid,Particle.SOUL,12,.35,.6,.35,.05,null);
                show(only,mid,Particle.SOUL_FIRE_FLAME,6,.3,.5,.3,.03,null);
                sound(only,mid,Sound.PARTICLE_SOUL_ESCAPE,1f,.9f);
            }
            case "kill_fireworks"->{
                show(only,mid,Particle.FIREWORK,20,.35,.5,.35,.15,null);
                show(only,mid,Particle.END_ROD,8,.3,.4,.3,.1,null);
                sound(only,mid,Sound.ENTITY_FIREWORK_ROCKET_BLAST,.8f,1.1f);
            }
            case "kill_coins"->{
                show(only,mid,Particle.ITEM,14,.3,.5,.3,.2,new ItemStack(Material.GOLD_NUGGET));
                show(only,mid,Particle.WAX_OFF,4,.3,.5,.3,.3,null);
                sound(only,mid,Sound.ENTITY_EXPERIENCE_ORB_PICKUP,.9f,1.5f);
            }
            default->{}
        }
    }

    // ---- wejście ----
    void join(Cosmetic fx,Player p){join(fx,p.getLocation().clone(),p::isOnline,null);}
    void join(Cosmetic fx,Location base,java.util.function.BooleanSupplier alive,Player only){
        World world=base.getWorld();
        if(world==null)return;
        switch(fx.id()){
            case "join_lightning"->{
                if(only==null)world.strikeLightningEffect(base);
                show(only,base.clone().add(0,1,0),Particle.ELECTRIC_SPARK,16,.5,.9,.5,.25,null);
            }
            case "join_fireworks"->{
                for(int i=0;i<2;i++){
                    final int burst=i;
                    Bukkit.getScheduler().runTaskLater(plugin,()->{
                        Location at=base.clone().add(0,1.6+burst*.7,0);
                        show(only,at,Particle.FIREWORK,24,.5,.5,.5,.16,null);
                        sound(only,at,Sound.ENTITY_FIREWORK_ROCKET_BLAST,.8f,.9f+burst*.15f);
                    },burst*8L);
                }
            }
            case "join_portal","join_stars"->new BukkitRunnable(){
                int t=0;
                final boolean portal=fx.id().equals("join_portal");
                @Override public void run(){
                    if(!alive.getAsBoolean()||t>=18){cancel();return;}
                    for(int arm=0;arm<2;arm++){
                        double angle=t*.9+arm*Math.PI;
                        double radius=portal?1.1-t*.04:.9;
                        Location at=base.clone().add(Math.cos(angle)*radius,t*.13,Math.sin(angle)*radius);
                        show(only,at,portal?Particle.PORTAL:Particle.END_ROD,portal?4:1,.05,.05,.05,portal?.4:0.0,null);
                    }
                    if(t==0)sound(only,base,portal?Sound.ENTITY_ENDERMAN_TELEPORT:Sound.BLOCK_AMETHYST_BLOCK_CHIME,.9f,portal?.8f:1.3f);
                    if(t==17)show(only,base.clone().add(0,2.3,0),portal?Particle.REVERSE_PORTAL:Particle.END_ROD,12,.3,.3,.3,portal?.2:.1,null);
                    t++;
                }
            }.runTaskTimer(plugin,0L,2L);
            default->{}
        }
    }
}
