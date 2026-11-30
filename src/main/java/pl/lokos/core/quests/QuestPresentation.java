package pl.lokos.core.quests;

import static pl.lokos.core.quests.QuestData.*;

/** GUI uses the same completion time and earned synchronous bonus as settlement. */
public final class QuestPresentation {
    private QuestPresentation(){}
    public static boolean late(Job job,long now){
        long finished=job.ready()?job.members.stream().mapToLong(m->m.finishedAt).max().orElseThrow():now;
        return finished>job.deadline;
    }
    public static String deadline(Job job,long now){
        if(job.ready())return late(job,now)?"Cel wykonany po terminie.":"Cel wykonany w terminie.";
        if(now>job.deadline)return "Termin minął • dokończ cel i wróć do mnie.";
        long minutes=Math.max(0,(job.deadline-now+59_999)/60_000);
        return "Pozostało: "+(minutes>=60?(minutes/60)+" h "+(minutes%60)+" min":minutes+" min");
    }
    public static long fullQuote(Member member){return member.fullQuote>0?member.fullQuote:member.quote;}
    public static String amount(long cents){return pl.lokos.core.economy.EconomyManager.format(cents)+" $";}
    public static String quote(long full,long payable){
        return full<=payable?"Wypłata: "+amount(payable):"&#687A8C&m"+amount(full)+"&r&#89E5B0 → "+amount(payable);
    }
    public static String quote(Job job,Member member,long now){return quote(fullQuote(member),payout(job,member,now));}
    public static long payout(Job job,Member member,long now){return QuestRules.payable(member.quote,late(job,now),member.insured,job.syncEarned);}
}
