package pl.lokos.core.listeners.commands;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import pl.lokos.core.registry.CommandCatalog;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import pl.lokos.core.security.CorePermissionAliases;
import pl.lokos.core.security.CommandVisibilityPolicy;

import java.util.*;

/**
 * Ukrywa w podpowiedziach oraz blokuje ręczne wpisanie komend Core bez dostępu.
 * Paper/Brigadier odfiltrowuje również polecenia innych pluginów według ich wymagań.
 */
public final class CoreCommandVisibilityListener implements Listener {
    private final Map<String, String> rootPermissions;
    private volatile pl.lokos.core.events.EventManager activeEvents;
    private volatile java.util.function.Predicate<java.util.UUID> inStaffCheck=id->false;
    public void setStaffChecks(java.util.function.Predicate<java.util.UUID> checking){
        inStaffCheck=checking==null?id->false:checking;
    }
    public void setEvents(pl.lokos.core.events.EventManager events){this.activeEvents=events;}
    private boolean inactiveEventCommand(String root){
        pl.lokos.core.events.EventType type=pl.lokos.core.events.EventType.parse(
                root.startsWith("core:")?root.substring(5):root);
        return type!=null&&activeEvents!=null&&activeEvents.owner(type).active()!=type;
    }
    private final RankManager ranks;
    private final Set<String> adminNodes;
    private final pl.lokos.core.registry.CommandCatalog modules;

    public CoreCommandVisibilityListener(CommandCatalog config, RankManager ranks) {
        this(config,ranks,null);
    }
    public CoreCommandVisibilityListener(CommandCatalog config, RankManager ranks,
                                         pl.lokos.core.registry.CommandCatalog modules) {
        Map<String, String> nodes=new HashMap<>();
        register(nodes,"core",config.core());
        register(nodes,"ranga",config.ranga());
        register(nodes,"region",config.region());
        register(nodes,"lokalizacje",config.lokalizacje());
        register(nodes,"chat",config.chat());
        register(nodes,"msg",config.msg());
        register(nodes,"reply",config.reply());
        register(nodes,"tp",config.tp());register(nodes,"vanish",config.vanish());
        register(nodes,"helpop",config.helpop());register(nodes,"gamemode",config.gamemode());
        register(nodes,"fly",config.fly());register(nodes,"broadcast",config.broadcast());
        register(nodes,"inventoryopen",config.inventoryopen());register(nodes,"speed",config.speed());
        register(nodes,"przedmiot",config.przedmiot());
        register(nodes,"antycheat",config.antycheat());
        register(nodes,"event",config.event());
        // Publiczne /event; zarządzanie nadal chronione w EventAdminCommand.
        if(config.event().enabled()){
            nodes.put("event","core.event.info");
            nodes.put("core:event","core.event.info");
        }
        register(nodes,"eventy",config.eventy());
        register(nodes,"crafting",config.crafting());
        register(nodes,"skrzynia",config.skrzynia());
        register(nodes,"skrzynie",config.skrzynie());
        register(nodes,"klucze",config.klucze());
        register(nodes,"granica",config.granica());
        if(modules==null){
            for(pl.lokos.core.events.EventType type:pl.lokos.core.events.EventType.values()){
                nodes.put(type.id(),"core.event.info");
                nodes.put("core:"+type.id(),"core.event.info");
            }
            for(String name:List.of("authadmin","discordauth"))
                nodes.put(name,"core.auth.admin");
            nodes.put("spawn","core.spawn");
            nodes.put("core:spawn","core.spawn");
            for(String root:List.of("ban","unban","banlist","bany")){
                nodes.put(root,"core.moderation.ban");
                nodes.put("core:"+root,"core.moderation.ban");
            }
            for(String name:List.of("whitelist","bialalista","wl","core:whitelist",
                    "core:bialalista","core:wl"))
                nodes.put(name,"core.whitelist.admin");
        }else{
            for(String id:modules.identifiers()){
                var module=modules.get(id);
                if(module==null||!module.enabled())continue;
                String required=module.permission();
                java.util.List<String> labels=new java.util.ArrayList<>(module.aliases());
                labels.add(module.name());
                for(String label:labels){
                    String normalized=label.toLowerCase(Locale.ROOT);
                    nodes.put(normalized,required);
                    nodes.put("core:"+normalized,required);
                }
            }
        }
        this.rootPermissions=Map.copyOf(nodes);
        this.adminNodes=Set.of(config.core().permission(),config.ranga().permission(),
                config.region().permission(),"core.whitelist.admin",config.chat().permission(),
                config.tp().permission(),config.vanish().permission(),config.gamemode().permission(),
                config.fly().permission(),config.broadcast().permission(),
                config.inventoryopen().permission(),config.speed().permission(),
                config.przedmiot().permission(),config.antycheat().permission(),
                config.event().permission(),config.skrzynia().permission(),config.granica().permission(),
                "core.auth.admin","core.moderation.ban");
        this.modules=modules;
        this.ranks=ranks;
    }

