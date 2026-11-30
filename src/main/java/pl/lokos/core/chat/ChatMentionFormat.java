package pl.lokos.core.chat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A mention is the viewer's nickname written as a whole word, with or without "@" ("LokosPL", "lokospl" or
 * "@LokosPL"). Only that viewer sees it highlighted, always shown as a green "@LokosPL". Three-letter nicknames
 * must match the exact letter case, so a player called "Kot" is not pinged by every "kot" in chat.
 */
public final class ChatMentionFormat {
    private ChatMentionFormat(){}
    static final TextColor GREEN=TextColor.color(0x55FF55);
    /** Patterns are rebuilt for every chat line otherwise; the set of online names is small. */
    private static final Map<String,Pattern> PATTERNS=new ConcurrentHashMap<>();
    public static boolean mentions(String text,String nickname){
        if(text==null||nickname==null||nickname.isBlank())return false;
        return matcher(text,nickname).find();
    }
    static Pattern pattern(String nickname){
        return PATTERNS.computeIfAbsent(nickname,name->{
            String body="(?<![A-Za-z0-9_@])@?"+Pattern.quote(name)+"(?![A-Za-z0-9_])";
            return name.length()<=3?Pattern.compile(body):Pattern.compile(body,Pattern.CASE_INSENSITIVE);
        });
    }
    private static Matcher matcher(String text,String nickname){
        if(PATTERNS.size()>2048)PATTERNS.clear();
        return pattern(nickname).matcher(text);
    }
    public static Component render(String raw,boolean isOperator,String viewerName){
        if(viewerName==null||viewerName.isBlank())
            return OperatorChatFormatting.render(raw,isOperator);
        Matcher found=matcher(raw,viewerName);
        if(!found.find())return OperatorChatFormatting.render(raw,isOperator);
        Component result=Component.empty();
        int previous=0;
        do{
            result=result.append(OperatorChatFormatting.render(
                    raw.substring(previous,found.start()),isOperator));
            result=result.append(Component.text("@"+viewerName,GREEN));
            previous=found.end();
        }while(found.find());
        return result.append(OperatorChatFormatting.render(
                raw.substring(previous),isOperator));
    }
}
