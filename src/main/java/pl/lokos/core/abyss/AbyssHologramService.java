package pl.lokos.core.abyss;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.Colors;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Persistent hologram DEFINITIONS in the existing SQL state documents.
 * Runtime TextDisplays are intentionally nonpersistent and recreated only
 * when their chunk is already loaded. Tick updates TEXT, never respawns.
 */
public final class AbyssHologramService implements Listener,BasicCommand,AutoCloseable {
    public record Position(UUID world,double x,double y,double z) {
        public Position {
            Objects.requireNonNull(world);
            if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)
                    ||Math.abs(x)>30_000_000||Math.abs(z)>30_000_000
                    ||y < -128||y > 4096)
                throw new IllegalArgumentException("Nieprawidłowe położenie hologramu.");
        }
        Location in(World loaded){return new Location(loaded,x,y,z);}
    }
    public record Definitions(Map<String,Position> holograms) {
        public Definitions {
            holograms=Map.copyOf(Objects.requireNonNull(holograms));
        }
        public void validate(){
            if(holograms.size()>64)throw new IllegalArgumentException("Limit 64 hologramów.");
            for(var entry:holograms.entrySet()){
                if(!entry.getKey().matches("[a-f0-9]{8}"))
                    throw new IllegalArgumentException("Niepoprawny identyfikator hologramu.");
                Position p=entry.getValue();
                new Position(p.world(),p.x(),p.y(),p.z());
            }
        }
    }
    private final JavaPlugin plugin;
    private final NetherAdmissionController admission;
    private final StateFile<Definitions> state;
    private final Map<String,TextDisplay> entities=new HashMap<>();
    private boolean closed;
    /** Deterministic ID used when no Otchłania hologram was previously placed. */
    private static final String PRIMARY_ID="0ac411a0";
    private static final int TARGET_RANGE=32;

    public AbyssHologramService(JavaPlugin plugin,Path folder,DatabaseExecutor db,
                                NetherAdmissionController admission) throws IOException {
        this.plugin=Objects.requireNonNull(plugin);
        this.admission=Objects.requireNonNull(admission);
        this.state=new StateFile<>(folder,"AbyssHolograms.json",Definitions.class,
                ()->new Definitions(Map.of()),Definitions::validate,db);
    }
    public CompletableFuture<Void> ready(){return state.ready();}
    /** Reuse the previous location instead of creating another hologram
     * every time the admin repeats /otchlan hologram ustaw.
     * An existing old-style /hologram stworz otchlan is reused too.
     */
    static String primaryId(Map<String,Position> existing){
        if(existing.containsKey(PRIMARY_ID))return PRIMARY_ID;
        return existing.keySet().stream().min(String::compareTo).orElse(PRIMARY_ID);
    }

    /** Place over the block the administrator is looking at. SQL commit is
     * mandatory before changing any TextDisplay in the world.
     */
    public void setAtTarget(Player player){
        if(closed||!state.sqlAuthoritative()){
            Messages.error(player,"Hologram niedostępny: trwa odczyt SQL.");
            return;
        }
        if( !pl.lokos.core.helpers.PlayableWorlds.contains(player.getWorld())){
            Messages.error(player,"Nie można ustawić hologramu w świecie logowania.");
            return;
        }
        Block target=player.getTargetBlockExact(TARGET_RANGE);
        if(target==null){
            Messages.error(player,"Spójrz na blok w zasięgu "+TARGET_RANGE+" bloków.");
            return;
        }
        Location base=target.getLocation().add(0.5,1.95,0.5);
        if(base.getBlockY()>=target.getWorld().getMaxHeight()-1){
            Messages.error(player,"Zbyt blisko górnej granicy świata.");
            return;
        }
        Position position=new Position(target.getWorld().getUID(),
                base.getX(),base.getY(),base.getZ());
        committed(player,state.updateCommitted(previous->{
            Map<String,Position> locations=new LinkedHashMap<>(previous.holograms());
            locations.put(primaryId(locations),position);
            return new Definitions(locations);
        }),"Ustawiono hologram Otchłani nad wskazanym blokiem. "
                +"Godziny i odliczanie aktualizują się automatycznie.");
    }

    private void removeEntity(String id){
        TextDisplay entity=entities.remove(id);
        if(entity!=null&&entity.isValid())entity.remove();
    }
    private Component presentation(){
        var now=java.time.Instant.now();
        var view=admission.view(now);
        return Colors.color(String.join("\n",NetherStatusText.hologramLines(
                view.cause(),view.clock(),view.days(),now)));
    }
    private void ensure(String id,Position position,Component text){
        World world=Bukkit.getWorld(position.world());
        // A matching NAME is never a substitute for a different saved UUID.
        if(world==null|| !pl.lokos.core.helpers.PlayableWorlds.contains(world)
                ||!world.isChunkLoaded(((int)Math.floor(position.x()))>>4,
                        ((int)Math.floor(position.z()))>>4)){
            removeEntity(id);return;
        }
        Location at=position.in(world);
        TextDisplay entity=entities.get(id);
        if(entity==null||!entity.isValid()||entity.getWorld()!=world
                ||entity.getLocation().distanceSquared(at)>0.02){
            removeEntity(id);
            try{
                entity=world.spawn(at,TextDisplay.class,d->{
                    d.setPersistent(false);
                    d.setGravity(false);
                    d.setInvulnerable(true);
                    d.setBillboard(Display.Billboard.CENTER);
                    d.setShadowed(true);
                    d.setSeeThrough(false);
                    d.setDefaultBackground(false);
                    d.setBackgroundColor(org.bukkit.Color.fromARGB(0,0,0,0));
                    d.setLineWidth(245);
                    d.setViewRange(1.4f);
                });
                entities.put(id,entity);
            }catch(RuntimeException failed){
                plugin.getLogger().warning("Nie utworzono hologramu "+id+": "
                        +failed.getClass().getSimpleName());
                return;
            }
        }
        // Component equality ensures no flicker from identical strings.
        if(!text.equals(entity.text()))entity.text(text);
    }
    /** Called by the SAME existing one-second event task. */
    public void tick(){
        if(closed||!state.sqlAuthoritative())return;
        var definitions=state.get().holograms();
        for(String id:new HashSet<>(entities.keySet()))
            if(!definitions.containsKey(id))removeEntity(id);
        if(definitions.isEmpty())return;
        Component text=presentation();
        for(var entry:definitions.entrySet())ensure(entry.getKey(),entry.getValue(),text);
    }
    @EventHandler public void unload(ChunkUnloadEvent event){
        for(var entry:new HashMap<>(entities).entrySet()){
            TextDisplay display=entry.getValue();
            if(!display.isValid()||display.getWorld()==event.getWorld()
                    &&(display.getLocation().getBlockX()>>4)==event.getChunk().getX()
                    &&(display.getLocation().getBlockZ()>>4)==event.getChunk().getZ())
                removeEntity(entry.getKey());
        }
    }
    @EventHandler public void load(ChunkLoadEvent event){
        // Only inspect the 64-or-fewer cached positions; render just this chunk.
        if(closed||!state.sqlAuthoritative())return;
        Component text=null;
        for(var entry:state.get().holograms().entrySet()){
            Position p=entry.getValue();
            if(!p.world().equals(event.getWorld().getUID())
                    ||(((int)Math.floor(p.x()))>>4)!=event.getChunk().getX()
                    ||(((int)Math.floor(p.z()))>>4)!=event.getChunk().getZ())continue;
            if(text==null)text=presentation();
            ensure(entry.getKey(),p,text);
        }
    }

    private void committed(CommandSender sender,CompletableFuture<Void> operation,String success){
        operation.whenComplete((ok,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(error!=null){
                    Messages.error(sender,"Błąd zapisu hologramu w SQL: "
                            +error.getClass().getSimpleName());return;
                }
                tick();
                Messages.success(sender,success);
            });
        });
    }
    @Override public void execute(CommandSourceStack context,String[] args){
        CommandSender sender=context.getSender();
        if(args.length==0){
            Messages.info(sender,"/hologram stworz otchlan | lista | usun <id>"
                    +" | przesun <id> | odswiez");return;
        }
        String command=args[0].toLowerCase(Locale.ROOT);
        if(command.equals("lista")&&args.length==1){
            var found=state.get().holograms();
            Messages.info(sender,"Hologramy Otchłani: "+found.size());
            found.forEach((id,pos)->Messages.info(sender,id+" • "+pos.world()
                    +" • "+Math.round(pos.x())+"/"+Math.round(pos.y())
                    +"/"+Math.round(pos.z())));
            return;
        }
        if(command.equals("odswiez")&&args.length==1){
            tick();Messages.success(sender,"Odświeżono widoczne hologramy.");return;
        }
        if(command.equals("stworz")&&args.length==2&&args[1].equalsIgnoreCase("otchlan")){
            if(!(sender instanceof Player player)){
                Messages.error(sender,"Tworzenie hologramu wymaga lokalizacji gracza.");return;
            }
            if( !pl.lokos.core.helpers.PlayableWorlds.contains(player.getWorld())){
                Messages.error(sender,"Nie można tworzyć hologramów w świecie autoryzacji.");return;
            }
            Location l=player.getLocation().add(0,2.2,0);
            var position=new Position(l.getWorld().getUID(),l.getX(),l.getY(),l.getZ());
            String id=UUID.randomUUID().toString().substring(0,8);
            committed(sender,state.updateCommitted(previous->{
                if(previous.holograms().containsKey(id))
                    throw new IllegalArgumentException("Kolizja identyfikatora, ponów.");
                Map<String,Position> all=new LinkedHashMap<>(previous.holograms());
                all.put(id,position);
                return new Definitions(all);
            }),"Dodano hologram Otchłani #"+id);
            return;
        }
        if((command.equals("usun")||command.equals("przesun"))&&args.length==2){
            String id=args[1].toLowerCase(Locale.ROOT);
            if(!id.matches("[a-f0-9]{8}")){
                Messages.error(sender,"Użycie: /hologram "+command+" <8 znaków ID>");return;
            }
            Position moved=null;
            if(command.equals("przesun")){
                if(!(sender instanceof Player player)){
                    Messages.error(sender,"Przeniesienie wymaga gracza.");return;
                }
                if( !pl.lokos.core.helpers.PlayableWorlds.contains(player.getWorld())){
                    Messages.error(sender,"Nie przenoszę hologramu do świata autoryzacji.");return;
                }
                Location l=player.getLocation().add(0,2.2,0);
                moved=new Position(l.getWorld().getUID(),l.getX(),l.getY(),l.getZ());
            }
            final Position destination=moved;
            committed(sender,state.updateCommitted(previous->{
                Map<String,Position> all=new LinkedHashMap<>(previous.holograms());
                if(!all.containsKey(id))
                    throw new IllegalArgumentException("Nie istnieje hologram #"+id);
                if(command.equals("usun"))all.remove(id);
                else all.put(id,destination);
                return new Definitions(all);
            }),"Zapisano hologram #"+id);
            return;
        }
        Messages.info(sender,"/hologram stworz otchlan | lista | usun <id>"
                +" | przesun <id> | odswiez");
    }
    @Override public Collection<String> suggest(CommandSourceStack context,String[] args){
        if(args.length==1)return List.of("stworz","lista","usun","przesun","odswiez").stream()
                .filter(s->s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if(args.length==2&&args[0].equalsIgnoreCase("stworz"))return List.of("otchlan");
        if(args.length==2&&(args[0].equalsIgnoreCase("usun")
                ||args[0].equalsIgnoreCase("przesun")))
            return state.get().holograms().keySet().stream()
                    .filter(id->id.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        return List.of();
    }
    @Override public void close(){
        closed=true;
        for(String id:new HashSet<>(entities.keySet()))removeEntity(id);
        state.close();
    }
}
