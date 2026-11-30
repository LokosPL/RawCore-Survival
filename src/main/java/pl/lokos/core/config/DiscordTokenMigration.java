package pl.lokos.core.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Collapses every historical Discord configuration variant to the single
 * supported public setting: {"token":"..."}. No secret is logged.
 */
public final class DiscordTokenMigration {
    private DiscordTokenMigration(){}

    public static void migrate(JsonObject json){
        if(json==null)return;

        String token=string(json.get("token"));
        if(token.isBlank()){
            String legacy=string(json.get("tokenEnv"));
            if(looksLikeBotToken(legacy))token=legacy;
        }

        java.util.List<String> keys=new java.util.ArrayList<>();
        for(var entry:json.entrySet())keys.add(entry.getKey());
        for(String key:keys)json.remove(key);
        json.addProperty("token",token);
    }

    private static String string(JsonElement value){
        if(value==null||value.isJsonNull()||!value.isJsonPrimitive()
                ||!value.getAsJsonPrimitive().isString())return "";
        return value.getAsString().strip();
    }

    private static boolean looksLikeBotToken(String value){
        return value!=null&&value.length()>=20&&value.length()<=256
                &&value.contains(".")&&value.matches("[A-Za-z0-9._-]+");
    }
}