    private static void register(Map<String,String> nodes,String primary,CommandCatalog.Definition entry){
        if(!entry.enabled())return;
        nodes.put(primary.toLowerCase(Locale.ROOT),entry.permission());
        nodes.put("core:"+primary.toLowerCase(Locale.ROOT),entry.permission());
        for(String alias:entry.aliases()){
            String normalized=alias.toLowerCase(Locale.ROOT);
            nodes.put(normalized,entry.permission());
            nodes.put("core:"+normalized,entry.permission());
        }
    }

    public Map<String,String> registeredRoots(){return rootPermissions;}

    public static boolean allowed(Player player,RankManager ranks,String permission) {
        return CoreAccess.allowed(player,ranks,permission,false);
    }

    private boolean canUse(Player player,String permission){
        // Paczka and the mailbox are open to everyone (the command wrapper already says so); older rank configs lack their nodes.
        if("core.commands.paczka".equals(permission)||"core.commands.mailbox".equals(permission))return true;
        // MSG jest publiczne domyślnie, a odrębne uprawnienia Core chronią administrację.
        if(modules!=null){
            for(String id:modules.identifiers()){
                var module=modules.get(id);
                if(!module.permission().equals(permission))continue;
                // Anticheat zachowuje osobne prawo do samych alertow.
                if(id.equals("antycheat"))continue;
                return CoreAccess.allowed(player,ranks,permission,modules.administrative(id));
            }
        }
        String legacy=CorePermissionAliases.legacy(permission);
        if("core.msg.use".equals(legacy))
            return player.hasPermission(permission)||player.hasPermission(legacy);
        if("core.helpop.use".equals(legacy)||"core.event.info".equals(legacy))return true;
        if("core.antycheat.admin".equals(legacy))
            return CoreAccess.allowed(player,ranks,permission,true)
                    || CoreAccess.allowed(player,ranks,"core.antycheat.alerts",false)
                    || CoreAccess.allowed(player,ranks,"core.antycheat.view",false)
                    || CoreAccess.allowed(player,ranks,"core.antycheat.punish",false);
        return CoreAccess.allowed(player,ranks,permission,adminNodes.contains(permission));
    }

    /** Pozwala widzieć w TAB i wpisywać komendy spoza Core (vanilla, inne pluginy). */
    public static final String EXTERNAL_PERMISSION="core.commands.zewnetrzne";

    /**
     * Native ban commands (vanilla /ban, /ban-ip, /pardon…, also with minecraft:/bukkit: prefixes) write the vanilla
     * ban list and skip Core's SQL bans, history, appeals and Discord. Bans exist only as /ac ban, so these never run,
     * not even for an operator or the console, and are never offered in TAB.
     */
    private static final Set<String> NATIVE_BANS=Set.of("ban","ban-ip","banip","pardon","pardon-ip","unban","tempban","banlist");
    public static boolean nativeBan(String command){
        String name=command==null?"":command.toLowerCase(Locale.ROOT);
        int colon=name.indexOf(':');
        if(colon>=0){
            String space=name.substring(0,colon);
            if(!space.equals("minecraft")&&!space.equals("bukkit")&&!space.equals("paper"))return false;
            name=name.substring(colon+1);
        }
        return NATIVE_BANS.contains(name);
    }
    private static final String BAN_HELP="Ta komenda nie działa. Bany tylko przez &#FFE47A/ac ban <nick> [czas] <powód>&#BBC8D7, zdjęcie: &#FFE47A/ac unban <nick>&#BBC8D7, lista: &#FFE47A/ac bany&#BBC8D7.";

