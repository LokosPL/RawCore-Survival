package pl.lokos.core.production;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import pl.lokos.core.helpers.Colors;

/**
 * Small labels over plot devices: one look for the generators, the warehouse port and the AutoSprzedawca. Machines stand side by
 * side, so a player sees only the label of the device in the crosshair; the lights of the model already tell which one stands.
 */
final class DeviceHolograms implements AutoCloseable {
    /** Half the size of ordinary text. */
    private static final float SCALE=.5f;
    private static final int REACH=8;
    /** A glance past the device does not make its label blink. */
    private static final long LINGER=600L;
    private static final class Label {
        String text;Location at;TextDisplay display;final Set<UUID> viewers=new HashSet<>();
    }
    private record Focus(Block block,long until) {}
    private final JavaPlugin plugin;private final Map<Block,Label> labels=new HashMap<>();private final Map<UUID,Focus> focus=new HashMap<>();private final BukkitTask ticker;
    DeviceHolograms(JavaPlugin plugin){this.plugin=plugin;ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::look,40L,3L);}

    /** Says what the label of a device reads now; call it regularly. The text is drawn only for those who look at the device. */
    void show(Block block,String text){
        Location at=anchor(block);
        if(at==null){hide(block);return;}
        Label label=labels.computeIfAbsent(block,key->new Label());
        if(label.at!=null&&label.at.getY()!=at.getY())remove(label);
        label.at=at;
        if(text.equals(label.text))return;
        label.text=text;
        if(label.display!=null&&label.display.isValid())label.display.text(Colors.color(text));
    }
    /** Just above the device, or above the devices standing on it; null when there is no free place. */
    private static Location anchor(Block block){
        for(int up=1;up<=3;up++){
            Block above=block.getRelative(0,up,0);
            if(above.isPassable())return above.getLocation().add(.5,.28,.5);
        }
        return null;
    }
    void hide(Block block){Label label=labels.remove(block);if(label!=null)remove(label);}
    private static void remove(Label label){
        if(label.display!=null)label.display.remove();
        label.display=null;label.viewers.clear();
    }

    private void look(){
        if(labels.isEmpty()&&focus.isEmpty())return;
        long now=System.currentTimeMillis();
        for(Player player:Bukkit.getOnlinePlayers()){
            UUID id=player.getUniqueId();var old=focus.get(id);Block seen=labels.isEmpty()?null:player.getTargetBlockExact(REACH,FluidCollisionMode.NEVER);
            Focus next=seen!=null&&labels.containsKey(seen)?new Focus(seen,now+LINGER):null;
            if(next==null&&old!=null&&labels.containsKey(old.block())){
                Location eye=player.getEyeLocation(),text=labels.get(old.block()).at;
                boolean reads=eye.getWorld()==text.getWorld()&&reads(eye.toVector(),eye.getDirection(),text.toVector());
                next=reads?new Focus(old.block(),now+LINGER):now<old.until()?old:null;
            }
            if(old!=null&&(next==null||!next.block().equals(old.block())))see(player,labels.get(old.block()),false);
            if(next==null)focus.remove(id);else{focus.put(id,next);see(player,labels.get(next.block()),true);}
        }
        focus.keySet().removeIf(id->Bukkit.getPlayer(id)==null);
        for(Label label:labels.values())if(label.display!=null){
            label.viewers.removeIf(id->Bukkit.getPlayer(id)==null);
            if(label.viewers.isEmpty())remove(label);
        }
    }
    /** Does the crosshair rest on the text itself, which hangs just above the device? */
    static boolean reads(Vector eye,Vector direction,Vector text){
        Vector to=text.clone().add(new Vector(0,.15,0)).subtract(eye);double ahead=to.dot(direction);
        return ahead>0&&ahead<=REACH+1&&to.subtract(direction.clone().multiply(ahead)).lengthSquared()<.55*.55;
    }
    private void see(Player player,Label label,boolean shown){
        if(label==null)return;
        if(!shown){if(label.viewers.remove(player.getUniqueId())&&label.display!=null)player.hideEntity(plugin,label.display);return;}
        if(label.display==null||!label.display.isValid()){
            remove(label);
            label.display=label.at.getWorld().spawn(label.at,TextDisplay.class,display->{
                display.setPersistent(false);
                display.setVisibleByDefault(false);
                display.setBillboard(Display.Billboard.CENTER);
                display.setShadowed(true);
                display.setDefaultBackground(false);
                display.setBackgroundColor(Color.fromARGB(0,0,0,0));
                display.setBrightness(new Display.Brightness(15,15));
                display.setViewRange(.3f);
                display.setTransformation(new Transformation(new Vector3f(),new AxisAngle4f(),new Vector3f(SCALE),new AxisAngle4f()));
                display.text(Colors.color(label.text));
            });
        }
        if(label.viewers.add(player.getUniqueId()))player.showEntity(plugin,label.display);
    }
    @Override public void close(){ticker.cancel();for(Label label:labels.values())remove(label);labels.clear();focus.clear();}
}
