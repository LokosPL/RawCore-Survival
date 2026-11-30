package pl.lokos.core.events;

import java.time.*;
import java.util.*;

/** Calendar month bounds for the one-month SQL planning horizon. */
public record EventMonthPage(YearMonth month,LocalDate previous,
                             LocalDate next,List<LocalDate> days){
    public static EventMonthPage of(LocalDate today,LocalDate through,LocalDate requested){
        Objects.requireNonNull(today);
        if(through==null||!through.isAfter(today))through=today.plusDays(1);
        YearMonth first=YearMonth.from(today),last=YearMonth.from(through.minusDays(1));
        YearMonth month=YearMonth.from(requested==null?today:requested);
        if(month.isBefore(first))month=first;
        if(month.isAfter(last))month=last;
        LocalDate previous=month.isAfter(first)?month.minusMonths(1).atDay(1):null;
        LocalDate next=month.isBefore(last)?month.plusMonths(1).atDay(1):null;
        List<LocalDate> days=new ArrayList<>();
        for(int n=1;n<=month.lengthOfMonth();n++){
            LocalDate date=month.atDay(n);
            if(!date.isBefore(today)&&date.isBefore(through))days.add(date);
        }
        return new EventMonthPage(month,previous,next,List.copyOf(days));
    }
}