    @EventHandler(priority=EventPriority.LOWEST)
    public void console(org.bukkit.event.server.ServerCommandEvent event){
        String raw=event.getCommand()==null?"":event.getCommand().strip();
        if(raw.startsWith("/"))raw=raw.substring(1);
        if(!nativeBan(raw.split("\\s+",2)[0]))return;
        event.setCancelled(true);
        Messages.info(event.getSender(),BAN_HELP);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void send(PlayerCommandSendEvent event){
        Player player=event.getPlayer();
        event.getCommands().removeIf(CoreCommandVisibilityListener::nativeBan);
        // OP must see the original Paper/Brigadier command tree, including
        // vanilla, Bukkit, other plugins and explicitly permitted Core commands.
        // Filtering here used to hide commands despite full operator access.
        if(player.isOp()){
            // This contextual command is not available outside a staff check,
            // even to an operator. All other server-owned commands remain visible.
            if(!inStaffCheck.test(player.getUniqueId()))
                event.getCommands().removeIf(command->
                        command.equalsIgnoreCase("przyznaje")||
                        command.equalsIgnoreCase("core:przyznaje"));
            return;
        }
        boolean technicalAdmin=CoreAccess.admin(player,ranks,"core.admin");
        boolean external=technicalAdmin||player.hasPermission(EXTERNAL_PERMISSION);
        event.getCommands().removeIf(command -> {
            String root=command.toLowerCase(Locale.ROOT);
            String required=rootPermissions.get(root);
            if(root.equals("przyznaje")&&!inStaffCheck.test(player.getUniqueId()))return true;
            // Zarejestrowane komendy Core mają pierwszeństwo przed blacklistą
            // vanilla (/tp i /gamemode były na niej jeszcze przed ich wdrożeniem).
            // Alias z namespace nie powinien zaśmiecać TAB-u. Nie ingerujemy
            // w inne namespace (vanilla/Paper/inne pluginy).
            if(CommandVisibilityPolicy.pluginNamespace(root))return true;
            if(inactiveEventCommand(root))return true;
            if(required!=null)return !canUse(player,required);
            // Gracz widzi w TAB tylko komendy Core. Komendy vanilla i innych pluginów
            // zobaczy administracja albo ktoś z core.commands.zewnetrzne.
            return !external;
        });
    }

    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void manual(PlayerCommandPreprocessEvent event){
        String raw=event.getMessage();
        if(raw==null || !raw.startsWith("/"))return;
        String command=raw.substring(1).split("\\s+",2)[0].toLowerCase(Locale.ROOT);
        if(nativeBan(command)){
            event.setCancelled(true);
            Player player=event.getPlayer();
            boolean staff=player.isOp()||CoreAccess.allowed(player,ranks,"core.antycheat.punish",false)
                    ||CoreAccess.admin(player,ranks,"core.admin");
            if(staff)Messages.info(player,BAN_HELP);else Messages.unknown(player);
            return;
        }
        // Players type /help out of habit: it opens the server's own guide instead of Bukkit's list.
        if((command.equals("help")||command.equals("?"))&&!CoreAccess.admin(event.getPlayer(),ranks,"core.admin")
                &&!event.getPlayer().hasPermission(EXTERNAL_PERMISSION)){
            event.setMessage("/pomoc"+raw.substring(1+command.length()));
            command="pomoc";
        }
        String required=rootPermissions.get(command);
        if(command.equals("przyznaje")&&!inStaffCheck.test(event.getPlayer().getUniqueId())){
            event.setCancelled(true);
            Messages.unknown(event.getPlayer());
            return;
        }
        Player player=event.getPlayer();
        boolean forbidden;
        if(required!=null)forbidden=!canUse(player,required);
        else forbidden=(CommandVisibilityPolicy.hideFromUnprivileged(command)||command.contains(":"))
                && !CoreAccess.admin(player,ranks,"core.admin")&&!player.hasPermission(EXTERNAL_PERMISSION);
        if(!forbidden&&inactiveEventCommand(command))forbidden=true;
        if(!forbidden)return;
        event.setCancelled(true);
        Messages.unknown(player);
    }
}
