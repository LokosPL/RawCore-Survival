package pl.lokos.core.chat;
import java.net.URI;
import java.util.regex.Pattern;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.event.*;
import net.kyori.adventure.text.format.TextColor;
public final class ChatLinks {
 private ChatLinks(){}
 private static final Pattern LINK=Pattern.compile("(?i)(?:https?://|www\\.)[^\\s<>]+|(?<![\\w@])[a-z0-9][a-z0-9.-]*\\.(?:pl|com|net|org|gg|eu|io)(?:/[^\\s<>]*)?");
 public static Component render(Component text,boolean allowed){
  if(!allowed)return text;
  return text.replaceText(TextReplacementConfig.builder().match(LINK).replacement((match,builder)->{
   String raw=match.group(),clean=raw.replaceAll("[.,;:!?)]+$","");String address=clean.matches("(?i)^https?://.*")?clean:"https://"+clean;
   try{URI uri=URI.create(address);if(uri.getHost()==null||uri.getUserInfo()!=null||!java.util.Set.of("https","http").contains(uri.getScheme().toLowerCase(java.util.Locale.ROOT)))return builder;}
   catch(IllegalArgumentException invalid){return builder;}
   return Component.text(clean,TextColor.color(0x9CF2FF)).clickEvent(ClickEvent.openUrl(address)).hoverEvent(HoverEvent.showText(pl.lokos.core.helpers.Colors.color("&7Otwórz stronę&8: &b"+clean))).append(Component.text(raw.substring(clean.length())));
  }).build());
 }
}
