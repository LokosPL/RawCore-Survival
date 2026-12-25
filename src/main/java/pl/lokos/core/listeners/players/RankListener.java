package pl.lokos.core.listeners.players;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import pl.lokos.core.config.CoreConfig;
import pl.lokos.core.chat.OperatorChatFormatting;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.RankFormatting;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.manager.RankSnapshot;
import pl.lokos.core.manager.RankVisualManager;

import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Predicate;

public final class RankListener implements Listener {
    private final RankManager ranks;
    private final RankVisualManager visuals;
    private volatile CoreConfig.Ranks config;
    private volatile BiFunction<UUID,UUID,String> relationSuffix=(viewer,sender)->"";
    private volatile Predicate<UUID> loginBlocked=id->false;
    /** Main-thread OP cache, never calls Player.isOp() from AsyncChatEvent. */
    private volatile Predicate<UUID> linkAccess=id->false;
    public void setLinkAccess(Predicate<UUID> links){linkAccess=java.util.Objects.requireNonNull(links);}
    private volatile Predicate<UUID> operatorChatAccess=id->false;
    private volatile java.util.function.Function<UUID,Component> passHover=id->Component.empty();
    private volatile java.util.function.Function<UUID,String> passSuffix=id->"";
    public void setPassSuffix(java.util.function.Function<UUID,String> suffix){
        passSuffix=java.util.Objects.requireNonNull(suffix);
    }
    private volatile java.util.function.Function<UUID,Component> questPrefix=id->Component.empty();
    private volatile java.util.function.Predicate<UUID> discoNick=id->false;
    /** Disco nick: gradient nicku na czacie (wyłącznie wizualny). */
    public void setDiscoNick(java.util.function.Predicate<UUID> predicate){discoNick=java.util.Objects.requireNonNull(predicate);}
    public void setQuestPrefix(java.util.function.Function<UUID,Component> prefix){questPrefix=java.util.Objects.requireNonNull(prefix);}
    /** Pass tier and chosen chat mastery as icons before the nick (replaces the old "[Mistrz …]" text). */
    private volatile java.util.function.Function<UUID,pl.lokos.core.chat.PlayerBadges.Set> badges=null;
    public void setBadges(java.util.function.Function<UUID,pl.lokos.core.chat.PlayerBadges.Set> source){badges=java.util.Objects.requireNonNull(source);}
    private volatile java.util.function.Function<UUID,Component> questHover=id->Component.empty();
    public void setQuestHover(java.util.function.Function<UUID,Component> hover){questHover=java.util.Objects.requireNonNull(hover);}
    public void setPassHover(java.util.function.Function<UUID,Component> hover){passHover=java.util.Objects.requireNonNull(hover);}
    private pl.lokos.core.skins.PlayerCosmetics cosmetics;
    public void setCosmetics(pl.lokos.core.skins.PlayerCosmetics cosmetics){this.cosmetics=cosmetics;}

    public RankListener(RankManager ranks, RankVisualManager visuals, CoreConfig.Ranks config) {
        this.ranks = ranks;
        this.visuals = visuals;
        this.config = config;
    }

    public void setOperatorChatAccess(Predicate<UUID> operatorChatAccess){
        this.operatorChatAccess=java.util.Objects.requireNonNull(operatorChatAccess);
    }

    public void setRelationSuffix(BiFunction<UUID,UUID,String> relationSuffix) {
        this.relationSuffix=java.util.Objects.requireNonNull(relationSuffix);
    }

    public void setLoginBlocked(Predicate<UUID> blocked) {
        this.loginBlocked=java.util.Objects.requireNonNull(blocked);
    }

