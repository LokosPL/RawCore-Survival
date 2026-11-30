package pl.lokos.core.quests;
import java.util.*;
/** Pure all-or-nothing material plan. Decorated/custom items are never accepted as fees. */
public final class QuestItemCosts {
 private QuestItemCosts(){}
 public record Slot(String material,int amount,boolean decorated){}
 public static int[] plan(List<Slot> slots,Map<String,Integer> cost){
  int[] amounts=slots.stream().mapToInt(Slot::amount).toArray();
  for(var entry:cost.entrySet()){
   int remaining=entry.getValue();if(remaining<1||remaining>4096)throw new IllegalArgumentException("Koszt materiałów");
   for(int slot=0;slot<slots.size()&&remaining>0;slot++){Slot item=slots.get(slot);if(item.decorated()||!item.material().equals(entry.getKey()))continue;int take=Math.min(remaining,amounts[slot]);remaining-=take;amounts[slot]-=take;}
   if(remaining>0)throw new IllegalArgumentException("Brakuje materiałów rezygnacji: "+pl.lokos.core.helpers.PolishMaterials.name(entry.getKey()));
  }return amounts;
 }
}
