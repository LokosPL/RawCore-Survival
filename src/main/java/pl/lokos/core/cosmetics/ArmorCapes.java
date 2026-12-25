package pl.lokos.core.cosmetics;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Cloaks of the special chestplates. The game can only draw a stiff cloth as part of the armour, so the cloak is a model of its
 * own ({@code core:<item>_cape}, worn_art.py) that rides on the player and swings like an ordinary cape ({@link CapeMotion}).
 * Everybody else sees one display; the owner has a second one that is switched off whenever it could come into the first-person view.
 */
final class ArmorCapes {
    static final Set<String> ITEMS=Set.of("pancerz_nocy","pancerz_otchlani","pancerz_piekiel","plaszcz_wedrowca");
    private static final NamespacedKey SPECIAL=new NamespacedKey("core","special_item");
    private static final float VIEW_RANGE=.7f;
    /** Pixels of a skin are a bit smaller than those of a block. */
    private static final float SCALE=.9375f;
    /** From the place where riders sit down to the shoulders, and from the spine to the cloth behind the armour (blocks). */
    private static final float SHOULDERS=.394f,BEHIND=.19f;
    private static final float CROUCHED_BODY=28.6f;
    private static final class Cape {
        final String item;final CapeMotion motion=new CapeMotion();ItemDisplay others,own;
        float body,yaw=Float.NaN,ownYaw=Float.NaN,lean,side;boolean hidden,crouched,ownShown=true;
        Cape(String item){this.item=item;}
        boolean rides(Player player){
            return others!=null&&others.isValid()&&player.equals(others.getVehicle())&&(own==null||own.isValid()&&player.equals(own.getVehicle()));
        }
        void remove(){if(others!=null)others.remove();if(own!=null)own.remove();}
    }
    private final JavaPlugin plugin;private final NamespacedKey tag;private final byte mark;
    private final Map<UUID,Cape> capes=new HashMap<>();private final Map<UUID,Location> before=new HashMap<>();private final Map<UUID,Long> retry=new HashMap<>();
    private final Predicate<Player> bare,self;
    /** @param bare players without any visible armour; @param self players who want to see themselves on F5 */
    ArmorCapes(JavaPlugin plugin,NamespacedKey tag,byte mark,Predicate<Player> bare,Predicate<Player> self){this.plugin=plugin;this.tag=tag;this.mark=mark;this.bare=bare;this.self=self;}

    static String worn(ItemStack chest){
        if(chest==null||chest.isEmpty())return null;
        String id=chest.getPersistentDataContainer().get(SPECIAL,PersistentDataType.STRING);
        return id!=null&&ITEMS.contains(id)?id:null;
    }
    boolean ours(ItemDisplay display){return capes.values().stream().anyMatch(cape->cape.others==display||cape.own==display);}
    void remove(UUID id){Cape cape=capes.remove(id);if(cape!=null)cape.remove();before.remove(id);}
    /** The game throws riders off during a teleport: the cape comes back a moment later. */
    void pause(UUID id){remove(id);retry.put(id,clock+4);}
    private long clock;
    void close(){for(UUID id:new HashSet<>(capes.keySet()))remove(id);}

