package pl.lokos.core.chat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Literal player messages by default. Only authenticated Minecraft operators
 * (Bukkit OP flag, sampled on the main thread) may use & palette/styles and
 * explicit &#RRGGBB or #RRGGBB codes. Unlike Colors.color(), no server
 * branding/palette migration is applied to text written by players.
 */
public final class OperatorChatFormatting {
    private static final Pattern HEX=Pattern.compile("(?i)(?:&)?#([0-9a-f]{6})(?![0-9a-f])");
    private static final LegacyComponentSerializer LEGACY=LegacyComponentSerializer.builder()
            .character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private OperatorChatFormatting(){}

    public static Component render(String input,boolean isMinecraftOperator){
        String raw=input==null?"":input;
        if(!isMinecraftOperator)return Component.text(raw,NamedTextColor.WHITE);
        StringBuilder out=new StringBuilder();
        Matcher matcher=HEX.matcher(raw);
        while(matcher.find()){
            StringBuilder hex=new StringBuilder("&x");
            for(char digit:matcher.group(1).toCharArray())hex.append('&').append(digit);
            matcher.appendReplacement(out,Matcher.quoteReplacement(hex.toString()));
        }
        matcher.appendTail(out);
        return Component.text("",NamedTextColor.WHITE).append(LEGACY.deserialize(out.toString()));
    }
}
