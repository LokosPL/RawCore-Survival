package pl.lokos.core.production;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import org.bukkit.block.Block;
import pl.lokos.core.helpers.Colors;

/** Small labels over plot devices: one look for the generators, the warehouse port and the AutoSprzedawca. */
final class DeviceHolograms implements AutoCloseable {
    /** Half the size of ordinary text; readable next to the device, invisible from the other side of the plot. */
    private static final float SCALE=.5f;
    private static final double SEEN=12;
    private record Label(TextDisplay display,String text){}
    private final Map<Block,Label> labels=new HashMap<>();

    /** Shows the text over the device while somebody is near; call it regularly. */
    void show(Block block,String text){
        Location at=anchor(block);
        if(at==null||at.getNearbyPlayers(SEEN).isEmpty()){hide(block);return;}
        Label old=labels.get(block);
        if(old!=null&&old.display().isValid()&&old.display().getY()==at.getY()){
            if(old.text().equals(text))return;
            old.display().text(Colors.color(text));
            labels.put(block,new Label(old.display(),text));
            return;
        }
        hide(block);
        labels.put(block,new Label(at.getWorld().spawn(at,TextDisplay.class,display->{
            display.setPersistent(false);
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.setBackgroundColor(Color.fromARGB(0,0,0,0));
            display.setBrightness(new Display.Brightness(15,15));
            display.setViewRange(.3f);
            display.setTransformation(new Transformation(new Vector3f(),new AxisAngle4f(),new Vector3f(SCALE),new AxisAngle4f()));
            display.text(Colors.color(text));
        }),text));
    }
    /** Just above the device, or above the devices standing on it; null when there is no free place. */
    private static Location anchor(Block block){
        for(int up=1;up<=3;up++){
            Block above=block.getRelative(0,up,0);
            if(above.isPassable())return above.getLocation().add(.5,.12,.5);
        }
        return null;
    }
    void hide(Block block){
        Label label=labels.remove(block);
        if(label!=null)label.display().remove();
    }
    /** Removes labels of devices that are not shown any more. */
    void keep(Set<Block> shown){for(Block block:new HashSet<>(labels.keySet()))if(!shown.contains(block))hide(block);}
    @Override public void close(){keep(Set.of());}
}