    /** Bezpieczna podmiana wyglądu czatu podczas /core przeladuj. */
    public void applySettings(CoreConfig.Ranks next) {
        this.config = java.util.Objects.requireNonNull(next);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void join(PlayerJoinEvent event) {
        ranks.apply(event.getPlayer());
        ranks.syncJoin(event.getPlayer());
        UUID playerId=event.getPlayer().getUniqueId();
        RankSnapshot.Rank rank = ranks.snapshot().visibleRank(playerId);
        boolean blocked=loginBlocked.test(playerId);
        String message = rank == null ? null : rank.joinMessage();
        if (blocked || cosmetics!=null&&cosmetics.incognito(playerId)
                || message == null || message.isBlank()) {
            event.joinMessage(null);
        } else {
            event.joinMessage(Colors.color(message
                    .replace("{nick}", event.getPlayer().getName())
                    .replace("{player}", event.getPlayer().getName())
                    .replace("{ranga}", rank.name())));
        }
        if(!blocked&&event.getPlayer().hasPlayedBefore()&&config.welcomeEnabled()) {
            var player=event.getPlayer();
            var title=Colors.color(config.welcomeTitle().replace("{nick}",player.getName()));
            String subtitle=java.util.stream.Stream.of(config.welcomeDescription(),config.welcomeHints())
                    .filter(line->!line.isBlank()).collect(java.util.stream.Collectors.joining(" &#687A8C• "));
            player.showTitle(net.kyori.adventure.title.Title.title(title,Colors.color(subtitle),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(250),
                            java.time.Duration.ofSeconds(4),java.time.Duration.ofMillis(750))));
        }
        visuals.refresh();
    }

    @EventHandler
    public void changeWorld(PlayerChangedWorldEvent event) {
        // Zmiana świata nie może pozostawić starego attachmentu uprawnień Core.
        ranks.apply(event.getPlayer());
        visuals.refresh();
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        ranks.leave(event.getPlayer());
        event.quitMessage(null);
    }

