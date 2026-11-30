package pl.lokos.core.backup;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import java.io.*;
import java.util.zip.*;
/** Paper main-thread codec: storage, armour, offhand, ender chest, cursor and experience. */
public final class PlayerInventorySnapshot {
 private PlayerInventorySnapshot(){}private static final int MAX=16*1024*1024;
 public record View(int selected,int level,int total,float progress,ItemStack[][] groups){}
 public static byte[] capture(Player p)throws IOException{
  ItemStack[][] groups={p.getInventory().getStorageContents(),p.getInventory().getArmorContents(),p.getInventory().getExtraContents(),p.getEnderChest().getContents(),new ItemStack[]{p.getItemOnCursor()}};
  if(groups[2].length==0)groups[2]=new ItemStack[1];
  return encode(new View(p.getInventory().getHeldItemSlot(),p.getLevel(),p.getTotalExperience(),p.getExp(),groups));
 }
 /** Re-encode decoded items with this Paper version BEFORE computing the expected restore seal.
  * An older offhand layout or DataVersion may have different source bytes for the same inventory. */
 public static byte[] encode(View view)throws IOException{
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();int count=0;
  try(var out=new DataOutputStream(new GZIPOutputStream(bytes))){
   out.writeInt(0x43464932);out.writeInt(view.selected());out.writeInt(view.level());out.writeInt(view.total());out.writeFloat(view.progress());
   for(var group:view.groups()){
    out.writeInt(group.length);
    for(var item:group){byte[] b=item==null||item.getType().isAir()?new byte[0]:item.clone().serializeAsBytes();count+=b.length;if(count>MAX)throw new IOException("Inventory too large");out.writeInt(b.length);out.write(b);}
   }
  }if(bytes.size()>MAX)throw new IOException("Inventory too large");return bytes.toByteArray();
 }
 public static View read(byte[] bytes)throws IOException{
  if(bytes==null||bytes.length<12||bytes.length>MAX)throw new IOException("Invalid snapshot");
  try(var in=new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(bytes)))){
   if(in.readInt()!=0x43464932)throw new IOException("Wrong format");int held=in.readInt(),level=in.readInt(),total=in.readInt();float progress=in.readFloat();
   if(held<0||held>8||level<0||total<0||!Float.isFinite(progress)||progress<0||progress>1)throw new IOException("Invalid player values");
   ItemStack[][] groups=new ItemStack[5][];int sum=0;
   for(int i=0;i<5;i++){int n=in.readInt();if(i==0&&n!=36||i==1&&n!=4||i==2&&(n<0||n>4)||i==3&&n!=27||i==4&&n!=1)throw new IOException("Invalid layout");groups[i]=new ItemStack[n];
    for(int j=0;j<n;j++){int size=in.readInt();if(size<0||size>MAX||(sum+=size)>MAX)throw new IOException("Invalid item size");if(size==0)continue;byte[] b=new byte[size];in.readFully(b);try{groups[i][j]=ItemStack.deserializeBytes(b);if(groups[i][j]==null||groups[i][j].getType().isAir())throw new IllegalArgumentException("Serialized item became empty");}catch(RuntimeException e){throw new IOException("Corrupt item",e);}}
    if(i==2&&n==0)groups[i]=new ItemStack[1];
   }if(in.read()!=-1)throw new IOException("Trailing data");return new View(held,level,total,progress,groups);
  }
 }
 public static void apply(Player p,View v){
  var inventory=p.getInventory();inventory.clear();p.setItemOnCursor(null);inventory.setStorageContents(v.groups()[0]);inventory.setArmorContents(v.groups()[1]);inventory.setExtraContents(v.groups()[2]);p.getEnderChest().setContents(v.groups()[3]);p.setItemOnCursor(v.groups()[4][0]);inventory.setHeldItemSlot(v.selected());p.setLevel(v.level());p.setTotalExperience(v.total());p.setExp(v.progress());p.updateInventory();p.saveData();
 }
}
