package pl.lokos.core.commands.player;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.chat.ChatManager;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.helpers.CommandTexts;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.manager.RankSnapshot;
import pl.lokos.core.msg.*;
import pl.lokos.core.security.CoreAccess;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Jedna ścieżka doręczenia dla /msg, /r, /reply i /replay, włącznie z rewalidacją uprawnień. */
public final class PrivateMessageCommand implements BasicCommand {
    private final JavaPlugin plugin;
    private final PrivateMessageManager messages;
    private final ChatManager chat;
    private final RankManager ranks;
    private final Set<String> administrativeNodes;
    private final String chatAdminPermission;
    private final String usePermission;
    private pl.lokos.core.skins.PlayerCosmetics cosmetics;
    private pl.lokos.core.mailbox.MailboxService mailbox;
    public void setMailbox(pl.lokos.core.mailbox.MailboxService mailbox){this.mailbox=mailbox;}
    public void setCosmetics(pl.lokos.core.skins.PlayerCosmetics cosmetics){this.cosmetics=cosmetics;}

    public PrivateMessageCommand(JavaPlugin plugin,PrivateMessageManager messages,
                                 ChatManager chat,RankManager ranks,
                                 Set<String> administrativeNodes,
                                 String chatAdminPermission){
        this(plugin,messages,chat,ranks,administrativeNodes,chatAdminPermission,"core.msg.use");
    }
    public PrivateMessageCommand(JavaPlugin plugin,PrivateMessageManager messages,
                                 ChatManager chat,RankManager ranks,
                                 Set<String> administrativeNodes,
                                 String chatAdminPermission,String usePermission){
        this.plugin=plugin;this.messages=messages;this.chat=chat;this.ranks=ranks;
        this.administrativeNodes=Set.copyOf(administrativeNodes);
        this.chatAdminPermission=chatAdminPermission;
        this.usePermission=Objects.requireNonNull(usePermission);
    }
    private static String text(String command,String fallback,String... variables){
        String output=fallback
                .replace("{command}",command);
        for(int i=0;i+1<variables.length;i+=2)
            output=output.replace("{"+variables[i]+"}",variables[i+1]);
        return output;
    }
    @Override public String permission(){return usePermission;}
    /**
     * Wspólny model autoryzacji wiadomości według rang SQL.
     * Samo player.hasPermission(...) ignorowało uprawnienia zapisane w RankManager
     * i rozbiegało się z centralnym wrapperem /msg i /reply.
     */
    private boolean permitted(Player player,String permission){
        return CoreAccess.allowed(player,ranks,permission,false);
    }

