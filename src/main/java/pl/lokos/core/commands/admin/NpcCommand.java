package pl.lokos.core.commands.admin;

import pl.lokos.core.npc.NpcKind;
import pl.lokos.core.npc.NpcDefinition;
import pl.lokos.core.npc.NpcAnimation;

import pl.lokos.core.npc.NpcService;
import pl.lokos.core.gui.npc.NpcEquipmentMenu;
import pl.lokos.core.npc.NpcAppearance;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;

import java.util.*;
import java.util.logging.Level;

/** Admin-only NPC creation, crosshair equipment editor and safe deletion. */
public final class NpcCommand implements BasicCommand {
    private static String configuredText(String text){
        return text;
    }
    private static net.kyori.adventure.text.Component configured(String text){
        return pl.lokos.core.helpers.Colors.color(configuredText(text));
    }
    private static void raw(CommandSender sender,String text){
        pl.lokos.core.helpers.Messages.info(sender,text);
    }
    private static void raw(CommandSender sender,net.kyori.adventure.text.Component component){
        sender.sendMessage(component);
    }
    public static final String PERMISSION="core.npc.admin";
    private final JavaPlugin plugin;
    private final NpcService npcs;
    private final RankManager ranks;
    private final NpcEquipmentMenu editor;

    public NpcCommand(JavaPlugin plugin,NpcService npcs,RankManager ranks){
        this(plugin,npcs,ranks,null);
    }
    public NpcCommand(JavaPlugin plugin,NpcService npcs,RankManager ranks,
                      NpcEquipmentMenu editor){
        this.plugin=plugin;this.npcs=npcs;this.ranks=ranks;this.editor=editor;
    }
    @Override public String permission(){return PERMISSION;}
    @Override public boolean canUse(CommandSender sender){
        return CoreAccess.permitted(sender,ranks,PERMISSION);
    }
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender))return;
        if(args.length==0){
            help(sender);
            return;
        }
        switch(args[0].toLowerCase(Locale.ROOT)){
            // Player chooses exact NPC placement. Never spawn at a hard-coded
            // offset from the world's spawn point.
            case "eventowy"->{
                if(args.length>2){
                    pl.lokos.core.helpers.Messages.usage(sender,"/npc eventowy [skórka]");return;
                }
                create(sender,args.length==2
                        ?new String[]{"stworz","eventowy",args[1]}
                        :new String[]{"stworz","eventowy"});
            }
            case "stworz","stwórz"->create(sender,args);
            case "usun","usuń"->remove(sender,args);
            case "edytuj","ubierz","wyposaz"->edit(sender,args);
            case "animacja"->animate(sender,args);
            case "status"->raw(sender,npcs.diagnostics());
            default->{
                if(NpcKind.parse(args[0])!=null&&args.length<=2)create(sender,args.length==2?new String[]{"stworz",args[0],args[1]}:new String[]{"stworz",args[0]});
                else help(sender);
            }
        }
    }
    private void create(CommandSender sender,String[] args){
        if(!(sender instanceof Player player)){
            raw(sender,"Tworzenie NPC wymaga pozycji gracza.");
            return;
        }
        if(args.length<2||args.length>3){
            help(sender);return;
        }
        NpcKind kind=NpcKind.parse(args[1]);
        if(kind==null||kind==NpcKind.TARTAK){
            raw(sender,"Typy: "+String.join(", ",NpcKind.names()));
            return;
        }
        String skin=args.length==3?args[2]:kind.defaultSkin();
        if(!skin.matches("[A-Za-z0-9_]{3,16}")){
            raw(sender,"Skórka: nazwa gracza premium (3-16 znaków A-Z, 0-9, _).");
            return;
        }
        try{
        npcs.create(player,kind,skin).whenComplete((id,error)->sync(()->{
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,"Nie utworzono NPC "+kind.id(),error);
                raw(sender,configured("&#FF727F✘ Nie utworzono NPC: "+reason(error)));
                return;
            }
            raw(sender,configured("&#89E5B0✔ NPC "+kind.id()+" utworzony w świecie. ID: "+id));
        }));
        }catch(RuntimeException error){
            raw(sender,configured("&#FF727F✘ NPC: "+reason(error)));
        }
    }

    private NpcDefinition nearby(CommandSender sender){
        if(!(sender instanceof Player p)){
            raw(sender,"Edycja wymaga stania obok NPC.");return null;
        }
        NpcDefinition npc=npcs.nearest(p.getLocation(),6);
        if(npc==null)raw(sender,configured("&#FF727F✘ Podejdź na 6 bloków do NPC."));
        return npc;
    }

    private void edit(CommandSender sender,String[] args){
        if(args.length<1||args.length>3){help(sender);return;}
        if(args.length==1){
            if(!(sender instanceof Player player)){
                raw(sender,"Edytor GUI wymaga gracza.");return;
            }
            NpcDefinition target=npcs.targeted(player,6);
            if(target==null){
                raw(sender,configured(
                        "&#FF727F✘ Spójrz na NPC z odległości do 6 bloków i użyj /npc edytuj."));
                return;
            }
            if(editor==null){
                raw(sender,"Edytor NPC nie jest dostępny.");return;
            }
            editor.open(player,target);return;
        }
        NpcDefinition target=sender instanceof Player player?npcs.targeted(player,6):null;
        if(target==null){
            raw(sender,configured("&#FF727F✘ Patrz prosto na NPC (do 6 bloków)."));
            return;
        }
        if(target==null)return;
        String material;
        if(args.length==3)material=args[2].toUpperCase(Locale.ROOT);
        else{
            org.bukkit.inventory.ItemStack hand=((Player)sender).getInventory().getItemInMainHand();
            material=hand.getType().name();
        }
        try{
            org.bukkit.Material type=NpcAppearance.material(material);
            if(type!=org.bukkit.Material.AIR&&!type.isItem())
                throw new IllegalArgumentException("Ten materiał nie może być przedmiotem NPC.");
            NpcAppearance.empty().with(args[1],material);
            npcs.customize(target.id(),old->old.with(args[1],material))
                    .whenComplete((applied,error)->sync(()->{
                if(error!=null){
                    plugin.getLogger().log(Level.WARNING,"NPC appearance failed: "+target.id(),error);
                    raw(sender,configured("&#FF727F✘ Nie zapisano wyposażenia: "+reason(error)));
                }else raw(sender,configured("&#89E5B0✔ NPC "+target.kind().id()+
                        ": "+args[1]+" = "+material+" (zapisano)."));
            }));
        }catch(IllegalArgumentException error){
            raw(sender,configured("&#FF727F✘ "+error.getMessage()));
        }
    }

    private void animate(CommandSender sender,String[] args){
        if(args.length!=2){help(sender);return;}
        NpcAnimation animation=NpcAnimation.parse(args[1]);
        if(animation==null){
            raw(sender,configured("&#FF727F✘ Animacje: brak, spokoj, machanie, kucanie, chod."));
            return;
        }
        NpcDefinition target=nearby(sender);
        if(target==null)return;
        npcs.customize(target.id(),old->old.animated(animation))
                .whenComplete((applied,error)->sync(()->{
            if(error!=null) raw(sender,configured("&#FF727F✘ Animacja: "+reason(error)));
            else raw(sender,configured("&#89E5B0✔ Animacja NPC: "+animation.name()));
        }));
    }

    private void remove(CommandSender sender,String[] args){
        if(args.length>2){help(sender);return;}
        NpcDefinition selected=null;
        String token=args.length==2?args[1]:"najblizszy";
        if(token.equalsIgnoreCase("najblizszy")){
            if(!(sender instanceof Player player)){
                raw(sender,"Konsola wymaga UUID NPC.");return;
            }
            selected=npcs.nearest(player.getLocation(),6);
        }else{
            try{
                UUID id=UUID.fromString(token);
                selected=npcs.list().stream().filter(n->n.id().equals(id))
                        .findFirst().orElse(null);
            }catch(IllegalArgumentException ignored){
                NpcKind kind=NpcKind.parse(token);
                if(kind!=null&&sender instanceof Player player){
                    selected=npcs.list().stream().filter(n->n.kind()==kind)
                            .filter(n->n.worldId().equals(player.getWorld().getUID()))
                            .min(Comparator.comparingDouble(n->
                                    Math.pow(player.getLocation().getX()-n.x(),2)
                                    +Math.pow(player.getLocation().getZ()-n.z(),2)))
                            .orElse(null);
                }
            }
        }
        if(selected==null){
            raw(sender,configured("&#FF727F✘ Nie znaleziono NPC. Użyj UUID albo /npc usun najblizszy."));
            return;
        }
        UUID id=selected.id();
        npcs.remove(id).whenComplete((success,error)->sync(()->{
            if(error!=null){
                plugin.getLogger().log(Level.WARNING,"Nie usunięto NPC "+id,error);
                raw(sender,configured("&#FF626C&lBŁĄD &#687A8C-> &#FF626CNie udało się usunąć NPC. Sprawdź konsolę."));
            }else raw(sender,configured(Boolean.TRUE.equals(success)
                    ?"&#89E5B0✔ Usunięto NPC "+id
                    :"&#FF626C&lBŁĄD &#687A8C-> &#FF626CNie znaleziono NPC: "+id));
        }));
    }
    private void help(CommandSender sender){
        raw(sender,configured("&#89E5B0/npc eventowy [skórka] &#A8B7C9— postaw kupca wydarzeń przed sobą."));
        raw(sender,configured("&#70D6E8/npc stworz <drwal|gornik|farmer|kowal|kartograf|wedkarz|ghast|otchlan|itemshop|market|coinflip|przepustka|crafting|afk|eventy> [skórka]"));
        raw(sender,configured("&#70D6E8/npc usun [UUID|typ|najblizszy]"));
        raw(sender,configured("&#70D6E8/npc edytuj &#89E5B0— GUI wyposażenia NPC, na którego patrzysz."));
        raw(sender,configured("&#A8B7C9Opcjonalnie: /npc edytuj <reka|lewa|helm|klata|spodnie|buty> [materiał]"));
        raw(sender,configured("&#70D6E8/npc animacja <brak|spokoj|kucanie|chod>"));
        raw(sender,configured("&#89E5B0/npc status &7— diagnoza SQL, manekinów, hologramów i hitboxów."));
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        if(!canUse(source.getSender()))return List.of();
        if(args.length==1)return prefix(List.of("eventowy","stworz","usun","edytuj","animacja","status"),args[0]);
        if(args.length==2&&Set.of("stworz","stwórz").contains(args[0].toLowerCase(Locale.ROOT)))
            return prefix(NpcKind.names(),args[1]);
        if(args.length==2&&args[0].equalsIgnoreCase("edytuj"))
            return prefix(List.of("reka","lewa","helm","klata","spodnie","buty"),args[1]);
        if(args.length==3&&args[0].equalsIgnoreCase("edytuj"))
            return prefix(java.util.Arrays.stream(org.bukkit.Material.values())
                    .filter(org.bukkit.Material::isItem)
                    .map(org.bukkit.Material::name).toList(),args[2]);
        if(args.length==2&&args[0].equalsIgnoreCase("animacja"))
            return prefix(List.of("brak","spokoj","kucanie","chod"),args[1]);
        if(args.length==2&&Set.of("usun","usuń").contains(args[0].toLowerCase(Locale.ROOT))){
            List<String> found=new ArrayList<>(NpcKind.names());
            found.add("najblizszy");
            for(NpcDefinition npc:npcs.list())found.add(npc.id().toString());
            return prefix(found,args[1]);
        }
        return List.of();
    }
    private static List<String> prefix(Collection<String> entries,String value){
        String lower=value.toLowerCase(Locale.ROOT);
        return entries.stream().filter(e->e.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }
    private static String reason(Throwable error){
        Throwable current=error;
        while(current.getCause()!=null)current=current.getCause();
        return current.getMessage()==null?current.getClass().getSimpleName():current.getMessage();
    }
    private void sync(Runnable action){
        if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,action);
    }
}
