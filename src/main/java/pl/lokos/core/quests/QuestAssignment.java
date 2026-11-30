package pl.lokos.core.quests;
import java.util.*;
import static pl.lokos.core.quests.QuestData.*;
/** Persisted deterministic personal quotas. Old jobs without quotas keep their accepted contract. */
public final class QuestAssignment {
 private QuestAssignment(){}
 public static void assign(Job job,UUID leader){
  if(job.members.size()!=2)return;
  for(Member member:job.members){boolean first=member.player.equals(leader.toString());member.required=new LinkedHashMap<>();member.role=first?"Zbieracz I":"Zbieracz II";
   for(var goal:job.goals){if(goal.target()<2)throw new IllegalArgumentException("Cel zespołowy wymaga co najmniej dwóch jednostek.");member.required.put(goal.key(),first?(goal.target()+1)/2:goal.target()/2);}
  }
 }
 public static long quote(Job job,Member member,long total){if(!job.teamTask()||member.required==null)return total;long all=job.members.stream().mapToLong(m->QuestEconomy.effort(job.goalsFor(m))).sum();return total*QuestEconomy.effort(job.goalsFor(member))/Math.max(1,all);}
}
