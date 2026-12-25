package pl.lokos.core.chat;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Signs and names given in an anvil follow the same rules as the chat: a covered fragment, never a lost sign. */
public final class WrittenContentListener implements Listener {
    private final ChatManager chats;
    private final ContentWatch watch;
    public WrittenContentListener(ChatManager chats,ContentWatch watch){this.chats=chats;this.watch=watch;}
    private static String plain(Component line){return line==null?"":PlainTextComponentSerializer.plainText().serialize(line);}

    /** The lines as they may stay, or null when nothing changes. An address split between lines covers all of them. */
    static List<String> sign(List<String> lines,java.util.function.Function<String,ChatContentFilter.Clean> rule){
        List<String> out=new ArrayList<>();boolean changed=false;
        for(String line:lines){var clean=rule.apply(line);changed|=clean.changed();out.add(clean.text());}
        if(!changed&&(rule.apply(String.join("",lines)).advertising()||rule.apply(String.join(" ",lines)).advertising())){
            out.replaceAll(line->line.isBlank()?line:ChatContentFilter.COVER);changed=true;
        }
        return changed?out:null;
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void sign(SignChangeEvent event){
        List<String> lines=new ArrayList<>();
        for(Component line:event.lines())lines.add(plain(line));
        Player player=event.getPlayer();
        List<String> clean=sign(lines,line->chats.clean(player.getUniqueId(),line));
        if(clean==null)return;
        if(watch.pass(player,String.join(" ",lines))==null){event.setCancelled(true);return;}
        for(int i=0;i<clean.size();i++)if(!clean.get(i).equals(lines.get(i)))event.line(i,Component.text(clean.get(i)));
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void name(PrepareAnvilEvent event){
        var result=event.getResult();String typed=event.getView().getRenameText();
        if(result==null||typed==null||typed.isBlank()||!result.hasItemMeta()||!(event.getView().getPlayer() instanceof Player player))return;
        var clean=chats.clean(player.getUniqueId(),typed);
        if(!clean.changed())return;
        var meta=result.getItemMeta();
        if(!plain(meta.displayName()).equals(typed))return; // Core's own item keeps its name; only a typed one is covered.
        meta.displayName(Component.text(clean.text()));
        result.setItemMeta(meta);event.setResult(result);
    }
    @EventHandler public void quit(PlayerQuitEvent event){watch.leave(event.getPlayer().getUniqueId());}
}
