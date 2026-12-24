package pl.lokos.core.market;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Rules of the scheduled top-ups of the server bank: every 2–5 days, at 18:00 Warsaw time, the server adds between
 * 500 and 4 000 $ (whole dollars) to the Coinflip bank. Pure functions, so the rules can be tested without a server.
 */
public final class BankSchedule {
    private BankSchedule(){}
    public static final ZoneId ZONE=ZoneId.of("Europe/Warsaw");
    public static final int HOUR=18;
    public static final int MIN_DAYS=2,MAX_DAYS=5;
    public static final long MIN_CENTS=500_00L,MAX_CENTS=10_000_00L;
    /** Largest scheduled amount above the minimum, in dollars; {@link #MAX_CENTS} still accepts older entries of the history. */
    public static final int MAX_ROLL=3_500;
    private static final DateTimeFormatter DATE_TIME=DateTimeFormatter.ofPattern("dd.MM 'o' HH:mm");
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("HH:mm");

    /** One finished top-up. */
    public record Top(long at,long cents){}

    /** 18:00 of the day {@code days} days after the day of {@code from}. */
    public static long planNext(long from,int days){
        int clamped=Math.max(MIN_DAYS,Math.min(MAX_DAYS,days));
        LocalDate day=Instant.ofEpochMilli(from).atZone(ZONE).toLocalDate().plusDays(clamped);
        return day.atTime(HOUR,0).atZone(ZONE).toInstant().toEpochMilli();
    }
    /** {@code roll} in 0..3500 gives 500..4000 whole dollars. */
    public static long amountCents(int roll){
        long dollars=500L+Math.max(0,Math.min(MAX_ROLL,roll));
        return dollars*100L;
    }
    public static int daysFor(int roll){return MIN_DAYS+Math.floorMod(roll,MAX_DAYS-MIN_DAYS+1);}
    public static boolean valid(long cents){return cents>=MIN_CENTS&&cents<=MAX_CENTS;}

    /** "za 2 dni 4 godz.", "za 3 godz. 5 min", "za 12 min", or "za chwilę" when it is due. */
    public static String left(long millis){
        if(millis<=0)return "za chwilę";
        long minutes=Math.max(1,(millis+59_999L)/60_000L);
        long days=minutes/(24*60),hours=minutes%(24*60)/60,mins=minutes%60;
        if(days>0)return "za "+days+(days==1?" dzień":" dni")+(hours>0?" "+hours+" godz.":"");
        if(hours>0)return "za "+hours+" godz."+(mins>0?" "+mins+" min":"");
        return "za "+mins+" min";
    }
    public static String at(long millis){
        return DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZONE));
    }

    /**
     * Same shape as the other sections of the /eventy day card ("Wojna o Strefę"): the shared orange bold heading,
     * then plain lines "Co: szczegół" in the card's text colour, no extra colours.
     */
    private static final String HEADING="&#FFB366&lBank serwera", TEXT="&#E8EEF6";

    /**
     * Lines for the day card of /eventy: the planned top-up, and the finished ones of that day folded into one line
     * (several top-ups on one day used to fill the card with "Zasilono o …" rows).
     */
    public static List<String> dayLines(long nextAt,List<Top> history,LocalDate day,long now){
        List<String> lines=new ArrayList<>();
        if(nextAt>0&&Instant.ofEpochMilli(nextAt).atZone(ZONE).toLocalDate().equals(day)){
            boolean past=nextAt<=now;
            lines.add(HEADING);
            lines.add(TEXT+(past?"Zasilenie dziś o ":"Zasilenie o ")+TIME.format(Instant.ofEpochMilli(nextAt).atZone(ZONE))
                    +": losowo 500–4 000 $");
            lines.add(TEXT+"Zagraj o pulę: /coinflip");
        }
        List<Top> done=history.stream().filter(top->Instant.ofEpochMilli(top.at()).atZone(ZONE).toLocalDate().equals(day))
                .sorted(java.util.Comparator.comparingLong(Top::at)).toList();
        if(!done.isEmpty()){
            if(lines.isEmpty())lines.add(HEADING);
            long total=done.stream().mapToLong(Top::cents).sum();
            String last=TIME.format(Instant.ofEpochMilli(done.getLast().at()).atZone(ZONE));
            lines.add(TEXT+(done.size()==1
                    ?"Zasilono o "+last+": +"+pl.lokos.core.economy.EconomyManager.format(total)+" $"
                    :"Zasilono "+done.size()+" razy, razem +"+pl.lokos.core.economy.EconomyManager.format(total)+" $ (ostatnio "+last+")"));
        }
        return lines;
    }
    /** Lines of the "now" card of /eventy. */
    public static List<String> nowLines(long nextAt,long bankCents,long now){
        List<String> lines=new ArrayList<>();
        lines.add(" ");
        lines.add(HEADING);
        lines.add(TEXT+"Stan banku: "+(bankCents<0?"…":pl.lokos.core.economy.EconomyManager.format(bankCents)+" $"));
        lines.add(TEXT+"Następne zasilenie: "+(nextAt<=0?"wkrótce":left(nextAt-now)));
        lines.add(TEXT+"Historia: sejf banku, /coinflip");
        return lines;
    }
}
