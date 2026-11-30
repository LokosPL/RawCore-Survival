package pl.lokos.core.events;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/** Seven readable weekday columns per page; no month day can disappear between pages. */
public final class EventMonthWeeks {
    private EventMonthWeeks() {}
    public static int pages(YearMonth month){
        return (month.atDay(1).getDayOfWeek().getValue()-1+month.lengthOfMonth()+6)/7;
    }
    public static int page(YearMonth month,LocalDate day){
        if(!YearMonth.from(day).equals(month))return 0;
        return (month.atDay(1).getDayOfWeek().getValue()-1+day.getDayOfMonth()-1)/7;
    }
    public static List<LocalDate> week(YearMonth month,int requested){
        int index=Math.clamp(requested,0,pages(month)-1);
        LocalDate start=month.atDay(1).minusDays(month.atDay(1).getDayOfWeek().getValue()-1L).plusWeeks(index);
        return start.datesUntil(start.plusDays(7)).toList();
    }
}
