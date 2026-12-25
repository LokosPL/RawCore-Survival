package pl.lokos.core.crates;

import java.time.Duration;
import java.util.Set;
import java.util.Map;
import java.util.HashSet;
import java.util.HashMap;
import java.util.ArrayDeque;
import pl.lokos.core.manager.TeleportTitles;
import pl.lokos.core.manager.ActionBarBridge;
import pl.lokos.core.helpers.ChatCard;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.Listener;
import org.bukkit.event.EventPriority;
import org.bukkit.event.EventHandler;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Entity;
import org.bukkit.Tag;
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
 * /skrzynia rozdanie: a ten-minute micro event. Keys fall from the sky onto the open ground of the spawn, the last minute
 * is a downpour and the best collectors are named at the end. The keys on the ground are only displays; whoever touches
 * or clicks one gets a real key through the same durable inbox as every giveaway, so it cannot be picked up twice.
 */
public final class KeyRain implements Listener,AutoCloseable {
    static final int SECONDS=600,EVERY_SECONDS=15,STORM_SECONDS=60,STORM_EVERY_SECONDS=5,LIFE_SECONDS=90,MAX_ON_GROUND=14,RADIUS=70;
    /** Chance of a special key in one roll out of {@link #ROLLS}: about one rain in four has any, and never more than one. */
    static final int SPECIAL=6,ROLLS=1000;
    /** Free blocks a key needs above it: a room has a ceiling lower than this, a square does not. */
    static final int OPEN_SKY=9;
    private static final double FALL_HEIGHT=14;
    private static final int FALL_STEPS=8,WALK_NODES=3000,WALK_LIMIT=150_000;
    private static final class Drop {
        final ItemDisplay display;final Interaction touch;final CrateType type;final Location at;final long until;int fall=FALL_STEPS;
        Drop(ItemDisplay display,Interaction touch,CrateType type,Location at,long until){this.display=display;this.touch=touch;this.type=type;this.at=at;this.until=until;}
        void remove(){display.remove();touch.remove();}
    }
    private record Spot(int x,int y,int z){}
    private final JavaPlugin plugin;
    private final CrateManager crates;
    private final RegionManager regions;
    private final BossBarHub bars;
    private final Predicate<Player> allowed;
    private final List<Drop> drops=new ArrayList<>();
    private final Map<UUID,Integer> collected=new HashMap<>();
    private final Map<UUID,String> names=new HashMap<>();
    /** Places a player can really walk to from the start point of the spawn, found once per event in small portions. */
    private final List<Spot> reachable=new ArrayList<>();
    private final Set<Spot> visited=new HashSet<>();
    private final ArrayDeque<Spot> frontier=new ArrayDeque<>();
    private BukkitTask task;
    private BossBar bar;
    private long endsAt,nextDrop;
    private int taken,step,lastSecond;
    private boolean storm,specialFell;

    public KeyRain(JavaPlugin plugin,CrateManager crates,RegionManager regions,BossBarHub bars,Predicate<Player> allowed){
        this.plugin=plugin;this.crates=crates;this.regions=regions;this.bars=bars;this.allowed=allowed;
        Bukkit.getPluginManager().registerEvents(this,plugin);
    }
    static CrateType pick(int roll,boolean specialFell){return roll<SPECIAL&&!specialFell?CrateType.SPECJALNA:CrateType.ZWYKLA;}
    static int drops(){return (SECONDS-STORM_SECONDS)/EVERY_SECONDS+STORM_SECONDS/STORM_EVERY_SECONDS;}
    private static String heading(boolean storm){return pl.lokos.core.helpers.TextWave.gradient(storm?"ULEWA KLUCZY":"DESZCZ KLUCZY",0xFFD06E,0xFFF0A9,true);}
    static String clock(long seconds){return seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;}
    public boolean running(){return task!=null;}

