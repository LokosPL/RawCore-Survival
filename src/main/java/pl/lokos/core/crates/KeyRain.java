package pl.lokos.core.crates;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.logging.Level;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.BossBarHub;
import pl.lokos.core.manager.RegionManager;

/**
 * /skrzynia rozdanie: for ten minutes ordinary and special keys appear in random places of the spawn. The keys on the
 * ground are only displays; whoever walks into one gets a real key through the same durable inbox as every giveaway
 * (/odbierz), so a key can neither be picked up twice nor fall into a hopper.
 */
public final class KeyRain implements AutoCloseable {
    static final int SECONDS=600,EVERY_SECONDS=10,LIFE_SECONDS=90,MAX_ON_GROUND=14,SPECIAL_PERCENT=15,RADIUS=70;
    private record Drop(ItemDisplay display,CrateType type,Location at,long until){}
    private final JavaPlugin plugin;
    private final CrateManager crates;
    private final RegionManager regions;
    private final BossBarHub bars;
    private final Predicate<Player> allowed;
    private final List<Drop> drops=new ArrayList<>();
    private BukkitTask task;
    private BossBar bar;
    private long endsAt,nextDrop;
    private int spawned,taken,step;

    public KeyRain(JavaPlugin plugin,CrateManager crates,RegionManager regions,BossBarHub bars,Predicate<Player> allowed){
        this.plugin=plugin;this.crates=crates;this.regions=regions;this.bars=bars;this.allowed=allowed;
    }
    static CrateType pick(int roll){return roll<SPECIAL_PERCENT?CrateType.SPECJALNA:CrateType.ZWYKLA;}
    private static String heading(){return pl.lokos.core.helpers.TextWave.gradient("🔑 DESZCZ KLUCZY NA SPAWNIE",0xFFD06E,0xFFF0A9,true);}
    static String clock(long seconds){return seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;}
    public boolean running(){return task!=null;}

