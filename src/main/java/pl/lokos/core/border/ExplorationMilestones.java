package pl.lokos.core.border;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.crates.CrateType;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.rewards.KeyInbox;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Rewards for the number of discovered sectors (any world, current edition). Each milestone is a row in
 * core_exploration_milestones claimed with INSERT IGNORE in the same transaction that credits the keys, so a
 * reward can never be paid twice, also when two sectors are saved at the same moment. Players who already
 * passed a milestone before this feature get it with their next discovery.
 */
public final class ExplorationMilestones {
    public record Milestone(int sectors,CrateType key,int amount,String title){
        public String reward(){return amount+"× klucz "+key.title();}
    }
    /** Ordered ascending. Keys go to the key inbox (/odbierz), never straight into the inventory. */
    public static final List<Milestone> ALL=List.of(
            new Milestone(10,CrateType.ZWYKLA,1,"Wędrowiec"),
            new Milestone(25,CrateType.ZWYKLA,2,"Tropiciel"),
            new Milestone(50,CrateType.PREMIUM,1,"Odkrywca"),
            new Milestone(100,CrateType.PREMIUM,2,"Kartograf krain"),
            new Milestone(200,CrateType.SPECJALNA,1,"Legenda map"),
            // The world grows during a long edition, so discovering must pay after the first weeks too.
            new Milestone(350,CrateType.PREMIUM,3,"Zdobywca krańców"),
            new Milestone(500,CrateType.PREMIUM,4,"Wieczny wędrowiec"),
            new Milestone(750,CrateType.SPECJALNA,1,"Władca szlaków"),
            new Milestone(1000,CrateType.SPECJALNA,2,"Tysiąc krain"),
            new Milestone(1500,CrateType.SPECJALNA,2,"Strażnik horyzontu"),
            new Milestone(2000,CrateType.SPECJALNA,3,"Odkrywca wszystkiego"));

    private final JavaPlugin plugin;
    private final DatabaseExecutor database;
    private final Set<UUID> running=new HashSet<>(),again=new HashSet<>();

    public ExplorationMilestones(JavaPlugin plugin,DatabaseExecutor database){this.plugin=plugin;this.database=database;}

    /** Milestones reached by {@code count} and not yet claimed. Pure, tested. */
    static List<Milestone> due(int count,Set<Integer> claimed){
        List<Milestone> out=new ArrayList<>();
        for(Milestone m:ALL)if(count>=m.sectors()&&!claimed.contains(m.sectors()))out.add(m);
        return out;
    }
    /** The next milestone after {@code count}, or null after the last one. */
    public static Milestone next(int count){
        for(Milestone m:ALL)if(count<m.sectors())return m;
        return null;
    }

    /** Called on the main thread after a sector was saved. Checks are coalesced per player. */
    /** Sectors of the Survival world only; older rows from the Nether or the End are kept but no longer counted. */
    private volatile java.util.function.Supplier<UUID> world=()->null;
    public void setWorld(java.util.function.Supplier<UUID> survival){world=java.util.Objects.requireNonNull(survival);}
    public void discovered(UUID player){
        if(!running.add(player)){again.add(player);return;}
        claim(player).whenComplete((result,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                running.remove(player);
                if(error!=null)plugin.getLogger().warning("Odkrywanie: nie sprawdzono progów nagród gracza "+player+": "+error.getMessage());
                else announce(player,result);
                if(again.remove(player))discovered(player);
            });
        });
    }
    public record Result(int count,List<Milestone> reached){}
    private CompletableFuture<Result> claim(UUID player){
        return database.query("exploration milestones",c->{
            boolean sqlite=database.dialect().sqlite(),auto=c.getAutoCommit();
            c.setAutoCommit(false);
            try{
                int count=0;
                UUID survival=world.get();
                try(var q=c.prepareStatement("SELECT COUNT(*) FROM core_discovered_sectors WHERE player_uuid=?"+(survival==null?"":" AND world_uuid=?"))){
                    q.setQueryTimeout(3);q.setString(1,player.toString());if(survival!=null)q.setString(2,survival.toString());
                    try(var r=q.executeQuery()){if(r.next())count=r.getInt(1);}
                }
                Set<Integer> claimed=new HashSet<>();
                try(var q=c.prepareStatement("SELECT milestone FROM core_exploration_milestones WHERE player_uuid=?")){
                    q.setString(1,player.toString());
                    try(var r=q.executeQuery()){while(r.next())claimed.add(r.getInt(1));}
                }
                List<Milestone> reached=new ArrayList<>();
                String insert=(sqlite?"INSERT OR IGNORE":"INSERT IGNORE")+" INTO core_exploration_milestones(player_uuid,milestone,claimed_at) VALUES(?,?,?)";
                for(Milestone m:due(count,claimed)){
                    try(var q=c.prepareStatement(insert)){
                        q.setString(1,player.toString());q.setInt(2,m.sectors());q.setLong(3,System.currentTimeMillis());
                        if(q.executeUpdate()!=1)continue; // claimed concurrently: no second reward
                    }
                    KeyInbox.creditInTransaction(c,sqlite,player,m.key(),m.amount());
                    reached.add(m);
                }
                c.commit();
                return new Result(count,List.copyOf(reached));
            }catch(java.sql.SQLException|RuntimeException failure){c.rollback();throw failure;}
            finally{c.setAutoCommit(auto);}
        });
    }
    private void announce(UUID id,Result result){
        Player p=Bukkit.getPlayer(id);
        if(p==null||result.reached().isEmpty())return;
        Milestone best=result.reached().getLast();
        p.showTitle(Title.title(Colors.color("&#FFE47ANowy tytuł odkrywcy!"),
                Colors.color("&#BBC8D7"+best.title()+" &#687A8C• &#89E5B0"+best.sectors()+" odkrytych sektorów"),
                Title.Times.times(Duration.ofMillis(400),Duration.ofMillis(3000),Duration.ofMillis(800))));
        p.playSound(p.getLocation(),Sound.UI_TOAST_CHALLENGE_COMPLETE,0.7f,1.1f);
        for(Milestone m:result.reached())
            Messages.success(p,"Próg odkrywcy &#FFE47A"+m.title()+"&#89E5B0 ("+m.sectors()+" sektorów): "+m.reward()+". Odbierz przez &#FFE47A/odbierz&#89E5B0.");
        Milestone next=next(result.count());
        if(next!=null)Messages.info(p,"Masz "+result.count()+" odkrytych sektorów. Następny próg: &#FFE47A"+next.title()+"&#BBC8D7 przy "+next.sectors()+" ("+next.reward()+").");
        else Messages.info(p,"Zdobyłeś wszystkie progi odkrywcy. Ranking odkrywców: /topki.");
    }
}