    @Override public void execute(CommandSourceStack source,String[] args) {
        if(!(source.getSender() instanceof Player player)){
            Messages.error(source.getSender(),text("msg","Prywatne wiadomości są dostępne tylko w grze."));return;
        }
        if(!permitted(player,permission())){Messages.unknown(player);return;}
        if(args.length==0 || args[0].equalsIgnoreCase("pomoc")){
            CommandTexts.help(player,"msg");return;
        }
        String operation=args[0].toLowerCase(Locale.ROOT);
        switch(operation){
            case "wylacz","wyłącz","wlacz","włącz" -> {
                if(args.length!=1){Messages.usage(player,text("msg","/{command} <wlacz|wylacz>"));return;}
                boolean disabled=operation.startsWith("wy");
                save(player,messages.disable(player.getUniqueId(),disabled),disabled
                        ?text("msg","Wyłączono prywatne wiadomości.")
                        :text("msg","Włączono prywatne wiadomości."));
            }
            case "dzwiek","dźwięk" -> {
                if(args.length!=2||!(args[1].equalsIgnoreCase("wlacz")||args[1].equalsIgnoreCase("włącz")
                        ||args[1].equalsIgnoreCase("wylacz")||args[1].equalsIgnoreCase("wyłącz"))){
                    Messages.usage(player,text("msg","/{command} dzwiek <wlacz|wylacz>"));return;
                }
                boolean quiet=args[1].toLowerCase(Locale.ROOT).startsWith("wy");
                save(player,messages.quiet(player.getUniqueId(),quiet),quiet
                        ?text("msg","Wyłączono dźwięki prywatnych wiadomości.")
                        :text("msg","Włączono dźwięki prywatnych wiadomości."));
            }
            case "status" -> {
                if(args.length!=1){Messages.usage(player,text("msg","/{command} status"));return;}
                Messages.info(player,text("msg","Prywatne wiadomości: {state}","state",messages.state().disabled(player.getUniqueId())
                                ?text("msg","&#FF727FWyłączone")
                                :text("msg","&#70D6E8Włączone")));
                if(messages.state().closed())Messages.info(player,text("msg","&#FF727FAdministracja wyłączyła na razie prywatne wiadomości wszystkich graczy."));
                else if(messages.state().blocked(player.getUniqueId()))Messages.info(player,text("msg","&#FF727FAdministracja wyłączyła Ci prywatne wiadomości."));
                Messages.info(player,text("msg","Dźwięki wiadomości: {state}","state",messages.state().quiet(player.getUniqueId())
                                ?text("msg","&#FF727FWyłączone")
                                :text("msg","&#70D6E8Włączone")));
                Messages.info(player,text("msg","Ignorowanych graczy: &#FFE47A{count}","count",String.valueOf(messages.state().ignoredBy(player.getUniqueId()).size())));
            }
            case "wycisz" -> {
                if(args.length!=2){Messages.usage(player,text("msg","/{command} wycisz <nick>"));return;}
                Player target=Bukkit.getPlayerExact(args[1]);
                if(target==null){Messages.error(player,text("msg","Ten gracz musi być online."));return;}
                if(player.getUniqueId().equals(target.getUniqueId())){
                    Messages.error(player,text("msg","Nie możesz wyciszyć samego siebie."));return;
                }
                save(player,messages.ignore(player.getUniqueId(),target.getUniqueId(),
                        target.getName(),true),text("msg","Ignorujesz prywatne wiadomości od {player}.","player",target.getName()));
            }
            case "odcisz" -> {
                if(args.length!=2){Messages.usage(player,text("msg","/{command} odcisz <nick>"));return;}
                UUID target=null;
                for(var entry:messages.state().ignoredBy(player.getUniqueId()).entrySet()){
                    if(entry.getValue().equalsIgnoreCase(args[1])){
                        target=UUID.fromString(entry.getKey());break;
                    }
                }
                if(target==null){
                    Messages.unchanged(player,text("msg","Nie ignorujesz już tego gracza."));return;
                }
                save(player,messages.ignore(player.getUniqueId(),target,args[1],false),
                        text("msg","Możesz ponownie odbierać wiadomości od {player}.","player",args[1]));
            }
            case "wyciszeni","ignorowani" -> {
                if(args.length!=1){Messages.usage(player,text("msg","/{command} wyciszeni"));return;}
                var ignored=messages.state().ignoredBy(player.getUniqueId());
                Messages.title(player,text("msg","IGNOROWANI GRACZE"));
                if(ignored.isEmpty()){Messages.info(player,text("msg","Nikogo nie ignorujesz."));return;}
                ignored.values().stream().sorted(String.CASE_INSENSITIVE_ORDER).limit(30)
                        .forEach(nick->Messages.line(player,text("msg","&#A8B7C9» &#FFE47A{player}","player",nick)));
                if(ignored.size()>30)Messages.info(player,text("msg","Więcej ignorowanych: {count}.","count",String.valueOf(ignored.size()-30)));
            }
            default -> {
                if(args.length<2){Messages.usage(player,text("msg","/{command} <nick> <wiadomość>"));return;}
                Player target=Bukkit.getPlayerExact(args[0]);
                String text=String.join(" ",Arrays.copyOfRange(args,1,args.length));
                if(target==null||(cosmetics!=null&&cosmetics.hiddenFrom(player,target))){leave(player,args[0],text);return;}
                send(player,target,text);
            }
        }
    }

