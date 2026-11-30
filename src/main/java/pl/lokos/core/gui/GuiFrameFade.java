package pl.lokos.core.gui;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

/** Compare-and-restore: a renderer's newer value always wins over an opening frame. */
final class GuiFrameFade<T> {
    private record Cell<T>(T original,T displayed){}
    private final Map<Integer,Cell<T>> cells=new LinkedHashMap<>();
    private boolean stopped;

    GuiFrameFade(Map<Integer,T> original){
        original.forEach((slot,value)->cells.put(slot,new Cell<>(value,value)));
    }

    void frame(IntFunction<T> read,BiConsumer<Integer,T> write,UnaryOperator<T> appearance){
        frame(read,write,(slot,value)->appearance.apply(value));
    }

    void frame(IntFunction<T> read,BiConsumer<Integer,T> write,BiFunction<Integer,T,T> appearance){
        if(stopped)return;
        var it=cells.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();var cell=entry.getValue();
            if(!Objects.equals(read.apply(entry.getKey()),cell.displayed())){it.remove();continue;}
            T next=appearance.apply(entry.getKey(),cell.original());
            write.accept(entry.getKey(),next);
            entry.setValue(new Cell<>(cell.original(),next));
        }
    }

    void stop(IntFunction<T> read,BiConsumer<Integer,T> write){
        if(stopped)return;
        stopped=true;
        cells.forEach((slot,cell)->{
            if(Objects.equals(read.apply(slot),cell.displayed()))write.accept(slot,cell.original());
        });
        cells.clear();
    }
}