    public void start(CommandSender sender){
        if(running()){Messages.info(sender,"Rozdanie już trwa. Zakończysz je przez /skrzynia rozdanie stop.");return;}
        if(!crates.giveawayFree()){Messages.error(sender,"Trwa inne rozdanie kluczy. Sprawdź /skrzynia status.");return;}
        Location centre=centre();
        if(centre==null){Messages.error(sender,"Najpierw ustaw główny region spawnu i jego punkt startu.");return;}
        endsAt=System.currentTimeMillis()+SECONDS*1000L;nextDrop=System.currentTimeMillis()+3000L;taken=0;step=0;lastSecond=-1;storm=false;specialFell=false;
        collected.clear();names.clear();reachable.clear();visited.clear();frontier.clear();
        for(int y=centre.getBlockY()+1;y>=centre.getBlockY()-2;y--)enqueue(new Spot(centre.getBlockX(),y,centre.getBlockZ()));
        bar=BossBar.bossBar(Colors.color(heading(false)),1f,BossBar.Color.YELLOW,BossBar.Overlay.NOTCHED_10);
        bars.setGlobal(BossBarHub.Slot.GIVEAWAY,bar,null);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,4L);
        title("DESZCZ KLUCZY","&#FFFFFFKlucze spadają na spawn przez &#89E5B010 minut",4000);
        for(Player player:audience()){
            player.sendMessage(ChatCard.titled("Deszcz kluczy").icon(player,"[prezent]")
                    .line("Na spawn spadają klucze "+ChatCard.VALUE+"zwykłe"+ChatCard.TEXT+". Klucz &#FF727Fspecjalny"+ChatCard.TEXT+" trafia się bardzo rzadko.")
                    .line("Podejdź do klucza albo go kliknij. Od razu trafi do ekwipunku.")
                    .line("W ostatniej minucie spada ich znacznie więcej!")
                    .command("/spawn").build());
        }
        for(Player player:audience())pl.lokos.core.gui.CoreSounds.play(player,pl.lokos.core.gui.CoreSounds.KEYS_START,1f,1f);
        Messages.success(sender,"Rozdanie rozpoczęte. Potrwa 10 minut.");
    }
    public void stop(CommandSender sender){
        if(!running()){Messages.info(sender,"Rozdanie teraz nie trwa.");return;}
        finish(true);Messages.success(sender,"Rozdanie zakończone.");
    }
    private List<Player> audience(){return Bukkit.getOnlinePlayers().stream().filter(allowed).map(Player.class::cast).toList();}
    private void everyone(Sound sound,float volume,float pitch,long delay){
        Bukkit.getScheduler().runTaskLater(plugin,()->{for(Player player:audience())player.playSound(player.getLocation(),sound,volume,pitch);},delay);
    }
    private void title(String heading,String subtitle,long millis){title(audience(),heading,subtitle,millis);}
    private static void title(List<Player> viewers,String heading,String subtitle,long millis){
        var title=Title.title(Colors.color(TeleportTitles.heading(heading)),Colors.color(subtitle),
                Title.Times.times(Duration.ofMillis(300),Duration.ofMillis(millis),Duration.ofMillis(500)));
        for(Player player:viewers)player.showTitle(title);
    }
    private void finish(boolean announce){
        if(task!=null)task.cancel();
        task=null;drops.forEach(Drop::remove);drops.clear();
        reachable.clear();visited.clear();frontier.clear();
        bars.setGlobal(BossBarHub.Slot.GIVEAWAY,null,null);bar=null;
        if(!announce)return;
        var best=ranking(collected);
        for(Player player:audience()){
            var card=ChatCard.titled("Koniec deszczu kluczy").icon(player,"[puchar]")
                    .line("Zebrane klucze: "+ChatCard.VALUE+taken);
            for(int i=0;i<best.size();i++)card.step(i+1,ChatCard.VALUE+names.getOrDefault(best.get(i),"Gracz")+ChatCard.TEXT+" • "+keys(collected.get(best.get(i))));
            int mine=collected.getOrDefault(player.getUniqueId(),0);
            card.line(mine==0?"Tym razem bez klucza. Powodzenia następnym razem!":"Twój wynik: &#89E5B0"+keys(mine));
            player.sendMessage(card.build());
            if(mine>0)pl.lokos.core.gui.CoreSounds.play(player,pl.lokos.core.gui.CoreSounds.KEYS_GIVEN,1f,1f);
        }
        everyone(Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST,.6f,1f,0L);
        everyone(Sound.ENTITY_FIREWORK_ROCKET_TWINKLE,.6f,1.1f,8L);
    }
    private static String keys(int count){return count+" "+CrateManager.keys(count);}
    static List<UUID> ranking(Map<UUID,Integer> collected){
        return collected.entrySet().stream().sorted(Map.Entry.<UUID,Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(3).map(Map.Entry::getKey).toList();
    }
    private void tick(){
        long now=System.currentTimeMillis();
        if(now>=endsAt){finish(true);return;}
        walk();
        long left=(endsAt-now+999)/1000;
        if(!storm&&left<=STORM_SECONDS){
            storm=true;nextDrop=now;
            bar.color(BossBar.Color.PINK);
            title("ULEWA KLUCZY","&#FFFFFFOstatnia minuta! Klucze spadają co &#89E5B0"+STORM_EVERY_SECONDS+" sekundy",2500);
            everyone(Sound.ITEM_GOAT_HORN_SOUND_0,.5f,1.1f,0L);
        }
        if(left<=5&&left!=lastSecond)for(Player player:audience())pl.lokos.core.gui.CoreSounds.play(player,pl.lokos.core.gui.CoreSounds.KEYS_TICK,1f,1f+(5-left)*.09f);
        lastSecond=(int)left;
        if(step++%5==0){
            bar.name(Colors.color(heading(storm)+" &r&#8FA0B5• &#FFFFFFna ziemi: &#89E5B0&l"+drops.size()+" &r&#8FA0B5• &#FFFFFFkoniec za &#FFE47A&l"+clock(left)+" &r&#8FA0B5| &#9CF2FF/spawn"));
            bar.progress(Math.clamp(left/(float)SECONDS,0f,1f));
        }
        if(now>=nextDrop&&drops.size()<MAX_ON_GROUND){nextDrop=now+(storm?STORM_EVERY_SECONDS:EVERY_SECONDS)*1000L;spawn(now);}
        for(Drop drop:List.copyOf(drops)){
            if(!drops.contains(drop))continue;
            if(now>=drop.until||!drop.display.isValid()){
                drops.remove(drop);drop.remove();
                drop.at.getWorld().spawnParticle(Particle.SMOKE,drop.at.clone().add(0,.6,0),8,.2,.2,.2,.01);
                drop.at.getWorld().playSound(drop.at,Sound.BLOCK_FIRE_EXTINGUISH,.3f,1.6f);
                continue;
            }
            if(drop.fall>0){fall(drop);continue;}
            Player finder=drop.at.getWorld().getNearbyPlayers(drop.at,1.8,2.4).stream().filter(this::collects).findFirst().orElse(null);
            if(finder!=null){award(finder,drop);continue;}
            if(step%4==0){
                boolean special=drop.type==CrateType.SPECJALNA;
                Location above=drop.at.clone().add(0,.7,0);
                drop.at.getWorld().spawnParticle(special?Particle.TRIAL_SPAWNER_DETECTION:Particle.WAX_ON,above,2,.25,.3,.25,.01);
                // A thin beam shows a special key from far away.
                if(special&&step%8==0)for(int y=1;y<=8;y++)drop.at.getWorld().spawnParticle(Particle.END_ROD,drop.at.clone().add(0,y*.8,0),1,0,0,0,0);
                turn(drop.display,step*.12f);
            }
        }
    }
    /** The key glides down from the sky and rings when it lands. */
    private void fall(Drop drop){
        drop.fall--;
        double height=.75+FALL_HEIGHT*drop.fall/FALL_STEPS;
        Location next=drop.at.clone().add(0,height,0);
        drop.display.teleport(next);
        World world=drop.at.getWorld();
        world.spawnParticle(Particle.FIREWORK,next,3,.1,.3,.1,.01);
        if(drop.fall%2==0)world.playSound(drop.at,Sound.BLOCK_AMETHYST_BLOCK_CHIME,.8f,.7f+.1f*(FALL_STEPS-drop.fall));
        if(drop.fall>0)return;
        boolean special=drop.type==CrateType.SPECJALNA;
        world.spawnParticle(Particle.HAPPY_VILLAGER,drop.at.clone().add(0,.3,0),10,.5,.1,.5,0);
        world.playSound(drop.at,special?Sound.BLOCK_BEACON_POWER_SELECT:Sound.BLOCK_AMETHYST_CLUSTER_PLACE,1.2f,special?1.4f:1.1f);
        if(special)title(nearSpawn(),"KLUCZ SPECJALNY","&#FFFFFFSpadł na spawn! &#FFE47ASzukaj świetlnego słupa.",3500);
    }
    private List<Player> nearSpawn(){
        Location centre=centre();
        return centre==null?List.of():audience().stream().filter(p->p.getWorld()==centre.getWorld()&&p.getLocation().distanceSquared(centre)<=150*150).toList();
    }
    private boolean collects(Player player){return !player.isDead()&&player.getGameMode()!=GameMode.SPECTATOR&&allowed.test(player);}
    private void award(Player player,Drop drop){
        if(!drops.remove(drop))return;
        drop.remove();
        UUID id=player.getUniqueId();taken++;names.put(id,player.getName());
        int mine=collected.merge(id,1,Integer::sum);
        boolean special=drop.type==CrateType.SPECJALNA;
        World world=drop.at.getWorld();Location middle=drop.at.clone().add(0,.8,0);
        if(special){
            world.spawnParticle(Particle.TOTEM_OF_UNDYING,middle,30,.4,.5,.4,.25);
            world.playSound(middle,Sound.UI_TOAST_CHALLENGE_COMPLETE,.8f,1.3f);
            title(nearSpawn(),"KLUCZ SPECJALNY","&#FFE47A"+player.getName()+" &#E8EEF6znalazł &#FF727FKlucz Specjalny&#E8EEF6!",3500);
            for(Player other:nearSpawn())if(other!=player)other.playSound(other.getLocation(),Sound.UI_TOAST_CHALLENGE_COMPLETE,.5f,1.3f);
        }else{
            world.spawnParticle(Particle.HAPPY_VILLAGER,middle,12,.4,.4,.4,0);
            // Every next key of one player sounds a little higher.
            player.playSound(player.getLocation(),Sound.ENTITY_EXPERIENCE_ORB_PICKUP,.9f,Math.min(2f,.8f+mine*.1f));
        }
        ActionBarBridge.send(player,"&#FFE47A⚿ &#89E5B0&l+1 "+drop.type.title()+" &r&#8FA0B5• &#FFFFFFmasz już &#FFE47A"+keys(mine),"key-rain");
        crates.queueAdminKeys(id,drop.type,1).whenComplete((done,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(error!=null){
                    plugin.getLogger().log(Level.WARNING,"Rozdanie: nie zapisano klucza "+drop.type.id()+" dla "+id,error);
                    if(player.isOnline())Messages.error(player,"Nie udało się zapisać klucza. Zgłoś to przez /helpop.");
                }else if(player.isOnline())crates.deliverKey(player,drop.type); // straight to the inventory; without room it waits in /odbierz
            });
        });
    }
    private Drop touched(Entity entity){
        if(!running()||!(entity instanceof Interaction))return null;
        for(Drop drop:drops)if(drop.touch.equals(entity))return drop.fall>0?null:drop;
        return null;
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void click(PlayerInteractEntityEvent event){
        Drop drop=touched(event.getRightClicked());
        if(drop==null)return;
        event.setCancelled(true);
        if(collects(event.getPlayer()))award(event.getPlayer(),drop);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void hit(EntityDamageByEntityEvent event){
        Drop drop=touched(event.getEntity());
        if(drop==null)return;
        event.setCancelled(true);
        if(event.getDamager() instanceof Player player&&collects(player))award(player,drop);
    }
    private Location centre(){var spawn=regions.mainSpawn();return spawn==null?null:regions.spawnOf(spawn);}
    private void spawn(long now){
        Location at=place();
        if(at==null)return;
        CrateType type=pick(ThreadLocalRandom.current().nextInt(ROLLS),specialFell);specialFell|=type==CrateType.SPECJALNA;
        boolean special=type==CrateType.SPECJALNA;
        ItemDisplay display=at.getWorld().spawn(at.clone().add(0,.75+FALL_HEIGHT,0),ItemDisplay.class,d->{
            d.setPersistent(false);d.setItemStack(crates.previewKey(type));d.setBillboard(Display.Billboard.FIXED);
            d.setGlowing(true);d.setGlowColorOverride(special?Color.fromRGB(0xFF727F):Color.fromRGB(0xFFE47A));
            d.setBrightness(new Display.Brightness(15,15));d.setViewRange(1.5f);d.setTeleportDuration(4);
        });
        Interaction touch=at.getWorld().spawn(at,Interaction.class,i->{i.setPersistent(false);i.setInteractionWidth(1.4f);i.setInteractionHeight(1.8f);i.setResponsive(true);});
        turn(display,0);
        drops.add(new Drop(display,touch,type,at,now+LIFE_SECONDS*1000L));
    }
    private static void turn(ItemDisplay display,float angle){
        display.setInterpolationDelay(0);display.setInterpolationDuration(16);
        display.setTransformation(new Transformation(new Vector3f(),new Quaternionf().rotateY(angle),new Vector3f(.9f),new Quaternionf()));
    }

    // ---- where a key may fall --------------------------------------------------------------------------------------

    private static boolean free(Block block){
        Material type=block.getType();
        return !block.isLiquid()&&(block.isPassable()||Tag.DOORS.isTagged(type)||Tag.FENCE_GATES.isTagged(type)||Tag.WOOL_CARPETS.isTagged(type))
                &&type!=Material.FIRE&&type!=Material.SOUL_FIRE;
    }
    private static boolean floor(Block block){
        Material type=block.getType();
        return block.isSolid()&&!Tag.FENCES.isTagged(type)&&!Tag.WALLS.isTagged(type)&&!Tag.FENCE_GATES.isTagged(type)&&!Tag.DOORS.isTagged(type);
    }
    private void enqueue(Spot spot){if(visited.size()<WALK_LIMIT&&visited.add(spot))frontier.add(spot);}
    /** Walks outwards from the start point like a player: one block up, three down. Roofs and closed rooms stay out. */
    private void walk(){
        Location centre=centre();
        if(centre==null||frontier.isEmpty())return;
        World world=centre.getWorld();
        for(int i=0;i<WALK_NODES&&!frontier.isEmpty();i++){
            Spot at=frontier.remove();
            if(!world.isChunkLoaded(at.x()>>4,at.z()>>4)||at.y()<=world.getMinHeight()||at.y()>=world.getMaxHeight()-2)continue;
            Block feet=world.getBlockAt(at.x(),at.y(),at.z());
            if(!free(feet)||!free(feet.getRelative(BlockFace.UP))||!floor(feet.getRelative(BlockFace.DOWN)))continue;
            reachable.add(at);
            for(int[] side:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
                int x=at.x()+side[0],z=at.z()+side[1];
                if(Math.abs(x-centre.getBlockX())>RADIUS||Math.abs(z-centre.getBlockZ())>RADIUS)continue;
                for(int dy=1;dy>=-3;dy--)enqueue(new Spot(x,at.y()+dy,z));
            }
        }
    }
    private static boolean outside(Block feet){
        for(int up=0;up<OPEN_SKY;up++)if(!feet.getRelative(0,up,0).isPassable())return false;
        return true;
    }
    /** Open ground of the spawn itself (not of a shop, arena or AFK zone inside it) that a player can walk to. */
    private Location place(){
        var spawn=regions.mainSpawn();Location centre=centre();
        if(spawn==null||centre==null||reachable.isEmpty())return null;
        World world=centre.getWorld();var random=ThreadLocalRandom.current();
        for(int attempt=0;attempt<200;attempt++){
            Spot spot=reachable.get(random.nextInt(reachable.size()));
            if(spot.x()<spawn.minX()+2||spot.x()>spawn.maxX()-2||spot.z()<spawn.minZ()+2||spot.z()>spawn.maxZ()-2
                    ||!world.isChunkLoaded(spot.x()>>4,spot.z()>>4))continue;
            Block feet=world.getBlockAt(spot.x(),spot.y(),spot.z()),ground=feet.getRelative(BlockFace.DOWN);
            if(!floor(ground)||ground.getType()==Material.MAGMA_BLOCK||!outside(feet))continue;
            Location at=new Location(world,spot.x()+.5,spot.y(),spot.z()+.5);var region=regions.at(at);
            if(region==null||!region.name().equals(spawn.name())||drops.stream().anyMatch(d->d.at.distanceSquared(at)<36))continue;
            return at;
        }
        return null;
    }
    @Override public void close(){if(running())finish(false);}
}