    public void start(CommandSender sender){
        if(running()){Messages.info(sender,"Rozdanie już trwa. Zakończysz je przez /skrzynia rozdanie stop.");return;}
        if(!crates.giveawayFree()){Messages.error(sender,"Trwa inne rozdanie kluczy. Sprawdź /skrzynia status.");return;}
        if(centre()==null){Messages.error(sender,"Najpierw ustaw główny region spawnu i jego punkt startu.");return;}
        endsAt=System.currentTimeMillis()+SECONDS*1000L;nextDrop=0;spawned=0;taken=0;step=0;
        bar=BossBar.bossBar(Colors.color(heading()),1f,BossBar.Color.YELLOW,BossBar.Overlay.NOTCHED_10);
        bars.setGlobal(BossBarHub.Slot.GIVEAWAY,bar,null);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,4L);
        var title=Title.title(Colors.color("&#FFE47A&lDESZCZ KLUCZY"),Colors.color("&#E8EEF6Szukaj kluczy na spawnie przez 10 minut!"),
                Title.Times.times(Duration.ofMillis(300),Duration.ofSeconds(4),Duration.ofMillis(500)));
        for(Player player:Bukkit.getOnlinePlayers()){
            if(!allowed.test(player))continue;
            player.showTitle(title);
            player.sendMessage(Colors.color("&#FFE47ADeszcz kluczy! &#E8EEF6Przez 10 minut na spawnie pojawiają się klucze zwykłe i specjalne. Wpisz &#70D6E8/spawn&#E8EEF6 i podejdź do klucza, aby go zabrać."));
            player.playSound(player.getLocation(),Sound.UI_TOAST_CHALLENGE_COMPLETE,.6f,1.2f);
        }
        Messages.success(sender,"Rozdanie rozpoczęte. Potrwa 10 minut.");
    }
    public void stop(CommandSender sender){
        if(!running()){Messages.info(sender,"Rozdanie teraz nie trwa.");return;}
        finish(true);Messages.success(sender,"Rozdanie zakończone.");
    }
    private void finish(boolean announce){
        if(task!=null)task.cancel();
        task=null;drops.forEach(drop->drop.display().remove());drops.clear();
        bars.setGlobal(BossBarHub.Slot.GIVEAWAY,null,null);bar=null;
        if(announce)for(Player player:Bukkit.getOnlinePlayers())
            if(allowed.test(player))player.sendMessage(Colors.color("&#FFE47ADeszcz kluczy dobiegł końca. &#E8EEF6Zebrane klucze: &#FFE47A"+taken+"&#E8EEF6. Odbierzesz je przez &#70D6E8/odbierz&#E8EEF6."));
    }
    private void tick(){
        long now=System.currentTimeMillis();
        if(now>=endsAt){finish(true);return;}
        long left=(endsAt-now+999)/1000;
        if(step++%5==0){
            bar.name(Colors.color(heading()+" &r&#BBC8D7• &#FFFFFFleży teraz: &#89E5B0&l"+drops.size()+" &r&#BBC8D7• &#FFFFFFkoniec za &#FFE47A&l"+clock(left)));
            bar.progress(Math.clamp(left/(float)SECONDS,0f,1f));
        }
        if(now>=nextDrop&&drops.size()<MAX_ON_GROUND){nextDrop=now+EVERY_SECONDS*1000L;spawn(now);}
        for(var it=drops.iterator();it.hasNext();){
            Drop drop=it.next();
            if(now>=drop.until()||!drop.display().isValid()){drop.display().remove();it.remove();continue;}
            Player finder=drop.at().getWorld().getNearbyPlayers(drop.at(),1.4).stream()
                    .filter(p->!p.isDead()&&p.getGameMode()==GameMode.SURVIVAL&&allowed.test(p)).findFirst().orElse(null);
            if(finder!=null){it.remove();drop.display().remove();award(finder,drop);continue;}
            if(step%4==0){
                drop.at().getWorld().spawnParticle(drop.type()==CrateType.SPECJALNA?Particle.TRIAL_SPAWNER_DETECTION:Particle.END_ROD,drop.at().clone().add(0,.7,0),2,.2,.3,.2,.01);
                turn(drop.display(),step*.12f);
            }
        }
    }
    private void award(Player player,Drop drop){
        UUID id=player.getUniqueId();taken++;
        drop.at().getWorld().spawnParticle(Particle.HAPPY_VILLAGER,drop.at().clone().add(0,.8,0),12,.4,.4,.4,0);
        player.playSound(player.getLocation(),Sound.ENTITY_PLAYER_LEVELUP,.6f,1.6f);
        crates.queueAdminKeys(id,drop.type(),1).whenComplete((done,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(error!=null){
                    plugin.getLogger().log(Level.WARNING,"Rozdanie: nie zapisano klucza "+drop.type().id()+" dla "+id,error);
                    if(player.isOnline())Messages.error(player,"Nie udało się zapisać klucza. Zgłoś to przez /helpop.");
                }else if(player.isOnline())Messages.success(player,"Masz klucz: "+drop.type().title()+". Czeka w /odbierz.");
            });
        });
    }
    private Location centre(){var spawn=regions.mainSpawn();return spawn==null?null:regions.spawnOf(spawn);}
    private void spawn(long now){
        Location at=place();
        if(at==null)return;
        CrateType type=pick(ThreadLocalRandom.current().nextInt(100));
        ItemDisplay display=at.getWorld().spawn(at.clone().add(0,.75,0),ItemDisplay.class,d->{
            d.setPersistent(false);d.setItemStack(crates.previewKey(type));d.setBillboard(Display.Billboard.FIXED);
            d.setGlowing(true);d.setGlowColorOverride(type==CrateType.SPECJALNA?Color.fromRGB(0xFF727F):Color.fromRGB(0xFFE47A));
            d.setBrightness(new Display.Brightness(15,15));d.setViewRange(1.5f);
        });
        drops.add(new Drop(display,type,at,Math.min(endsAt,now+LIFE_SECONDS*1000L)));spawned++;
        at.getWorld().playSound(at,Sound.BLOCK_AMETHYST_BLOCK_CHIME,1.2f,1.3f);
    }
    private static void turn(ItemDisplay display,float angle){
        display.setInterpolationDelay(0);display.setInterpolationDuration(16);
        display.setTransformation(new Transformation(new Vector3f(),new Quaternionf().rotateY(angle),new Vector3f(.9f),new Quaternionf()));
    }
    /** A free spot of the spawn itself (not of a shop, arena or AFK zone inside it), on ground people can walk to. */
    private Location place(){
        var spawn=regions.mainSpawn();Location centre=centre();
        if(spawn==null||centre==null)return null;
        World world=centre.getWorld();var random=ThreadLocalRandom.current();
        int minX=Math.max(spawn.minX()+2,centre.getBlockX()-RADIUS),maxX=Math.min(spawn.maxX()-2,centre.getBlockX()+RADIUS);
        int minZ=Math.max(spawn.minZ()+2,centre.getBlockZ()-RADIUS),maxZ=Math.min(spawn.maxZ()-2,centre.getBlockZ()+RADIUS);
        if(minX>maxX||minZ>maxZ)return null;
        for(int attempt=0;attempt<60;attempt++){
            int x=random.nextInt(minX,maxX+1),z=random.nextInt(minZ,maxZ+1),reach=attempt<40?4:9;
            if(!world.isChunkLoaded(x>>4,z>>4))continue;
            for(int offset=0;offset<=reach*2;offset++){
                int y=centre.getBlockY()+(offset%2==0?offset/2:-(offset+1)/2);
                Block feet=world.getBlockAt(x,y,z),ground=feet.getRelative(BlockFace.DOWN);
                if(!ground.isSolid()||!ground.getType().isOccluding()||!feet.isPassable()||feet.isLiquid()
                        ||!feet.getRelative(BlockFace.UP).isPassable()||feet.getRelative(BlockFace.UP).isLiquid()
                        ||feet.getType()==Material.FIRE||ground.getType()==Material.MAGMA_BLOCK)continue;
                Location at=new Location(world,x+.5,y,z+.5);var region=regions.at(at);
                if(region==null||!region.name().equals(spawn.name())||drops.stream().anyMatch(d->d.at().distanceSquared(at)<36))break;
                return at;
            }
        }
        return null;
    }
    @Override public void close(){if(running())finish(false);}
}
