package pl.lokos.core.quests;

import java.util.function.BooleanSupplier;

/** A verified local mastery trophy is an alternative point of presence, never an auth/combat bypass. */
final class TimberTraderAccess {
    private TimberTraderAccess(){}
    static boolean permitted(boolean allowed,BooleanSupplier localTrophy,BooleanSupplier liveNpc){
        return allowed&&(localTrophy.getAsBoolean()||liveNpc.getAsBoolean());
    }
}