    interface OwnView{boolean allowed(Player player,Location before,Location now);}
    void tick(long tick,OwnView view){
        clock=tick;
        for(Player player:Bukkit.getOnlinePlayers()){
            UUID id=player.getUniqueId();Cape cape=capes.get(id);
            if((tick+(id.hashCode()&3))%4==0){
                String item=player.isDead()||player.isInvisible()||player.getGameMode()==org.bukkit.GameMode.SPECTATOR||bare.test(player)?null:worn(player.getInventory().getChestplate());
                boolean own=self.test(player);
                if(cape!=null&&(!cape.item.equals(item)||(cape.own!=null)!=own||!cape.rides(player))){remove(id);cape=null;}
                if(cape==null&&item!=null&&tick>=retry.getOrDefault(id,0L)){retry.put(id,tick+20);cape=wear(player,item,own);}
            }
            if(cape!=null)move(player,cape,view);
        }
        if(tick%1200==0){retry.keySet().removeIf(id->Bukkit.getPlayer(id)==null);capes.keySet().removeIf(id->{if(Bukkit.getPlayer(id)!=null)return false;capes.get(id).remove();return true;});}
    }
    private Cape wear(Player player,String item,boolean own){
        Cape cape=new Cape(item);cape.body=player.getLocation().getYaw();
        try{
            cape.others=spawn(player,item,false);
            if(own)cape.own=spawn(player,item,true);
        }catch(RuntimeException error){
            cape.remove();plugin.getLogger().log(Level.WARNING,"Peleryna "+item+" nie została narysowana.",error);return null;
        }
        capes.put(player.getUniqueId(),cape);
        return cape;
    }
    private ItemDisplay spawn(Player player,String item,boolean own){
        Location at=player.getLocation();float yaw=at.getYaw();at.setYaw(0f);at.setPitch(0f);
        ItemStack stack=new ItemStack(Material.PAPER);
        stack.editMeta(meta->meta.setItemModel(new NamespacedKey("core",item+"_cape")));
        ItemDisplay display=player.getWorld().spawn(at,ItemDisplay.class,made->{
            made.setPersistent(false);made.setItemStack(stack);made.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            made.setViewRange(VIEW_RANGE);if(own)made.setVisibleByDefault(false);
            made.setTransformation(pose(yaw,CapeMotion.REST,0f,false));
            made.getPersistentDataContainer().set(tag,PersistentDataType.BYTE,mark);
        });
        if(own)player.showEntity(plugin,display);else player.hideEntity(plugin,display);
        player.addPassenger(display);
        return display;
    }
    private void move(Player player,Cape cape,OwnView view){
        Location now=player.getLocation(),last=before.put(player.getUniqueId(),now);
        double dx=0,dz=0;
        if(last!=null&&last.getWorld()==now.getWorld()){dx=now.getX()-last.getX();dz=now.getZ()-last.getZ();}
        cape.body=BodyYaw.step(cape.body,now.getYaw(),dx*dx+dz*dz>.0025,BodyYaw.moveYaw(dx,dz));
        boolean crouched=player.isSneaking()&&!player.isFlying();
        cape.motion.step(now.getX(),now.getY(),now.getZ(),cape.body,player.isOnGround(),crouched);
        // A lying body turns around another point; the cloth would float beside it.
        boolean lying=player.isGliding()||player.isSwimming()||player.isRiptiding()||player.isSleeping();
        if(lying!=cape.hidden){cape.hidden=lying;cape.others.setViewRange(lying?0f:VIEW_RANGE);}
        boolean shown=!lying&&(cape.own==null||view.allowed(player,last,now));
        if(cape.own!=null&&shown!=cape.ownShown){cape.ownShown=shown;cape.own.setViewRange(shown?VIEW_RANGE:0f);}
        if(lying)return;
        float own=now.getYaw()+Math.clamp(BodyYaw.wrap(cape.body-now.getYaw()),-CosmeticService.OWN_TURN,CosmeticService.OWN_TURN);
        boolean swung=Math.abs(cape.motion.lean-cape.lean)>.6f||Math.abs(cape.motion.side-cape.side)>.5f||crouched!=cape.crouched;
        if(swung||turned(cape.yaw,cape.body)){cape.yaw=cape.body;draw(cape.others,cape.body,cape,crouched);}
        if(cape.own!=null&&(swung||turned(cape.ownYaw,own))){cape.ownYaw=own;draw(cape.own,own,cape,crouched);}
        if(swung){cape.lean=cape.motion.lean;cape.side=cape.motion.side;cape.crouched=crouched;}
    }
    private static boolean turned(float from,float to){return Float.isNaN(from)||Math.abs(BodyYaw.wrap(to-from))>.7f;}
    private static void draw(ItemDisplay display,float yaw,Cape cape,boolean crouched){
        display.setInterpolationDelay(0);display.setInterpolationDuration(2);
        display.setTransformation(pose(yaw,cape.motion.lean,cape.motion.side,crouched));
    }
    /** The cloth hangs from the shoulders behind the back; a crouching body leans forward around the same point. */
    static Transformation pose(float yaw,float lean,float side,boolean crouched){
        Quaternionf body=new Quaternionf().rotateY((float)Math.toRadians(-yaw));
        Vector3f back=new Vector3f(0f,0f,-BEHIND);if(crouched)back.rotateX((float)Math.toRadians(CROUCHED_BODY));
        Vector3f move=back.add(0f,-SHOULDERS,0f).rotate(body);
        Quaternionf turn=new Quaternionf(body).rotateX((float)Math.toRadians(lean)).rotateZ((float)Math.toRadians(side));
        return new Transformation(move,turn,new Vector3f(SCALE,SCALE,SCALE),new Quaternionf());
    }
}
