package pl.lokos.core.market;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Rules of the scheduled top-ups of the server bank: every 2–5 days, at 18:00 Warsaw time, the server adds between
 * 500 and 10 000 $ (whole dollars) to the Coinflip bank. Pure functions, so the rules can be tested without a server.
 */
public final class BankSchedule {
    private BankSchedule(){}
    public static final ZoneId ZONE=ZoneId.of("Europe/Warsaw");
    public static final int HOUR=18;
    public static final int MIN_DAYS=2,MAX_DAYS=5;
    public static final long MIN_CENTS=500_00L,MAX_CENTS=10_000_00L;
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
    /** {@code roll} in 0..9500 gives 500..10 000 whole dollars. */
    public static long amountCents(int roll){
        long dollars=500L+Math.max(0,Math.min(9_500,roll));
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

    /** Lines for the day card of /eventy: the planned top-up and the finished ones of that day. */
    public static List<String> dayLines(long nextAt,List<Top> history,LocalDate day,long now){
        List<String> lines=new ArrayList<>();
        if(nextAt>0&&Instant.ofEpochMilli(nextAt).atZone(ZONE).toLocalDate().equals(day)){
            boolean past=nextAt<=now;
            lines.add("&#3FD6C6&lBank serwera");
            lines.add("&#E8EEF6"+(past?"Zasilenie dziś o ":"Zasilenie o ")+"&#FFE47A"+TIME.format(Instant.ofEpochMilli(nextAt).atZone(ZONE)));
            lines.add("&#E8EEF6Serwer dokłada &#FFE47A500–10 000 $ &#E8EEF6do banku Coinflipa.");
        }
        for(Top top:history){
            if(!Instant.ofEpochMilli(top.at()).atZone(ZONE).toLocalDate().equals(day))continue;
            if(lines.isEmpty())lines.add("&#3FD6C6&lBank serwera");
            lines.add("&#89E5B0Zasilono o &#FFE47A"+TIME.format(Instant.ofEpochMilli(top.at()).atZone(ZONE))
                    +"&#89E5B0: &#FFE47A+"+pl.lokos.core.economy.EconomyManager.format(top.cents())+" $");
        }
        return lines;
    }
    /** Lines of the "now" card of /eventy. */
    public static List<String> nowLines(long nextAt,long bankCents,long now){
        List<String> lines=new ArrayList<>();
        lines.add(" ");
        lines.add("&#E8EEF6Bank serwera: &#FFE47A"+(bankCents<0?"…":pl.lokos.core.economy.EconomyManager.format(bankCents)+" $"));
        lines.add("&#E8EEF6Następne zasilenie: &#FFE47A"+(nextAt<=0?"wkrótce":left(nextAt-now)));
        return lines;
    }
}
