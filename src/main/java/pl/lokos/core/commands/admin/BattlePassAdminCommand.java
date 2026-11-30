package pl.lokos.core.commands.admin;

import io.papermc.paper.command.brigadier.*;
import org.bukkit.command.*;
import pl.lokos.core.pass.BattlePassService;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.manager.RankManager;
import pl.lokos.core.security.CoreAccess;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Trusted store fulfilment and explicit reconciliation of interrupted inventory deliveries. */
public final class BattlePassAdminCommand implements BasicCommand {
    private final BattlePassService pass;private final RankManager ranks;
    public BattlePassAdminCommand(BattlePassService pass,RankManager ranks){this.pass=pass;this.ranks=ranks;}
    @Override public String permission(){return "core.pass.admin";}
    @Override public boolean canUse(CommandSender sender){return sender instanceof RemoteConsoleCommandSender||CoreAccess.admin(sender,ranks,permission());}
    @Override public void execute(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();if(!canUse(sender)){Messages.unknown(sender);return;}
        try{
            if(args.length==3&&args[0].equalsIgnoreCase("premium")){
                if(!(sender instanceof ConsoleCommandSender||sender instanceof RemoteConsoleCommandSender)){
                    Messages.error(sender,"Nadanie zakupu ItemShop działa wyłącznie z konsoli serwera.");return;
                }
                UUID player=pass.economy().resolveKnown(args[1]);
                if(player==null){Messages.error(sender,"Gracz musi najpierw zarejestrować się i wejść na serwer.");return;}
                result(sender,pass.repository().storeGrant(player,args[2]).thenCompose(p->pass.refresh(player)));return;
            }
            if(args.length==2&&(args[0].equalsIgnoreCase("dostawy")||args[0].equalsIgnoreCase("wymiany"))){
                UUID player=pass.economy().resolveKnown(args[1]);
                if(player==null){Messages.error(sender,"Nieznany gracz.");return;}
                if(args[0].equalsIgnoreCase("dostawy"))pass.repository().deliveries(player).whenComplete((rows,error)->pass.main(()->{
                    if(error!=null){Messages.error(sender,"Nie odczytano dostaw.");return;}
                    Messages.info(sender,"Oczekujące dostawy: "+rows.size());
                    for(var row:rows)Messages.line(sender,row.id()+" | stan "+row.state()+" | lvl "+row.level()+" "+row.track());
                }));
                else pass.repository().exchanges(player).whenComplete((rows,error)->pass.main(()->{
                    if(error!=null){Messages.error(sender,"Nie odczytano wymian.");return;}
                    Messages.info(sender,"Nierozliczone wymiany: "+rows.size());
                    for(var row:rows)Messages.line(sender,row.id()+" | żetony "+row.count());
                }));return;
            }
            if(args.length==3&&args[0].equalsIgnoreCase("rozlicz")){
                if(!Set.of("dostarczono","ponow").contains(args[2]))throw new IllegalArgumentException();
                int target=args[2].equals("dostarczono")?2:0;
                result(sender,pass.repository().deliveryState(UUID.fromString(args[1]),1,target,sender.getName()+":"+args[2])
                        .thenApply(changed->{if(!changed)throw new IllegalStateException("Brak rezerwacji do rozliczenia.");return null;}));return;
            }
            if(args.length==3&&args[0].equalsIgnoreCase("wymiana")){
                if(!Set.of("zatwierdz","anuluj").contains(args[2]))throw new IllegalArgumentException();
                result(sender,pass.repository().finishExchange(UUID.fromString(args[1]),args[2].equals("zatwierdz"),sender.getName()+":"+args[2]));return;
            }
        }catch(IllegalArgumentException invalid){Messages.error(sender,"Nieprawidłowe argumenty.");return;}
        Messages.info(sender,"/karnetadmin premium <nick> <unikalne-ID-zamówienia> — tylko konsola");
        Messages.info(sender,"/karnetadmin dostawy|wymiany <nick>");
        Messages.info(sender,"Po sprawdzeniu zapisów gracza: /karnetadmin rozlicz <ID> dostarczono|ponow");
        Messages.info(sender,"Po sprawdzeniu pobrania żetonów: /karnetadmin wymiana <ID> zatwierdz|anuluj");
    }
    @Override public Collection<String> suggest(CommandSourceStack source,String[] args){
        CommandSender sender=source.getSender();
        if(!canUse(sender)||args.length==0)return List.of();
        List<String> result=new ArrayList<>();
        if(args.length==1){
            result.addAll(List.of("dostawy","wymiany","rozlicz","wymiana"));
            if(sender instanceof ConsoleCommandSender||sender instanceof RemoteConsoleCommandSender)
                result.add("premium");
        }else if(args.length==2&&Set.of("premium","dostawy","wymiany")
                .contains(args[0].toLowerCase(Locale.ROOT))){
            for(org.bukkit.entity.Player p:org.bukkit.Bukkit.getOnlinePlayers())
                if(!(sender instanceof org.bukkit.entity.Player viewer)||viewer.canSee(p))
                    result.add(p.getName());
        }else if(args.length==3&&args[0].equalsIgnoreCase("rozlicz")){
            result.addAll(List.of("dostarczono","ponow"));
        }else if(args.length==3&&args[0].equalsIgnoreCase("wymiana")){
            result.addAll(List.of("zatwierdz","anuluj"));
        }
        String prefix=args[args.length-1].toLowerCase(Locale.ROOT);
        return result.stream().filter(v->v.toLowerCase(Locale.ROOT).startsWith(prefix))
                .limit(50).toList();
    }
    private void result(CommandSender sender,CompletableFuture<?> future){
        future.whenComplete((value,error)->pass.main(()->{
            if(error!=null)Messages.error(sender,"Nie zatwierdzono operacji. Sprawdź dane i identyfikator zamówienia.");
            else Messages.success(sender,"Operacja zapisana.");
        }));
    }
}
