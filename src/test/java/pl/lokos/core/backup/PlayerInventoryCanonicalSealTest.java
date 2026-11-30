package pl.lokos.core.backup;
import org.junit.jupiter.api.Test;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import java.lang.reflect.Proxy;
import java.io.*;
import java.util.zip.GZIPOutputStream;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;
class PlayerInventoryCanonicalSealTest {
 private byte[] legacy()throws Exception{
  var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(new GZIPOutputStream(bytes))){
   out.writeInt(0x43464932);out.writeInt(3);out.writeInt(5);out.writeInt(70);out.writeFloat(.25f);
   for(int n:new int[]{36,4,0,27,1}){out.writeInt(n);for(int i=0;i<n;i++)out.writeInt(0);}
  }return bytes.toByteArray();
 }
 @Test void expectedImageUsesTheCurrentInventoryLayoutWhileStillDetectingRealChanges()throws Exception{
  byte[] source=legacy();var view=PlayerInventorySnapshot.read(source);
  assertEquals(1,view.groups()[2].length);
  PlayerInventory inv=(PlayerInventory)Proxy.newProxyInstance(PlayerInventory.class.getClassLoader(),new Class[]{PlayerInventory.class},(p,m,a)->switch(m.getName()){
   case "getStorageContents"->view.groups()[0];case "getArmorContents"->view.groups()[1];case "getExtraContents"->view.groups()[2];case "getHeldItemSlot"->view.selected();default->throw new AssertionError(m.getName());});
  Inventory ender=(Inventory)Proxy.newProxyInstance(Inventory.class.getClassLoader(),new Class[]{Inventory.class},(p,m,a)->{if(m.getName().equals("getContents"))return view.groups()[3];throw new AssertionError(m.getName());});
  Player player=(Player)Proxy.newProxyInstance(Player.class.getClassLoader(),new Class[]{Player.class},(p,m,a)->switch(m.getName()){
   case "getInventory"->inv;case "getEnderChest"->ender;case "getItemOnCursor"->view.groups()[4][0];case "getLevel"->view.level();case "getTotalExperience"->view.total();case "getExp"->view.progress();default->throw new AssertionError(m.getName());});
  byte[] actual=PlayerInventorySnapshot.capture(player);
  assertFalse(Arrays.equals(source,actual),"raw historical bytes differ from the correctly restored inventory");
  assertArrayEquals(actual,PlayerInventorySnapshot.encode(view));
  var changed=new PlayerInventorySnapshot.View(4,view.level(),view.total(),view.progress(),view.groups());
  assertFalse(Arrays.equals(actual,PlayerInventorySnapshot.encode(changed)),"real inventory changes must still fail the seal check");
 }
}
