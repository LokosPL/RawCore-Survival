package pl.lokos.core.production;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import pl.lokos.core.helpers.Colors;

/**
 * Small labels over plot devices: one look for the generators, the warehouse port and the AutoSprzedawca. Machines stand side by
 * side, so every player sees only the labels that do not cover each other; the one nearest to the crosshair always wins.
 */
final class DeviceHolograms implements AutoCloseable {
    /** Half the size of ordinary text; readable next to the device, invisible from the other side of the plot. */
    private static final float SCALE=.5f;
    private static final double SEEN=12,LETTER=6*.025*SCALE,LINE=10*.025*SCALE;
    /** A shown label must be clearly worse than another one before they change places. */
    private static final double KEEP=.07;
    private static final class Label {
        final TextDisplay display;String text;double width,height;final Set<UUID> viewers=new HashSet<>();
        Label(TextDisplay display){this.display=display;}
        void write(String value){
            text=value;String[] lines=Colors.plain(value).split("\n");
            width=Arrays.stream(lines).mapToInt(String::length).max().orElse(1)*LETTER;height=lines.length*LINE;
            display.text(Colors.color(value));
        }
    }
    private final JavaPlugin plugin;private final Map<Block,Label> labels=new HashMap<>();private final BukkitTask ticker;
    DeviceHolograms(JavaPlugin plugin){this.plugin=plugin;ticker=Bukkit.getScheduler().runTaskTimer(plugin,this::choose,40L,5L);}

    /** Shows the text over the device while somebody is near; call it regularly. */
    void show(Block block,String text){
        Location at=anchor(block);
        if(at==null||at.getNearbyPlayers(SEEN).isEmpty()){hide(block);return;}
        Label old=labels.get(block);
        if(old!=null&&old.display.isValid()&&old.display.getY()==at.getY()){if(!old.text.equals(text))old.write(text);return;}
        hide(block);
        var label=new Label(at.getWorld().spawn(at,TextDisplay.class,display->{
            display.setPersistent(false);
            display.setVisibleByDefault(false);
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.setBackgroundColor(Color.fromARGB(0,0,0,0));
            display.setBrightness(new Display.Brightness(15,15));
            display.setViewRange(.3f);
            display.setTransformation(new Transformation(new Vector3f(),new AxisAngle4f(),new Vector3f(SCALE),new AxisAngle4f()));
        }));
        label.write(text);labels.put(block,label);
    }
    /** Just above the device, or above the devices standing on it; null when there is no free place. */
    private static Location anchor(Block block){
        for(int up=1;up<=3;up++){
            Block above=block.getRelative(0,up,0);
            if(above.isPassable())return above.getLocation().add(.5,.28,.5);
        }
        return null;
    }
    void hide(Block block){
        Label label=labels.remove(block);
        if(label!=null)label.display.remove();
    }

    // ---- which labels a player sees ------------------------------------------------------------------------------------------
    /** A label as the player sees it: angles from the crosshair and half of its size, in radians. */
    record View(double yaw,double pitch,double wide,double high,double score){
        boolean covers(View other){return Math.abs(yaw-other.yaw)<wide+other.wide&&Math.abs(pitch-other.pitch)<high+other.high;}
    }
    /** Indexes of the labels to show: from the best score on, each one that does not touch those already chosen. */
    static Set<Integer> apart(List<View> views){
        var order=new ArrayList<Integer>();for(int i=0;i<views.size();i++)order.add(i);
        order.sort(java.util.Comparator.comparingDouble(i->views.get(i).score()));
        var shown=new LinkedHashSet<Integer>();
        for(int i:order)if(shown.stream().noneMatch(other->views.get(i).covers(views.get(other))))shown.add(i);
        return shown;
    }
    static View view(double dx,double dy,double dz,float yaw,float pitch,double width,double height,boolean shown){
        double flat=Math.hypot(dx,dz),distance=Math.max(.3,Math.hypot(flat,dy));
        double side=Math.IEEEremainder(Math.atan2(-dx,dz)-Math.toRadians(yaw),2*Math.PI),up=-Math.atan2(dy,flat)-Math.toRadians(pitch);
        double wide=Math.atan(width/2/distance)/Math.max(.35,flat/distance);
        return new View(side,up,wide*1.08,Math.atan(height/2/distance)*1.15,Math.hypot(side,up)-(shown?KEEP:0));
    }
    private void choose(){
        labels.values().removeIf(label->!label.display.isValid());
        if(labels.isEmpty())return;
        for(Player player:Bukkit.getOnlinePlayers()){
            var near=new ArrayList<Label>();var views=new ArrayList<View>();Location eye=null;UUID id=player.getUniqueId();
            for(Label label:labels.values()){
                Location at=label.display.getLocation();
                if(at.getWorld()!=player.getWorld()||at.distanceSquared(player.getLocation())>(SEEN+2)*(SEEN+2)){see(player,label,false);continue;}
                if(eye==null)eye=player.getEyeLocation();
                near.add(label);
                views.add(view(at.getX()-eye.getX(),at.getY()+label.height/2-eye.getY(),at.getZ()-eye.getZ(),eye.getYaw(),eye.getPitch(),label.width,label.height,label.viewers.contains(id)));
            }
            var chosen=apart(views);
            for(int i=0;i<near.size();i++)see(player,near.get(i),chosen.contains(i));
        }
        for(Label label:labels.values())label.viewers.removeIf(id->Bukkit.getPlayer(id)==null);
    }
    private void see(Player player,Label label,boolean shown){
        if(shown){if(label.viewers.add(player.getUniqueId()))player.showEntity(plugin,label.display);}
        else if(label.viewers.remove(player.getUniqueId()))player.hideEntity(plugin,label.display);
    }
    @Override public void close(){ticker.cancel();for(Block block:new HashSet<>(labels.keySet()))hide(block);}
}