    /** Only /reply invokes this; the same message-delivery validation is reused. */
    public void reply(CommandSourceStack source,String[] args){
        reply(source,args,permission());
    }
    public void reply(CommandSourceStack source,String[] args,String required){
        if(!(source.getSender() instanceof Player player)){
            Messages.error(source.getSender(),text("reply","Prywatne wiadomości są dostępne tylko w grze."));
            return;
        }
        if(!permitted(player,required)){Messages.unknown(player);return;}
        if(args.length==0){Messages.usage(player,text("reply","/{command} <wiadomość>"));return;}
        UUID partner=messages.partner(player.getUniqueId());
        Player target=partner==null?null:Bukkit.getPlayer(partner);
        if(target==null){Messages.error(player,text("reply","Brak dostępnego rozmówcy do odpowiedzi."));return;}
        send(player,target,String.join(" ",args));
    }
    /** Limit of unread messages one player may leave in another player's /mailbox: 5 Gracz, 10 Premium, 15 Plus, 25 Pro. */
    static int mailboxLimit(Player sender,RankManager ranks){
        try{return pl.lokos.core.premium.PremiumBenefits.tier(sender,ranks).mailboxMessages();}
        catch(RuntimeException unknown){return pl.lokos.core.premium.PremiumTier.NONE.mailboxMessages();}
    }
    /** The recipient is offline: the message waits in their /mailbox (the same checks as for a live message). */
    private void leave(Player sender,String name,String message){
        var known=mailbox==null?null:Bukkit.getOfflinePlayerIfCached(name);
        if(known==null||(!known.hasPlayedBefore()&&!known.isOnline())){
            Messages.error(sender,text("msg","Ten gracz nie jest online, a nie znam go z serwera."));return;
        }
        UUID target=known.getUniqueId();
        String targetName=known.getName()==null?name:known.getName();
        var cfg=messages.config();
        String clean=message.replace('\n',' ').replace('\r',' ').strip();
        if(clean.isBlank()||clean.length()>cfg.maxLength()){
            Messages.error(sender,text("msg","Wiadomość musi mieć od 1 do {max} znaków.","max",String.valueOf(cfg.maxLength())));return;
        }
        if(messages.staffChecking(sender.getUniqueId())){
            Messages.info(sender,"Podczas sprawdzania możesz napisać tylko do pomocnika przez /helpop.");return;
        }
        long now=System.currentTimeMillis();
        RankSnapshot snapshot=ranks==null?RankSnapshot.empty():ranks.snapshot();
        if(ranks!=null&&snapshot.ranks().isEmpty()){
            Messages.error(sender,text("msg","Trwa wczytywanie uprawnień. Spróbuj ponownie."));return;
        }
        boolean senderOp=sender.isOp();
        boolean staffAccess=CoreAccess.allowed(senderOp,snapshot,sender.getUniqueId(),"core.msg.staff",false)
                ||PrivateMessagePolicy.isStaff(snapshot,sender.getUniqueId(),senderOp,administrativeNodes);
        var mute=chat.mute(sender.getUniqueId());
        boolean muted=mute!=null&&mute.active(now)&&!CoreAccess.allowed(senderOp,snapshot,sender.getUniqueId(),"core.chat.bypass.mute",false);
        var result=PrivateMessagePolicy.check(cfg,messages.state(),sender.getUniqueId(),target,staffAccess,
                PrivateMessagePolicy.isStaff(snapshot,target,false,administrativeNodes),muted,now,
                CoreAccess.allowed(senderOp,snapshot,sender.getUniqueId(),"core.msg.bypass.cooldown",false)
                        ?0L:messages.lastSent(sender.getUniqueId()));
        if(result!=PrivateMessagePolicy.Result.ALLOW){
            switch(result){
                case SELF -> Messages.error(sender,text("msg","Nie możesz pisać prywatnych wiadomości do siebie."));
                case DISABLED_GLOBALLY -> Messages.error(sender,text("msg","Administracja wyłączyła na razie prywatne wiadomości. Pisz na czacie, a w ważnej sprawie przez /helpop."));
                case BLOCKED_BY_STAFF -> Messages.error(sender,text("msg","Administracja wyłączyła Ci prywatne wiadomości. Jeśli to pomyłka, napisz /helpop."));
                case DISABLED_SENDER -> Messages.error(sender,text("msg","Masz wyłączone prywatne wiadomości. Użyj /msg wlacz."));
                case DISABLED_TARGET, IGNORED -> Messages.error(sender,text("msg","Ten gracz nie przyjmuje od Ciebie prywatnych wiadomości."));
                case STAFF_PROTECTED -> Messages.error(sender,text("msg","Nie możesz wysyłać prywatnych wiadomości do administracji."));
                case MUTED -> Messages.error(sender,text("msg","Masz wyciszony czat i nie możesz wysyłać wiadomości."));
                case COOLDOWN -> pl.lokos.core.helpers.WaitTime.tell(sender,"wyślesz kolejną prywatną wiadomość",
                        Math.max(1,cfg.cooldownMillis()-(now-messages.lastSent(sender.getUniqueId()))));
                default -> {}
            }
            return;
        }
        final String letter=chat.pass(sender,clean);
        if(letter==null)return;
        final int limit=mailboxLimit(sender,ranks);
        String prefix="msg:"+sender.getUniqueId().toString().replace("-","")+":";
        var repository=mailbox.repository();
        repository.countUnreadWithPrefix(target,prefix).thenCompose(waiting->{
            if(waiting>=limit)return CompletableFuture.completedFuture(-1);
            var draft=new pl.lokos.core.mailbox.MailboxEntry.Draft(pl.lokos.core.mailbox.MailboxEntry.Kind.INFO,
                    prefix+now,"Wiadomość od "+sender.getName(),letter,null,0,now+30L*24*3_600_000L);
            return mailbox.notify(target,draft).thenApply(added->added?waiting+1:-2);
        }).whenComplete((count,error)->{
            if(!plugin.isEnabled())return;
            plugin.getServer().getScheduler().runTask(plugin,()->{
                if(!sender.isOnline())return;
                if(error!=null){plugin.getLogger().warning("Nie zapisano wiadomości w skrzynce: "+error);
                    Messages.error(sender,text("msg","Nie udało się zostawić wiadomości. Spróbuj ponownie."));return;}
                if(count==-1){Messages.error(sender,text("msg","Ten gracz ma już od Ciebie {max} nieprzeczytanych wiadomości w skrzynce. Poczekaj, aż je przeczyta.","max",String.valueOf(limit)));return;}
                if(count<0){Messages.error(sender,text("msg","Nie udało się zostawić wiadomości."));return;}
                messages.delivered(sender.getUniqueId(),target,System.currentTimeMillis());
                sender.sendMessage(PrivateMessageStyle.sent(CoreSounds.packLoaded(sender),targetName,letter));
                sender.sendMessage(PrivateMessageStyle.offlineNote(targetName,count,limit));
                chime(sender,CoreSounds.MSG_SEND,0.6f);
            });
        });
    }
    private void send(Player sender,Player target,String message){
        if(messages.staffChecking(target.getUniqueId())){
            Messages.info(sender,"Ten gracz jest aktualnie sprawdzany przez administrację i nie może odbierać wiadomości prywatnych.");
            return;
        }
        if(messages.staffChecking(sender.getUniqueId())){
            Messages.info(sender,"Podczas sprawdzania możesz napisać tylko do pomocnika przez /helpop.");
            return;
        }
        if(cosmetics!=null&&cosmetics.hiddenFrom(sender,target)){
            Messages.error(sender,text("msg","Ten gracz nie jest online."));return;
        }
        if(messages.loginBlocked(target.getUniqueId())){
            Messages.error(sender,text("msg","Ten gracz jest w trakcie logowania i nie może odbierać wiadomości."));
            return;
        }
        var cfg=messages.config();
        if(message.isBlank() || message.length()>cfg.maxLength()){
            Messages.error(sender,text("msg","Wiadomość musi mieć od 1 do {max} znaków.","max",String.valueOf(cfg.maxLength())));return;
        }
        long now=System.currentTimeMillis();
        RankSnapshot snapshot=ranks==null?RankSnapshot.empty():ranks.snapshot();
        // Fail closed: nie odsłaniamy skrzynki moderatora przed wczytaniem rang z SQL.
        if(ranks!=null && snapshot.ranks().isEmpty()){
            Messages.error(sender,text("msg","Trwa wczytywanie uprawnień. Spróbuj ponownie."));return;
        }
        boolean senderOp=sender.isOp();
        boolean recipientProtected=PrivateMessagePolicy.isStaff(
                snapshot,target.getUniqueId(),target.isOp(),administrativeNodes);
        // Każdy rzeczywisty członek ekipy może pisać do wyższej rangi.
        // Zwykły gracz nadal potrzebuje jawnego prawa core.msg.staff.
        boolean staffAccess=CoreAccess.allowed(senderOp,snapshot,sender.getUniqueId(),
                "core.msg.staff",false)
                ||PrivateMessagePolicy.isStaff(snapshot,sender.getUniqueId(),
                        senderOp,administrativeNodes);
        var mute=chat.mute(sender.getUniqueId());
        boolean muted=mute!=null && mute.active(now) && !CoreAccess.allowed(
                senderOp,snapshot,sender.getUniqueId(),"core.chat.bypass.mute",false);
        var result=PrivateMessagePolicy.check(cfg,messages.state(),sender.getUniqueId(),
                target.getUniqueId(),staffAccess,recipientProtected,muted,now,
                CoreAccess.allowed(senderOp,snapshot,sender.getUniqueId(),"core.msg.bypass.cooldown",false)
                        ?0L:messages.lastSent(sender.getUniqueId()));
        if(result!=PrivateMessagePolicy.Result.ALLOW) {
            switch(result){
                case SELF -> Messages.error(sender,text("msg","Nie możesz pisać prywatnych wiadomości do siebie."));
                case DISABLED_GLOBALLY -> Messages.error(sender,text("msg","Administracja wyłączyła na razie prywatne wiadomości. Pisz na czacie, a w ważnej sprawie przez /helpop."));
                case BLOCKED_BY_STAFF -> Messages.error(sender,text("msg","Administracja wyłączyła Ci prywatne wiadomości. Jeśli to pomyłka, napisz /helpop."));
                case DISABLED_SENDER -> Messages.error(sender,text("msg","Masz wyłączone prywatne wiadomości. Użyj /{command} wlacz."));
                case DISABLED_TARGET, IGNORED -> Messages.error(sender,text("msg","Ten gracz nie przyjmuje od Ciebie prywatnych wiadomości."));
                case STAFF_PROTECTED -> Messages.error(sender,text("msg","Nie możesz wysyłać prywatnych wiadomości do administracji."));
                case MUTED -> Messages.error(sender,text("msg","Masz wyciszony czat i nie możesz wysyłać wiadomości."));
                case COOLDOWN -> pl.lokos.core.helpers.WaitTime.tell(sender,"wyślesz kolejną prywatną wiadomość",
                        Math.max(1,cfg.cooldownMillis()-(now-messages.lastSent(sender.getUniqueId()))));
                default -> {}
            }
            return;
        }
        // Nie interpretujemy kolorów, komend ani MiniMessage podanych przez gracza.
        String clean=chat.pass(sender,message.replace('\n',' ').replace('\r',' '));
        if(clean==null)return;
        // Each private message stands apart from the chat (empty line above and below).
        sender.sendMessage(net.kyori.adventure.text.Component.empty());
        sender.sendMessage(PrivateMessageStyle.sent(CoreSounds.packLoaded(sender),target.getName(),clean));
        sender.sendMessage(net.kyori.adventure.text.Component.empty());
        target.sendMessage(net.kyori.adventure.text.Component.empty());
        target.sendMessage(PrivateMessageStyle.received(CoreSounds.packLoaded(target),sender.getName(),clean));
        target.sendMessage(net.kyori.adventure.text.Component.empty());
        messages.delivered(sender.getUniqueId(),target.getUniqueId(),now);
        chime(sender,CoreSounds.MSG_SEND,0.6f);
        chime(target,CoreSounds.MSG_RECEIVE,0.9f);
    }
    /** Pack sound with a vanilla stand-in; players can switch it off with /msg dzwiek wylacz. */
    private void chime(Player player,String event,float volume){
        if(messages.state().quiet(player.getUniqueId()))return;
        try{CoreSounds.play(player,event,volume,1f);}
        catch(RuntimeException problem){plugin.getLogger().log(java.util.logging.Level.FINE,"MSG sound",problem);}
    }
    private void save(Player player,CompletableFuture<Void> operation,String success) {
        operation.whenComplete((unused,error)->{
            if(!plugin.isEnabled())return;
            plugin.getServer().getScheduler().runTask(plugin,()->{
                if(!player.isOnline())return;
                if(error!=null) {
                    if(pl.lokos.core.helpers.StateChanges.reportUnchanged(player,error))return;
                    plugin.getLogger().warning("Nie udało się zapisać MSG: "+error);
                    Messages.error(player,text("msg","Nie udało się zapisać ustawienia wiadomości."));
                } else Messages.success(player,success);
            });
        });
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args) {
        if(!(source.getSender() instanceof Player player)
                || !permitted(player,permission()))
            return List.of();
        if(args.length==2) {
            if(args[0].equalsIgnoreCase("dzwiek")||args[0].equalsIgnoreCase("dźwięk"))
                return List.of("wlacz","wylacz").stream()
                        .filter(v->v.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
            if(args[0].equalsIgnoreCase("wycisz")) {
                RankSnapshot snapshot=ranks==null?RankSnapshot.empty():ranks.snapshot();
                return Bukkit.getOnlinePlayers().stream()
                        .filter(p->!p.equals(player) && player.canSee(p))
                        .filter(p->!messages.loginBlocked(p.getUniqueId()))
                        .filter(p->cosmetics==null||!cosmetics.hiddenFrom(player,p))
                        .filter(p->(CoreAccess.allowed(player.isOp(),snapshot,player.getUniqueId(),
                                "core.msg.staff",false)
                                ||PrivateMessagePolicy.isStaff(snapshot,
                                        player.getUniqueId(),player.isOp(),administrativeNodes))
                                ||!PrivateMessagePolicy.isStaff(snapshot,p.getUniqueId(),
                                        p.isOp(),administrativeNodes))
                        .map(Player::getName).filter(name->name.toLowerCase(Locale.ROOT)
                                .startsWith(args[1].toLowerCase(Locale.ROOT))).limit(50).toList();
            }
            if(args[0].equalsIgnoreCase("odcisz"))
                return messages.state().ignoredBy(player.getUniqueId()).values().stream()
                        .filter(name->name.toLowerCase(Locale.ROOT)
                                .startsWith(args[1].toLowerCase(Locale.ROOT))).limit(50).toList();
        }
        if(args.length!=1)return List.of();
        List<String> candidates=new ArrayList<>(List.of("wlacz","wylacz","status","dzwiek",
                "wycisz","odcisz","wyciszeni","pomoc"));
        RankSnapshot snapshot=ranks==null?RankSnapshot.empty():ranks.snapshot();
        // Suggestions must agree with actual /msg delivery authorization:
        // helpers/admins can message higher staff even without an explicit node.
        boolean canStaff=CoreAccess.allowed(player.isOp(),snapshot,player.getUniqueId(),
                "core.msg.staff",false)
                ||PrivateMessagePolicy.isStaff(snapshot,player.getUniqueId(),
                        player.isOp(),administrativeNodes);
        for(Player target:Bukkit.getOnlinePlayers()){
            if(!target.equals(player) && player.canSee(target)
                    &&(cosmetics==null||!cosmetics.hiddenFrom(player,target))
                    && !messages.loginBlocked(target.getUniqueId())
                    && (canStaff || !PrivateMessagePolicy.isStaff(snapshot,
                    target.getUniqueId(),target.isOp(),administrativeNodes)))
                candidates.add(target.getName());
        }
        return candidates.stream().filter(v->v.toLowerCase(Locale.ROOT)
                .startsWith(args[0].toLowerCase(Locale.ROOT))).limit(50).toList();
    }
}
