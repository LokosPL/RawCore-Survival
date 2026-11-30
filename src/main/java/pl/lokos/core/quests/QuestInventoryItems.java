package pl.lokos.core.quests;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Bukkit inventory access stays on the server thread, including item serialization. */
public final class QuestInventoryItems {
    private QuestInventoryItems(){}
    public record Delivery(QuestInventory.Plan plan,ItemStack[] after,List<byte[]> refunds){}
    private static ItemStack[] contents(Player player){
        ItemStack[] slots=Arrays.copyOf(player.getInventory().getStorageContents(),37);
        slots[36]=player.getInventory().getItemInOffHand();return slots;
    }
    private static QuestInventory.Plan plan(java.util.List<QuestCatalog.Goal> goals,ItemStack[] contents){
        return QuestInventory.plan(goals,Arrays.stream(contents).map(i->i==null?new QuestInventory.Slot("AIR",0,false):new QuestInventory.Slot(i.getType().name(),i.getAmount(),i.hasItemMeta())).toList());
    }
    public static QuestInventory.Plan plan(QuestData.Job job,Player player){return plan(job.goalsFor(job.member(player.getUniqueId())),contents(player));}
    public static Delivery delivery(QuestData.Job job,Player player){
        ItemStack[] slots=contents(player);var plan=plan(job.goalsFor(job.member(player.getUniqueId())),slots);
        if(!plan.complete())throw new IllegalArgumentException("Przynieś wszystkie wymagane przedmioty w ekwipunku. Nadwyżka zostanie u Ciebie.");
        ItemStack[] after=new ItemStack[slots.length];int[] remaining=plan.remaining();
        for(int i=0;i<slots.length;i++)if(slots[i]!=null&&remaining[i]>0){after[i]=slots[i].clone();after[i].setAmount(remaining[i]);}
        List<byte[]> refunds=new ArrayList<>();plan.cost().forEach((id,total)->{
            Material material=Material.valueOf(id);for(int left=total;left>0;left-=material.getMaxStackSize())refunds.add(new ItemStack(material,Math.min(left,material.getMaxStackSize())).serializeAsBytes());
        });
        return new Delivery(plan,after,List.copyOf(refunds));
    }
    public static void apply(Player player,Delivery delivery){player.getInventory().setStorageContents(Arrays.copyOf(delivery.after(),36));player.getInventory().setItemInOffHand(delivery.after()[36]);}
    public static String tool(Player player){
        ItemStack hand=player.getInventory().getItemInMainHand();
        ItemStack tool=hand.getType().name().endsWith("_PICKAXE")?hand:Arrays.stream(player.getInventory().getStorageContents()).filter(Objects::nonNull).filter(i->i.getType().name().endsWith("_PICKAXE")).findFirst().orElse(null);
        if(tool==null)return "Kilof: brak • weź kilof do ręki, aby wydobywać naturalne bloki.";
        String type=switch(tool.getType()){case WOODEN_PICKAXE->"drewniany";case STONE_PICKAXE->"kamienny";case COPPER_PICKAXE->"miedziany";case IRON_PICKAXE->"żelazny";case GOLDEN_PICKAXE->"złoty";case DIAMOND_PICKAXE->"diamentowy";case NETHERITE_PICKAXE->"netherytowy";default->"inny";};
        int fortune=tool.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.FORTUNE);boolean silk=tool.containsEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH);
        return "Kilof: "+type+(silk?" • Jedwabny dotyk":fortune>0?" • Szczęście "+fortune:"")+" • postęp za naturalnie wykopane bloki.";
    }
}
