package pl.lokos.core.backup;

import java.util.*;

/** Pure role accounting for diagnostics; no Bukkit references. */
public final class DeathRemainsRenderCounts {
    public static final String HEAD="head",LABEL="label",HITBOX="hitbox";
    private DeathRemainsRenderCounts(){}
    public static boolean duplicate(Map<String,Integer> roles){
        return roles.getOrDefault(HEAD,0)>1
                ||roles.getOrDefault(LABEL,0)>1
                ||roles.getOrDefault(HITBOX,0)>1;
    }
    public static boolean complete(Map<String,Integer> roles){
        return roles.getOrDefault(HEAD,0)==1
                &&roles.getOrDefault(LABEL,0)==1
                &&roles.getOrDefault(HITBOX,0)==1;
    }
    public static int total(Map<String,Integer> roles){
        return roles.values().stream().mapToInt(Integer::intValue).sum();
    }
}
