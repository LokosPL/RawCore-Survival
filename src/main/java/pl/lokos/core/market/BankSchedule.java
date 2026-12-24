package pl.lokos.core.market;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * The bank looks after itself: every day at 18:00 Warsaw time the server fills it up to the reserve when it is short of
 * money, or hands the surplus over to the piggy bank, whose draw is at 20:00. On an ordinary day nothing is moved.
 * Pure functions, so the rules can be tested without a server.
 */
public final class BankSchedule {
    private BankSchedule(){}
    public static final ZoneId ZONE=ZoneId.of("Europe/Warsaw");
    public static final int HOUR=18;
    private static final DateTimeFormatter DATE_TIME=DateTimeFormatter.ofPattern("dd.MM 'o' HH:mm");
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("HH:mm");

    /** One finished top-up. */
    public record Top(long at,long cents){}

    /** The first 18:00 after {@code from}. */
    public static long next(long from){
        LocalDate day=Instant.ofEpochMilli(from).atZone(ZONE).toLocalDate();
        long today=day.atTime(HOUR,0).atZone(ZONE).toInstant().toEpochMilli();
        return today>from?today:day.plusDays(1).atTime(HOUR,0).atZone(ZONE).toInstant().toEpochMilli();
    }
    /** What the server adds: exactly the part that is missing to the reserve. */
    public static long missing(long bank){return Math.max(0,CoinflipRules.RESERVE-Math.max(0,bank));}
    /** What goes to the piggy bank. */
    public static long surplus(long bank){return Math.max(0,bank-CoinflipRules.SURPLUS);}
    /** What the players may expect at the next 18:00. */
    public static String forecast(long bank){
        String keep=pl.lokos.core.economy.EconomyManager.format(CoinflipRules.RESERVE)+" $",most=pl.lokos.core.economy.EconomyManager.format(CoinflipRules.SURPLUS)+" $";
        return bank<0?"sprawdzam…":missing(bank)>0?"serwer dołoży do "+keep:surplus(bank)>0?"nadwyżka ponad "+most+" trafi do Skarbonki":"bez zmian";
    }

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
     * Lines for the day card of /eventy: only what already happened. The settlement itself is every day at the same hour, so
     * announcing it on each day of the calendar would say nothing.
     */
    public static List<String> dayLines(List<Top> history,LocalDate day){
        List<String> lines=new ArrayList<>();
        List<Top> done=history.stream().filter(top->Instant.ofEpochMilli(top.at()).atZone(ZONE).toLocalDate().equals(day))
                .sorted(java.util.Comparator.comparingLong(Top::at)).toList();
        if(!done.isEmpty()){
            lines.add(HEADING);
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
        lines.add(TEXT+"Rozliczenie "+left(nextAt-now)+": "+forecast(bankCents));
        lines.add(TEXT+"Historia: sejf banku, gra: /coinflip");
        return lines;
    }
}
