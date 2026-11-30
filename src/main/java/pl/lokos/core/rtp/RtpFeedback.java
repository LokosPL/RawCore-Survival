package pl.lokos.core.rtp;
import org.bukkit.entity.Player;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.manager.HudMessages;
import net.kyori.adventure.title.Title;
import java.time.Duration;
public final class RtpFeedback {
 private RtpFeedback(){}
 private static final java.util.Map<Player,Long> waitingSince=new java.util.WeakHashMap<>();
 public static void waiting(Player player){long now=System.currentTimeMillis();if(now-waitingSince.getOrDefault(player,0L)<2000)return;waitingSince.put(player,now);show(player,"ZBIERZ DRUŻYNĘ","Stańcie tutaj we dwójkę • minimum 2 osoby",0x78DDDD,0xBCF2D6);}
 /** Last member cannot launch a group RTP alone. Only remaining members are notified. */
 public static void groupTooSmall(Player player){
     if(player==null||!player.isOnline())return;
     show(player,"TELEPORT PRZERWANY",
             "Jeden z graczy opuścił strefę RTP! Wymagane minimum: 2 osoby.",
             0xFF768B,0xFFD296);
     player.playSound(player.getLocation(),org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS,0.85f,0.72f);
 }
 public static void cancelled(Player player){cancelled(player,"");}
 public static void cancelled(Player player,String reason){show(player,"TELEPORT PRZERWANY",cancellationMessage(reason),0xFF929E,0xFFD296);}
 public static String cancellationMessage(String reason){
     String why=reason==null?"":reason.toLowerCase(java.util.Locale.ROOT);
     return why.contains("obrażenia")?"Otrzymano obrażenia • spróbuj ponownie"
        :why.contains("skład")||why.contains("uczestnika")?"Grupa się rozdzieliła • zbierzcie się ponownie"
        :why.contains("bezpiecz")||why.contains("teren")||why.contains("granic")?"Brak bezpiecznego celu • spróbuj ponownie"
        :why.contains("obszar")||why.contains("podróżować")?"Opuszczono obszar losowego teleportu"
        :"Podróż niedostępna • spróbuj ponownie";
 }
 private static void show(Player player,String title,String subtitle,int from,int to){player.showTitle(Title.title(Colors.color(HudMessages.gradient(title,from,to)),Colors.color("&#D1DAE5"+subtitle),Title.Times.times(Duration.ofMillis(180),Duration.ofMillis(2300),Duration.ofMillis(350))));}
}
