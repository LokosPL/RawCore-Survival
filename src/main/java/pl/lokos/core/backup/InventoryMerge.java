package pl.lokos.core.backup;

import java.util.function.Predicate;

/** Puts a saved inventory into the one the player has now: the same slot when it is free, otherwise any free storage slot. */
final class InventoryMerge {
    private InventoryMerge(){}
    /**
     * Sections: storage, armor, extra. {@code now} is changed in place. False means there is no room for everything,
     * and then the caller must not use {@code now}.
     */
    static <T> boolean into(T[][] now,T[][] saved,Predicate<T> empty){
        if(now.length!=3||saved.length!=3)return false;
        java.util.List<T> homeless=new java.util.ArrayList<>();
        for(int section=0;section<3;section++)for(int slot=0;slot<saved[section].length;slot++){
            T item=saved[section][slot];
            if(empty.test(item))continue;
            if(slot<now[section].length&&empty.test(now[section][slot]))now[section][slot]=item;
            else homeless.add(item);
        }
        int free=0;
        for(T item:homeless){
            while(free<now[0].length&&!empty.test(now[0][free]))free++;
            if(free>=now[0].length)return false;
            now[0][free]=item;
        }
        return true;
    }
}