    private volatile java.util.function.Function<UUID,String> voice=id->"";
    /** One line about the voice mod of a player, "" for nothing. */
    public void setVoice(java.util.function.Function<UUID,String> line){voice=java.util.Objects.requireNonNull(line);}
    private volatile java.util.function.Function<UUID,String> account=id->"";
    /** One line about the Minecraft account of a player (premium or not), "" for nothing. */
    public void setAccount(java.util.function.Function<UUID,String> line){account=java.util.Objects.requireNonNull(line);}
    public Component hover(UUID player){
        if(cosmetics!=null&&cosmetics.incognito(player))return Component.empty();
        var rank=ranks.snapshot().forPlayer(player);
        boolean staff=rank!=null&&java.util.Set.of("wlasciciel","właściciel","owner","admin").contains(rank.name().toLowerCase(java.util.Locale.ROOT));
        String line=java.util.stream.Stream.of(account.apply(player),voice.apply(player)).filter(text->text!=null&&!text.isEmpty())
                .collect(java.util.stream.Collectors.joining("\n"));
        return pl.lokos.core.quests.QuestChat.combine(pl.lokos.core.quests.QuestChat.combine(staff?Component.empty():passHover.apply(player),questHover.apply(player)),
                line.isEmpty()?Component.empty():Colors.color(line));
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void chat(AsyncChatEvent event) {
        // Zablokowani gracze nie widzą publicznego chatu do czasu auth.
        event.viewers().removeIf(viewer->viewer instanceof Player player
                &&loginBlocked.test(player.getUniqueId()));
        // Renderer korzysta z immutable snapshot i nie wywoluje Bukkit API na workerze.
        RankSnapshot snapshot = ranks.snapshot();
        RankSnapshot.Rank rank = snapshot.visibleRank(event.getPlayer().getUniqueId());
        String prefix = rank == null ? config.defaultPrefix() : rank.prefix();
        // Public chat shows an optional earned mastery prefix, rank and nick. Pass titles and
        // plot relations belong in TAB/nameplates and must not trail chat names.
        // Gracz ma na czacie odrębny, jaśniejszy gradient z ustalonego wzoru.
        String chatPrefix=rank==null||"gracz".equalsIgnoreCase(rank.name())
                ?"&#9CA3AFG&#A3A9B5r&#AAB0BBa&#B1B6C1c&#B8BDC7z":prefix;
        Component rankText = Colors.color(RankFormatting.styledPrefix(chatPrefix,0));

        var look=cosmetics==null?null:cosmetics.look(event.getPlayer().getUniqueId());
        boolean anonymous=cosmetics!=null&&cosmetics.incognito(event.getPlayer().getUniqueId());
        String nick=anonymous?look.alias():event.getPlayer().getName();
        boolean canUseChatColors=operatorChatAccess.test(event.getPlayer().getUniqueId());
        Component passTitle=hover(event.getPlayer().getUniqueId());
        Component nickText=pl.lokos.core.skins.NicknameGradient.render(nick,
                look!=null&&cosmetics.canChooseColor(event.getPlayer().getUniqueId())?look.color():"#FAFAF7");
        if(!anonymous&&discoNick.test(event.getPlayer().getUniqueId()))
            nickText=Colors.color(pl.lokos.core.cosmetics.DiscoNick.format(nick,(int)(System.currentTimeMillis()/250L%60)));
        if(!anonymous&&!passTitle.equals(Component.empty()))nickText=nickText.hoverEvent(
                net.kyori.adventure.text.event.HoverEvent.showText(passTitle));
        final Component renderedNick=nickText;
        var badgeSource=badges;
        pl.lokos.core.chat.PlayerBadges.Set badgeSetValue;
        try{badgeSetValue=anonymous||badgeSource==null?pl.lokos.core.chat.PlayerBadges.Set.EMPTY:badgeSource.apply(event.getPlayer().getUniqueId());}
        catch(RuntimeException unavailable){badgeSetValue=pl.lokos.core.chat.PlayerBadges.Set.EMPTY;}
        final pl.lokos.core.chat.PlayerBadges.Set badgeSet=badgeSetValue==null?pl.lokos.core.chat.PlayerBadges.Set.EMPTY:badgeSetValue;
        // With icons wired, the text "[Mistrz …]" prefix is replaced by the mastery icon before the nick.
        final Component masteryPrefix=anonymous||badgeSource!=null?Component.empty():questPrefix.apply(event.getPlayer().getUniqueId());
        boolean clickableLinks=linkAccess.test(event.getPlayer().getUniqueId());
        // Once per message, not once per reader.
        final var iconHover=badgeSet.empty()?null:net.kyori.adventure.text.event.HoverEvent.showText(Colors.color(String.join("\n",
                pl.lokos.core.chat.PlayerBadges.explain(badgeSet))));
        // Keep the ORIGINAL chat layout and colours. Only suffixes after
        // the nickname were removed; incognito and the usual separators stay.
        // Badges lead the line like a prefix: [icons] Rank » Nick: message (cleaner than between » and the nick).
        event.renderer((sender, displayName, message, viewer) ->
                (badgeSet.empty()?Component.empty():pl.lokos.core.chat.PlayerBadges.icons(badgeSet,
                        viewer instanceof Player iconViewer&&pl.lokos.core.gui.CoreSounds.packLoaded(iconViewer),-1)
                        .hoverEvent(iconHover)
                        .append(Colors.color(" &#687A8Cx ")))
                .append(masteryPrefix).append(rankText).append(anonymous
                        ?Colors.color("&#FFAA42[INCOGNITO] "):Component.empty())
                        .append(Colors.color("&#687A8C» "))
                        .append(renderedNick)
                        .append(Colors.color(" &#888888: &#FAFAF7"))
                        .append(pl.lokos.core.chat.ChatEmotes.apply(pl.lokos.core.chat.ChatLinks.render(pl.lokos.core.chat.ChatMentionFormat.render(
                                PlainTextComponentSerializer.plainText().serialize(message),
                                canUseChatColors,viewer instanceof Player p?p.getName():null),clickableLinks),
                                viewer instanceof Player packViewer&&pl.lokos.core.gui.CoreSounds.packLoaded(packViewer))));
    }
}
