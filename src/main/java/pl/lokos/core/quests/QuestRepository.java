package pl.lokos.core.quests;

import com.google.gson.Gson;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyState;
import pl.lokos.core.events.StateFile;
import pl.lokos.core.plots.PlotsState;
import pl.lokos.core.rewards.KeyInbox;
import pl.lokos.core.crates.CrateType;
import static pl.lokos.core.quests.QuestData.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Account/job CAS, all money and inbox grants are inside the economy transaction. */
public final class QuestRepository {
    private static final Gson JSON=new Gson();private final DatabaseExecutor db;
    public QuestRepository(DatabaseExecutor db){this.db=Objects.requireNonNull(db);}
    private String insert(){return db.dialect().sqlite()?"INSERT OR IGNORE":"INSERT IGNORE";}
    private String lock(){return db.dialect().sqlite()?"":" FOR UPDATE";}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T tx(Connection c,Work<T> work)throws SQLException{
        boolean auto=c.getAutoCommit();c.setAutoCommit(false);
        try{T result=work.run(c);c.commit();return result;}catch(SQLException|RuntimeException e){c.rollback();throw e;}finally{c.setAutoCommit(auto);}
    }
    private Account account(Connection c,UUID id,String name,boolean locked)throws SQLException{
        Account existing=readAccount(c,id,name,locked);if(existing!=null)return existing;
        Account fresh=new Account();fresh.player=id.toString();fresh.name=name==null?"Gracz":name;
        try(var p=c.prepareStatement("SELECT operation_id,patron FROM core_quest_item_ops WHERE player_uuid=? AND operation_state NOT IN ('DONE','CANCELLED') ORDER BY created_at LIMIT 2")){
            p.setString(1,id.toString());try(var r=p.executeQuery()){if(r.next()){fresh.pending=r.getString(1);fresh.patron=r.getString(2);if(r.next())throw new SQLException("Wiele nierozliczonych rezygnacji dla gracza");}}
        }
        try(var p=c.prepareStatement(insert()+" INTO core_quest_accounts(player_uuid,payload_json) VALUES(?,?)")){p.setString(1,id.toString());p.setString(2,JSON.toJson(fresh));p.executeUpdate();}
        Account result=readAccount(c,id,name,locked);if(result==null)throw new SQLException("Brak konta zleceń");return result;
    }
    private Account readAccount(Connection c,UUID id,String name,boolean locked)throws SQLException{
        try(var p=c.prepareStatement("SELECT payload_json,revision FROM core_quest_accounts WHERE player_uuid=?"+(locked?lock():""))){p.setString(1,id.toString());try(var r=p.executeQuery()){
            if(!r.next())return null;Account a=JSON.fromJson(r.getString(1),Account.class);a.revision=r.getLong(2);
            if(!id.toString().equals(a.player)||a.stats==null||a.teamChoices==null)throw new SQLException("Nieprawidłowe konto zleceń");
            a.stats.values().forEach(stats->stats.highestCompleted=Math.max(stats.highestCompleted,stats.completed));
            if(name!=null)a.name=name;return a;
        }}
    }
    private void save(Connection c,Account a)throws SQLException{
        long old=a.revision;a.revision++;
        try(var p=c.prepareStatement("UPDATE core_quest_accounts SET payload_json=?,revision=revision+1 WHERE player_uuid=? AND revision=?")){
            p.setString(1,JSON.toJson(a));p.setString(2,a.player);p.setLong(3,old);if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana konta zleceń");}
    }
    private Job job(Connection c,String id,boolean locked)throws SQLException{
        try(var p=c.prepareStatement("SELECT payload_json,revision,job_state FROM core_quest_jobs WHERE job_id=?"+(locked?lock():""))){p.setString(1,id);try(var r=p.executeQuery()){
            if(!r.next())throw new SQLException("Brak zlecenia");Job j=JSON.fromJson(r.getString(1),Job.class);j.revision=r.getLong(2);
            if(!id.equals(j.id)||!r.getString(3).equals(j.state)||j.members.size()<1||j.members.size()>2||j.goals.isEmpty()||j.goals.size()>2)throw new SQLException("Nieprawidłowe zlecenie");return j;
        }}
    }
    private void save(Connection c,Job j)throws SQLException{
        long old=j.revision;j.revision++;
        try(var p=c.prepareStatement("UPDATE core_quest_jobs SET payload_json=?,job_state=?,revision=revision+1 WHERE job_id=? AND revision=?")){
            p.setString(1,JSON.toJson(j));p.setString(2,j.state);p.setString(3,j.id);p.setLong(4,old);if(p.executeUpdate()!=1)throw new SQLException("Równoczesna zmiana zlecenia");}
    }
    private Appearance appearance(Connection c,UUID player)throws SQLException{
        Set<String> unlocked=new HashSet<>();String[] shown=null;String particle="none",prefix="";
        try(var p=c.prepareStatement("SELECT patron,NULL AS shown_json,NULL AS particle,NULL AS prefix_patron FROM core_quest_masteries WHERE player_uuid=? UNION ALL SELECT NULL,shown_json,particle,prefix_patron FROM core_quest_cosmetics WHERE player_uuid=?")){
            p.setString(1,player.toString());p.setString(2,player.toString());try(var rows=p.executeQuery()){while(rows.next()){
                if(rows.getString(1)!=null)unlocked.add(rows.getString(1));
                else{shown=JSON.fromJson(rows.getString(2),String[].class);particle=rows.getString(3);prefix=rows.getString(4);}
            }}
        }
        Set<String> selected=shown==null?new HashSet<>(unlocked):new HashSet<>(List.of(shown));selected.retainAll(unlocked);
        return new Appearance(unlocked,selected,particle,prefix);
    }
    private Board board(Connection c,UUID id,String name)throws SQLException{Account a=account(c,id,name,false);return new Board(a,a.active.isBlank()?null:job(c,a.active,false),appearance(c,id));}
    public CompletableFuture<Board> load(UUID id,String name){return db.query("quests:load",c->tx(c,sql->board(sql,id,name)));}
    public CompletableFuture<Board> loadBackground(UUID id,String name){return db.background("quests:refresh",c->tx(c,sql->board(sql,id,name)));}
    /** Consistent, bounded, read-only view of this member's committed exploration journal. */
    public CompletableFuture<CartographerProgress.View> cartography(UUID player){
        return db.background("quests:map",c->tx(c,sql->{
            Account account=readAccount(sql,player,null,false);
            if(account==null||account.active.isBlank())return null;
            Job job=job(sql,account.active,false);
            Board snapshot=new Board(account,job,Appearance.EMPTY);
            if(!CartographerProgress.active(snapshot,player))return null;
            List<String> events=new ArrayList<>();
            try(var statement=sql.prepareStatement("SELECT event_id FROM core_quest_actions WHERE job_id=? AND event_id LIKE ? AND created_at>=? ORDER BY event_id LIMIT 8193")){
                statement.setQueryTimeout(5);
                statement.setString(1,job.id);
                statement.setString(2,job.id+":"+player+":%");
                statement.setLong(3,job.acceptedAt);
                try(var rows=statement.executeQuery()){while(rows.next())events.add(rows.getString(1));}
            }
            // At most two goals, each capped at 4096 distinct credited events per member.
            if(events.size()>8192)throw new SQLException("Nieprawidłowy rozmiar dziennika Kartografa");
            return CartographerProgress.fromJournal(snapshot,player,events);
        }));
    }
    public CompletableFuture<Void> ready(){return db.query(c->{try(var p=c.prepareStatement("SELECT job_id FROM core_quest_jobs WHERE 1=0")){p.executeQuery().close();}return null;});}
    public CompletableFuture<Board> join(UUID id,String name,QuestCatalog.Patron patron){return db.query(c->tx(c,sql->{
        Account a=account(sql,id,name,true);
        // A finished master (50/50) is no longer bound to that NPC: joining the next one is free (older accounts too).
        var current=QuestCatalog.Patron.parse(a.patron);
        if(current!=null&&a.active.isBlank()&&a.pending.isBlank()&&a.stats(current).completed>=50)a.patron="";
        if(!a.patron.isBlank()||!a.active.isBlank()||!a.pending.isBlank())throw new IllegalArgumentException("Najpierw zakończ obecną współpracę");
        a.patron=patron.id();save(sql,a);return board(sql,id,name);
    }));}
    public CompletableFuture<Board> teamChoice(UUID player,String name,String plot,boolean yes){return db.query(c->tx(c,sql->{
        Account a=account(sql,player,name,true);PlotsState.Plot p=plot(sql,plot);
        if(!p.owner(player)||p.members().isEmpty()||a.teamDecision(plot)!=null)throw new IllegalArgumentException("Propozycja współpracy nie jest dostępna");
        a.teamChoices.put("choice",yes?"YES":"NO");save(sql,a);return board(sql,player,name);
    }));}
    private PlotsState.Plot plot(Connection c,String id)throws SQLException{
        try(var p=c.prepareStatement("SELECT payload_json FROM core_state_documents WHERE module='PlotsState' AND document_key='root'"+lock())){try(var r=p.executeQuery()){
            if(!r.next())throw new IllegalArgumentException("Brak działki");PlotsState.Plot plot=JSON.fromJson(r.getString(1),PlotsState.class).plots().get(id);
            if(plot==null||plot.destroyed(System.currentTimeMillis()))throw new IllegalArgumentException("Działka nie jest dostępna");return plot;
        }}
    }
    public record Offer(UUID owner,String name,QuestCatalog.Patron patron,UUID partner,String partnerName,
                        String plot,boolean bonus,boolean rainy,int expectedNumber,int expectedNight,long at,boolean worldNight){
        public Offer(UUID owner,String name,QuestCatalog.Patron patron,UUID partner,String partnerName,String plot,boolean bonus,boolean rainy,int expectedNumber,int expectedNight,long at){
            this(owner,name,patron,partner,partnerName,plot,bonus,rainy,expectedNumber,expectedNight,at,false);
        }
    }
    private Job accept(Connection c,Offer offer,UUID jobId)throws SQLException{
        var ids=new ArrayList<UUID>();ids.add(offer.owner());if(offer.partner()!=null)ids.add(offer.partner());
        if(ids.size()==2&&ids.get(0).equals(ids.get(1)))throw new IllegalArgumentException("Wybierz drugą osobę");
        ids.sort(Comparator.comparing(UUID::toString));Map<UUID,Account> accounts=new HashMap<>();
        for(UUID id:ids)accounts.put(id,account(c,id,id.equals(offer.owner())?offer.name():offer.partnerName(),true));
        Account owner=accounts.get(offer.owner());
        boolean master=offer.bonus()&&offer.partner()==null&&owner.stats(offer.patron()).completed>=50;
        if(!master&&!owner.patron.equals(offer.patron().id()))throw new IllegalArgumentException("Dołącz do tego NPC");
        int number=master?QuestRules.masterNumber(offer.patron(),System.currentTimeMillis()):owner.stats(offer.patron()).completed+1;
        if(offer.partner()!=null){
            var plot=plot(c,offer.plot());if(!plot.owner(offer.owner())||!plot.memberOrOwner(offer.partner())||!"YES".equals(owner.teamDecision(offer.plot())))throw new IllegalArgumentException("Współpraca wymaga właściciela i członka tej samej działki");
            Account partner=accounts.get(offer.partner());
            if(!partner.patron.isBlank()&&!partner.patron.equals(offer.patron().id()))throw new IllegalArgumentException("Partner należy do innego NPC");
            partner.patron=offer.patron().id();number=Math.max(number,partner.stats(offer.patron()).completed+1);
        }
        if(number>50||number!=offer.expectedNumber())throw new IllegalArgumentException("Poziom zlecenia zmienił się");
        // Verify against database execution time, not the time a player opened GUI.
        // A stale confirmation must not retain an ended multiplier.
        long acceptedAt=System.currentTimeMillis();
        if(!QuestRules.validOfferTime(offer.at(),acceptedAt))
            throw new IllegalArgumentException("Oferta wygasła; otwórz ponownie zlecenie.");
        QuestRules.Night night=QuestRules.active(acceptedAt);
        int multiplier=night!=null&&night.patron()==offer.patron()?night.multiplier():100;
        if(multiplier!=offer.expectedNight())
            throw new IllegalArgumentException("Zmienił się nocny bonus; przejrzyj warunki ponownie");
        Job j=new Job();j.id=jobId.toString();j.patron=offer.patron().id();j.number=number;j.bonus=offer.bonus();j.master=master;j.rainy=offer.rainy()&&offer.patron()==QuestCatalog.Patron.KARTOGRAF;
        j.expeditionSupport=pl.lokos.core.pass.PlotSupportSnapshot.level(c,offer.owner(),acceptedAt);
        j.plot=offer.partner()==null?"":offer.plot();j.acceptedAt=acceptedAt;
        j.deadline=acceptedAt+pl.lokos.core.plots.PlotExpeditionSupport.duration(QuestRules.duration(j.bonus,j.rainy),j.expeditionSupport);j.nightMultiplier=multiplier;
        var task=QuestCatalog.task(offer.patron(),number,offer.bonus());j.goals=task.goals();j.inventoryDelivery=QuestInventory.materialJob(j);j.naturalProgress=true;
        for(UUID id:ids){Account a=accounts.get(id);var stats=a.stats(offer.patron());
            if(!a.active.isBlank()||!a.pending.isBlank()||stats.completed>=50&&!master)throw new IllegalArgumentException("Masz już zadanie albo ukończone 50/50");
            if(master&&bonusToday(c,id,acceptedAt)>=QuestRules.MASTER_DAILY)throw new IllegalArgumentException("Dzisiaj zrobiłeś już "+QuestRules.MASTER_DAILY+" zlecenia mistrza. Nowe będą jutro.");
            if(j.bonus&&!master&&(!stats.bonus||bonusToday(c,id,acceptedAt)>=QuestRules.BONUS_DAILY))throw new IllegalArgumentException("Bonusowe zlecenie nie jest dostępne");
            if(j.bonus&&!master){stats.bonus=false;stats.fastStreak=0;}
            Member m=new Member();m.player=id.toString();m.name=a.name;m.fullQuote=QuestRules.reward(task,j.bonus,ids.size()==2,multiplier)*rankQuestPercent(c,id,acceptedAt)/100;m.recoveryPercent=QuestRules.recoveryPercent(stats.recoveryRemaining);m.quote=QuestRules.returningQuote(m.fullQuote,stats.recoveryRemaining);m.insuranceCents=QuestRules.insurance(m.quote);j.members.add(m);
            a.active=j.id;save(c,a);
            try(var p=c.prepareStatement("INSERT INTO core_quest_members(job_id,player_uuid,patron) VALUES(?,?,?)")){p.setString(1,j.id);p.setString(2,a.player);p.setString(3,j.patron);p.executeUpdate();}
        }
        QuestAssignment.assign(j,offer.owner());
        if(j.teamTask())for(var m:j.members){m.fullQuote=QuestAssignment.quote(j,m,m.fullQuote);var stats=accounts.get(UUID.fromString(m.player)).stats(offer.patron());m.quote=QuestRules.returningQuote(m.fullQuote,stats.recoveryRemaining);m.insuranceCents=QuestRules.insurance(m.quote);}
        // Reserve the largest payable quote BEFORE accepting any work/items.
        // Team synchronisation can add 10%; unused funding is released at payout.
        for(var m:j.members){
            var stats=accounts.get(UUID.fromString(m.player)).stats(offer.patron());
            if(!j.bonus)m.fullQuote=QuestRules.repeatQuote(m.fullQuote,number,stats.highestCompleted);
            m.quote=QuestRules.returningQuote(m.fullQuote,stats.recoveryRemaining);m.insuranceCents=QuestRules.insurance(m.quote);
            long funded=QuestRules.payable(m.quote,false,false,j.teamTask());
            pl.lokos.core.economy.IncomeBudget.reserve(c,"quest:"+j.id+":"+m.player,UUID.fromString(m.player),funded,acceptedAt);
        }
        j.incomeReserved=true;
        try(var p=c.prepareStatement("INSERT INTO core_quest_jobs(job_id,payload_json,job_state,created_at) VALUES(?,?,'ACTIVE',?)")){p.setString(1,j.id);p.setString(2,JSON.toJson(j));p.setLong(3,acceptedAt);p.executeUpdate();}
        return j;
    }
    /** Premium Plus ×1,5 and Premium Pro ×2 on every contract, read in the accepting transaction (PremiumTier). */
    private static int rankQuestPercent(java.sql.Connection c,UUID player,long now){
        try{return pl.lokos.core.premium.PremiumBenefits.tier(c,player,now).questPercent();}
        catch(java.sql.SQLException|RuntimeException unavailable){return 100;}
    }
    public CompletableFuture<Board> accept(Offer offer,UUID jobId){return db.query(c->tx(c,sql->{accept(sql,offer,jobId);return board(sql,offer.owner(),offer.name());}));}
    public StateFile.SqlChangeHook<EconomyState> acceptInsured(Offer offer,UUID jobId){return(c,before,after)->{
        Job j=accept(c,offer,jobId);Member m=j.member(offer.owner());
        if(j.number<40||before.account(offer.owner()).moneyCents()-after.account(offer.owner()).moneyCents()!=m.insuranceCents)throw new IllegalArgumentException("Kwota ubezpieczenia");
        m.insured=true;save(c,j);
    };}
    public StateFile.SqlChangeHook<EconomyState> insure(UUID player,String jobId,long at){return(c,before,after)->{
        Job j=job(c,jobId,true);Member m=j.member(player);
        if(m==null||!j.state.equals("ACTIVE")||j.number<40||m.insured||at>j.acceptedAt+60_000||!m.progress.isEmpty()||before.account(player).moneyCents()-after.account(player).moneyCents()!=m.insuranceCents)throw new IllegalArgumentException("Ubezpieczenie jest dostępne przed rozpoczęciem pracy");
        m.insured=true;save(c,j);
    };}
    public record Activity(String source,String key,int amount,long at){
        public Activity{if(source==null||source.length()>100||!source.matches("[A-Za-z0-9_:.-]+")||key==null||!key.matches("[A-Za-z0-9_]+")||amount<1||amount>4096)throw new IllegalArgumentException("Aktywność zlecenia");}
    }
    public CompletableFuture<Board> activity(UUID player,String name,String jobId,String source,String activity,int amount,long at){
        try{return activities(player,name,jobId,List.of(new Activity(source,activity,amount,at)));}
        catch(IllegalArgumentException invalid){return CompletableFuture.failedFuture(invalid);}
    }
    /** One locked job, one journal read/insert and one JSON update per tick batch.
     * All writers lock this same job before checking the journal. A uniqueness
     * collision is an error/rollback, never a falsely credited duplicate. */
    public CompletableFuture<Board> activities(UUID player,String name,String jobId,List<Activity> values){
        var batch=List.copyOf(values);if(batch.isEmpty()||batch.size()>64)return CompletableFuture.failedFuture(new IllegalArgumentException("Partia zlecenia 1–64"));
        return db.background("quests:progress",c->tx(c,sql->{
            Job job=job(sql,jobId,true);Member member=job.member(player);Account account=account(sql,player,name,false);
            if(member==null||!account.active.equals(jobId)||!job.state.equals("ACTIVE")||member.finishedAt>0||member.itemsDelivered)return board(sql,player,name);
            if(job.teamTask()&&!plot(sql,job.plot).memberOrOwner(player))return new Board(account,job,appearance(sql,player));
            String prefix=jobId+":"+player+":";Set<String> seen=new HashSet<>();
            String marks=String.join(",",Collections.nCopies(batch.size(),"?"));
            try(var p=sql.prepareStatement("SELECT event_id FROM core_quest_actions WHERE job_id=? AND event_id IN ("+marks+")")){
                p.setString(1,jobId);int i=2;for(var event:batch)p.setString(i++,prefix+event.source()+":"+event.key());
                try(var rows=p.executeQuery()){while(rows.next())seen.add(rows.getString(1));}
            }
            List<Activity> additions=new ArrayList<>();
            for(var event:batch){
                var goal=job.goalsFor(member).stream().filter(g->g.key().equals(event.key())).findFirst().orElse(null);
                if(event.at()<job.acceptedAt||member.finishedAt>0||goal==null||member.progress.getOrDefault(goal.key(),0)>=goal.target()||!seen.add(prefix+event.source()+":"+event.key()))continue;
                additions.add(event);member.progress.put(goal.key(),Math.min(goal.target(),member.progress.getOrDefault(goal.key(),0)+event.amount()));
                if(job.percent(member)==100)member.finishedAt=event.at();
            }
            if(!additions.isEmpty()){
                String tuples=String.join(",",Collections.nCopies(additions.size(),"(?,?,?)"));
                try(var p=sql.prepareStatement("INSERT INTO core_quest_actions(event_id,job_id,created_at) VALUES "+tuples)){
                    int i=1;for(var event:additions){p.setString(i++,prefix+event.source()+":"+event.key());p.setString(i++,jobId);p.setLong(i++,event.at());}
                    if(p.executeUpdate()!=additions.size())throw new SQLException("Niepełny dziennik aktywności");
                }
                save(sql,job);
            }
            return new Board(account,job,appearance(sql,player));
        }));
    }
    /** Prepared orders track current ordinary inventory; payment still requires physical debit. */
    public CompletableFuture<Board> preparedProgress(UUID player,String name,String jobId,Map<String,Integer> quantities,long at){
        var observed=Map.copyOf(quantities);
        return db.background("quests:prepared",c->tx(c,sql->{
            Job job=job(sql,jobId,true);Account account=account(sql,player,name,false);Member member=job.member(player);
            if(job.patron()!=QuestCatalog.Patron.DRWAL&&job.patron()!=QuestCatalog.Patron.FARMER)throw new IllegalArgumentException("Ten NPC wymaga rzeczywistych działań, nie samych przedmiotów.");
            if(member==null||!account.active.equals(jobId)||!account.pending.isBlank()||!job.state.equals("ACTIVE")||member.itemsDelivered||member.handedAt>0||at<job.acceptedAt)return board(sql,player,name);
            if(job.teamTask()&&!plot(sql,job.plot).memberOrOwner(player))return board(sql,player,name);
            var goals=job.goalsFor(member);var keys=goals.stream().map(QuestCatalog.Goal::key).collect(java.util.stream.Collectors.toSet());
            if(!observed.keySet().equals(keys))throw new IllegalArgumentException("Inne cele zamówienia.");
            for(var goal:goals)if(observed.get(goal.key())<0||observed.get(goal.key())>goal.target())throw new IllegalArgumentException("Niepoprawna ilość materiałów.");
            if(!member.progress.equals(observed)){
                member.progress.clear();member.progress.putAll(observed);
                member.finishedAt=job.percent(member)==100?at:0;save(sql,job);
            }
            return new Board(account,job,appearance(sql,player));
        }));
    }
    /** SQL first reserves the inventory. Only a durable server-side receipt can finish it. */
    public CompletableFuture<Exit> prepareDelivery(UUID player,String name,String jobId,UUID operation,Map<String,Integer> cost,byte[] before,List<byte[]> refunds,long at){return db.query(c->tx(c,sql->{
        Job j=job(sql,jobId,true);Account a=account(sql,player,name,true);Member member=j.member(player);
        if(member==null||member.itemsDelivered||!j.state.equals("ACTIVE")||!a.active.equals(jobId)||!a.pending.isBlank()||!QuestInventory.materialJob(j))throw new IllegalArgumentException("Zlecenie lub odbiór materiałów zmienił się.");
        if(j.teamTask())for(var part:j.members)if(!plot(sql,j.plot).memberOrOwner(UUID.fromString(part.player)))throw new IllegalArgumentException("Partner nie należy już do działki.");
        if(j.percent(member)!=100||!QuestInventory.validCost(j.goalsFor(member),cost)||before.length<1||before.length>16*1024*1024||refunds.isEmpty()||refunds.size()>512||refunds.stream().anyMatch(b->b==null||b.length==0||b.length>65536))throw new IllegalArgumentException("Niezgodne materiały zlecenia.");
        try(var p=sql.prepareStatement(insert()+" INTO core_inventory_restore_locks(player_uuid,snapshot_id) VALUES(?,?)")){p.setString(1,player.toString());p.setString(2,operation.toString());if(p.executeUpdate()!=1)throw new IllegalArgumentException("Ekwipunek jest zajęty przez inną operację.");}
        try(var p=sql.prepareStatement("INSERT INTO core_quest_item_ops(operation_id,player_uuid,patron,job_id,operation_state,cost_json,before_payload,created_at,operation_kind,return_items_json) VALUES(?,?,?,?,'PREPARED',?,?,?,'DELIVERY',?)")){
            p.setString(1,operation.toString());p.setString(2,player.toString());p.setString(3,j.patron);p.setString(4,j.id);p.setString(5,JSON.toJson(cost));p.setBytes(6,before);p.setLong(7,at);p.setString(8,JSON.toJson(refunds.stream().map(b->Base64.getEncoder().encodeToString(b)).toList()));p.executeUpdate();
        }
        // Old block counters are not proof of possession. Preserve the accepted quote and stage.
        if(!j.inventoryDelivery){j.inventoryDelivery=true;for(var m:j.members)if(!m.itemsDelivered){m.progress.clear();m.finishedAt=0;m.handedAt=0;}save(sql,j);}
        a.pending=operation.toString();save(sql,a);return new Exit(operation,player,j.patron,j.id,cost);
    }));}
    public CompletableFuture<Board> finishDelivery(UUID player,String name,UUID operation,boolean consumed,long at){return db.query(c->tx(c,sql->{
        String id,state,kind;long receivedAt;try(var p=sql.prepareStatement("SELECT job_id,operation_state,operation_kind,created_at FROM core_quest_item_ops WHERE operation_id=? AND player_uuid=?"+lock())){p.setString(1,operation.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Brak pokwitowania.");id=r.getString(1);state=r.getString(2);kind=r.getString(3);receivedAt=r.getLong(4);}}
        if(!kind.equals("DELIVERY"))throw new IllegalArgumentException("Inny rodzaj pokwitowania.");
        if(state.equals("DONE")||state.equals("CANCELLED"))return board(sql,player,name);
        boolean hasJob;try(var p=sql.prepareStatement("SELECT 1 FROM core_quest_jobs WHERE job_id=?")){p.setString(1,id);try(var r=p.executeQuery()){hasJob=r.next();}}
        Job j=hasJob?job(sql,id,true):null;Account a=account(sql,player,name,true);Member m=j==null?null:j.member(player);
        if(!state.equals("PREPARED")||j!=null&&(!j.state.equals("ACTIVE")||m==null||!a.active.equals(id))||!a.pending.equals(operation.toString()))throw new IllegalArgumentException("Stan odbioru wymaga kontroli.");
        if(consumed&&j!=null){m.itemsDelivered=true;if(m.finishedAt==0)m.finishedAt=receivedAt;save(sql,j);}
        a.pending="";if(j==null)a.active="";save(sql,a);
        try(var p=sql.prepareStatement("UPDATE core_quest_item_ops SET operation_state=?,before_payload=?,return_items_json=CASE WHEN ?=1 THEN return_items_json ELSE '[]' END WHERE operation_id=? AND operation_state='PREPARED'")){p.setString(1,consumed?"DONE":"CANCELLED");p.setBytes(2,new byte[0]);p.setInt(3,consumed?1:0);p.setString(4,operation.toString());if(p.executeUpdate()!=1)throw new SQLException("Zmienione pokwitowanie.");}
        // A permanent-only backup intentionally excludes edition jobs. Return a proven debit
        // through the durable inbox instead of losing it or paying an absent quest.
        if(j==null){Job retired=new Job();retired.id=id;refundDeliveries(sql,retired,at);}
        try(var p=sql.prepareStatement("DELETE FROM core_inventory_restore_locks WHERE player_uuid=? AND snapshot_id=?")){p.setString(1,player.toString());p.setString(2,operation.toString());p.executeUpdate();}
        return board(sql,player,name);
    }));}
    private void refundDeliveries(Connection c,Job job,long at)throws SQLException{
        try(var p=c.prepareStatement("SELECT operation_id,player_uuid,return_items_json FROM core_quest_item_ops WHERE job_id=? AND operation_kind='DELIVERY' AND operation_state='DONE'"+lock())){p.setString(1,job.id);try(var rows=p.executeQuery()){while(rows.next()){
            String[] payloads=JSON.fromJson(rows.getString(3),String[].class);if(payloads==null)continue;
            for(int i=0;i<payloads.length;i++){
                String receipt=UUID.nameUUIDFromBytes(("quest:return:"+rows.getString(1)+":"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                try(var grant=c.prepareStatement(insert()+" INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at) VALUES(?,'quest-return',?,0,'REFUND',?,?)")){grant.setString(1,receipt);grant.setString(2,rows.getString(2));grant.setBytes(3,Base64.getDecoder().decode(payloads[i]));grant.setLong(4,at);grant.executeUpdate();}
            }
        }}}
        try(var p=c.prepareStatement("UPDATE core_quest_item_ops SET return_items_json='[]' WHERE job_id=? AND operation_kind='DELIVERY' AND operation_state='DONE'")){p.setString(1,job.id);p.executeUpdate();}
    }
    /** A master may give an order up for free; nothing changes in his 50/50 and delivered goods come back. */
    public CompletableFuture<Board> dropMaster(UUID player,String name,String jobId){return db.query(c->tx(c,sql->{
        Job j=job(sql,jobId,true);Account a=account(sql,player,name,true);
        if(!j.master||j.member(player)==null||!j.state.equals("ACTIVE")||!a.active.equals(jobId)||!a.pending.isBlank())throw new IllegalArgumentException("Tego zlecenia nie można teraz porzucić");
        refundDeliveries(sql,j,System.currentTimeMillis());j.state="CANCELLED";
        pl.lokos.core.economy.IncomeBudget.release(sql,"quest:"+j.id+":"+player);
        a.active="";save(sql,a);save(sql,j);
        try(var p=sql.prepareStatement("DELETE FROM core_quest_actions WHERE job_id=?")){p.setString(1,j.id);p.executeUpdate();}
        return board(sql,player,name);
    }));}
    public CompletableFuture<Job> handIn(UUID player,String jobId,long at){return handIn(player,jobId,at,false);}
    public CompletableFuture<Job> handIn(UUID player,String jobId,long at,boolean togetherAtClick){return db.query(c->tx(c,sql->{
        Job j=job(sql,jobId,true);Member m=j.member(player);
        if(m==null||!j.state.equals("ACTIVE")||j.percent(m)!=100||QuestInventory.materialJob(j)&&!m.itemsDelivered)throw new IllegalArgumentException("Najpierw ukończ wszystkie cele zlecenia");
        if(j.teamTask()){var p=plot(sql,j.plot);for(var member:j.members)if(!p.memberOrOwner(UUID.fromString(member.player)))throw new IllegalArgumentException("Partnerzy nie należą już do tej działki");}
        boolean changed=false;if(m.handedAt==0){m.handedAt=at;changed=true;}
        if(j.teamTask()&&j.handed()&&togetherAtClick&&!j.syncEarned){
            long min=j.members.stream().mapToLong(part->part.handedAt).min().orElseThrow(),max=j.members.stream().mapToLong(part->part.handedAt).max().orElseThrow();
            if(max-min<=10_000&&at>=max&&at-max<=10_000){j.syncEarned=true;changed=true;}
        }
        if(changed)save(sql,j);return j;
    }));}
    public Map<UUID,Long> payouts(Job j,boolean together){
        if(!j.handed()||QuestInventory.materialJob(j)&&j.members.stream().anyMatch(m->!m.itemsDelivered))throw new IllegalArgumentException("Obaj gracze muszą oddać zadanie");
        long min=j.members.stream().mapToLong(m->m.handedAt).min().orElseThrow(),max=j.members.stream().mapToLong(m->m.handedAt).max().orElseThrow();
        boolean sync=j.teamTask()&&j.syncEarned;Map<UUID,Long> result=new LinkedHashMap<>();
        long finished=j.members.stream().mapToLong(m->m.finishedAt).max().orElseThrow();
        for(var m:j.members)result.put(UUID.fromString(m.player),QuestRules.payable(m.quote,finished>j.deadline,m.insured,sync));return Map.copyOf(result);
    }
    private int bonusToday(Connection c,UUID player,long at)throws SQLException{try(var p=c.prepareStatement("SELECT bonus_count FROM core_quest_player_day WHERE player_uuid=? AND day_key=?")){p.setString(1,player.toString());p.setString(2,QuestRules.day(at));try(var r=p.executeQuery()){return r.next()?r.getInt(1):0;}}}
    public record PassContext(int eventPercent,int nightPercent){}
    public StateFile.SqlChangeHook<EconomyState> settle(String jobId,Map<UUID,Long> expected,boolean together,Map<UUID,byte[]> trophies,long at){
        return settle(jobId,expected,together,trophies,at,Map.of(),new java.util.concurrent.ConcurrentHashMap<>());
    }
    public StateFile.SqlChangeHook<EconomyState> settle(String jobId,Map<UUID,Long> expected,boolean together,Map<UUID,byte[]> trophies,long at,
            Map<UUID,PassContext> passContext,Map<UUID,pl.lokos.core.pass.BattlePassRepository.Award> passAwards){return(c,before,after)->{
        Job j=job(c,jobId,true);if(!j.state.equals("ACTIVE"))throw new IllegalArgumentException("Zlecenie jest już rozliczone");Map<UUID,Long> payouts=payouts(j,together);
        if(!payouts.equals(expected))throw new IllegalArgumentException("Kwoty zlecenia uległy zmianie");
        long total=payouts.values().stream().mapToLong(Long::longValue).sum();String day=QuestRules.day(at);
        try(var p=c.prepareStatement(insert()+" INTO core_quest_budget(day_key) VALUES(?)")){p.setString(1,day);p.executeUpdate();}
        try(var p=c.prepareStatement("UPDATE core_quest_budget SET paid_cents=paid_cents+? WHERE day_key=?")){p.setLong(1,total);p.setString(2,day);p.executeUpdate();}
        for(var m:j.members){UUID id=UUID.fromString(m.player);long amount=payouts.get(id);
            if(after.account(id).moneyCents()-before.account(id).moneyCents()!=amount)throw new IllegalArgumentException("Niezgodna wypłata");
            pl.lokos.core.economy.IncomeBudget.consume(c,"quest:"+j.id+":"+m.player,id,amount,at,!j.incomeReserved);
            try(var p=c.prepareStatement(insert()+" INTO core_quest_player_day(player_uuid,day_key) VALUES(?,?)")){p.setString(1,m.player);p.setString(2,day);p.executeUpdate();}
            try(var p=c.prepareStatement("UPDATE core_quest_player_day SET paid_cents=paid_cents+?,bonus_count=bonus_count+? WHERE player_uuid=? AND day_key=? AND bonus_count<=?")){
                p.setLong(1,amount);p.setInt(2,j.bonus?1:0);p.setString(3,m.player);p.setString(4,day);p.setInt(5,j.master?QuestRules.MASTER_DAILY-1:j.bonus?QuestRules.BONUS_DAILY-1:QuestRules.MASTER_DAILY);if(p.executeUpdate()!=1)throw new IllegalArgumentException("Dzienny bonus jest już odebrany");}
            Account a=account(c,id,m.name,true);if(!a.active.equals(j.id)||!a.pending.isBlank())throw new IllegalArgumentException("Stan konta zlecenia zmienił się");
            Stats s=a.stats(j.patron());s.earned+=amount;long completedAt=j.members.stream().mapToLong(part->part.finishedAt).max().orElseThrow();long duration=completedAt-j.acceptedAt;s.fastest=s.fastest==0?duration:Math.min(s.fastest,duration);
            boolean newRecord=!j.bonus&&s.completed+1>s.highestCompleted;
            if(!j.bonus){s.completed++;s.highestCompleted=Math.max(s.highestCompleted,s.completed);if(s.recoveryRemaining>0)s.recoveryRemaining--;s.fastStreak=completedAt<=j.deadline&&duration<=(j.deadline-j.acceptedAt)/4?s.fastStreak+1:0;if(s.fastStreak>=3&&s.completed<50){s.bonus=true;s.fastStreak=0;}}
            a.active="";
            // All 50 contracts done: the player is released from this NPC and can develop the next one.
            if(!j.bonus&&s.completed>=50&&j.patron.equals(a.patron))a.patron="";
            save(c,a);
            PassContext context=passContext.getOrDefault(id,new PassContext(100,100));
            passAwards.put(id,new pl.lokos.core.pass.BattlePassRepository(db).awardInTransaction(c,id,"quest:"+j.id,
                    QuestPassRules.baseUnits(j.bonus),false,null,at,context.eventPercent(),QuestPassRules.nightPercent(j.nightMultiplier)));
            var config=pl.lokos.core.config.GeneralConfig.active();
            var eventBridge=new pl.lokos.core.events.integration.EventProgressBridge(db,config.eventIntegration(),config.eventContracts(),config.eventDevelopment());
            boolean supplies=j.patron()==QuestCatalog.Patron.DRWAL&&QuestInventory.materialJob(j)&&m.itemsDelivered;
            if(supplies)eventBridge.prepareProducer(c,id,m.name,at);
            String farm=supplies?memberFarm(c,id):"";
            new pl.lokos.core.journey.SurvivalProgressRepository(db).completedActivity(c,id,m.name,"contract",1,at);
            // Joins the payout transaction: one finished job gives settlement points exactly once.
            var home=pl.lokos.core.plots.PlotMembershipProjection.member(c,db.dialect().sqlite(),id,"",true);
            if(home!=null)new pl.lokos.core.journey.SettlementRepository(db).contribute(c,home.plot(),"contract",1);
            if(!farm.isEmpty())eventBridge.confirmDuring(c,id,m.name,"supply:"+j.id,
                    pl.lokos.core.events.integration.EventActivityKind.SETTLEMENT_SUPPLY_ORDER_COMPLETED,Map.of("plot",farm));
            if(newRecord&&s.completed%10==0){CrateType key=s.completed==50?CrateType.SPECJALNA:s.completed>=30?CrateType.PREMIUM:CrateType.ZWYKLA;KeyInbox.creditInTransaction(c,db.dialect().sqlite(),id,key,1);}
            if(!j.bonus&&s.completed==50){
                int added;try(var p=c.prepareStatement(insert()+" INTO core_quest_masteries(player_uuid,patron,earned_at) VALUES(?,?,?)")){p.setString(1,m.player);p.setString(2,j.patron);p.setLong(3,at);added=p.executeUpdate();}
                if(added==1){byte[] trophy=trophies.get(id);if(trophy==null||trophy.length<1||trophy.length>65536)throw new IllegalArgumentException("Brak trofeum mistrza");
                    String receipt=UUID.nameUUIDFromBytes(("quest:master:"+m.player+":"+j.patron).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                    try(var p=c.prepareStatement("INSERT INTO core_pass_deliveries(delivery_id,season_id,player_uuid,level_number,track,item_payload,created_at) VALUES(?,'quests',?,50,'QUEST',?,?)")){p.setString(1,receipt);p.setString(2,m.player);p.setBytes(3,trophy);p.setLong(4,at);p.executeUpdate();}
                }
            }
        }
        j.state="PAID";save(c,j);try(var p=c.prepareStatement("DELETE FROM core_quest_actions WHERE job_id=?")){p.setString(1,j.id);p.executeUpdate();}
    };}
    /** Membership and settlement focus read at SQL commit, never from a GUI/cache. */
    private String memberFarm(Connection c,UUID player)throws SQLException{
        var member=pl.lokos.core.plots.PlotMembershipProjection.member(c,db.dialect().sqlite(),player,"",true);if(member==null)return "";
        var settlement=new pl.lokos.core.journey.SettlementRepository(db).row(c,member.plot(),true);
        return settlement!=null&&settlement.focus().equals("FARM")?member.plot():"";
    }
    public Map<String,Integer> exitCost(Board b){if(b.account().freeExit(Objects.requireNonNull(QuestCatalog.Patron.parse(b.account().patron)))&&(b.job()==null||b.job().member(UUID.fromString(b.account().player)).finishedAt==0))return Map.of();var patron=QuestCatalog.Patron.parse(b.account().patron);if(patron==null)throw new IllegalArgumentException("Brak współpracy");var cost=QuestCatalog.exitCost(patron,b.account().stats(patron).completed);Member member=b.job()==null?null:b.job().member(UUID.fromString(b.account().player));if(member!=null&&member.insured){var reduced=new HashMap<String,Integer>();cost.forEach((k,v)->reduced.put(k,(v+1)/2));return Map.copyOf(reduced);}return cost;}
    public CompletableFuture<Exit> prepareExit(UUID player,String name,QuestCatalog.Patron patron,UUID operation,Map<String,Integer> expectedCost,byte[] before,long at){return db.query(c->tx(c,sql->{
        Account preliminary=account(sql,player,name,false);Job j=preliminary.active.isBlank()?null:job(sql,preliminary.active,true);
        Account a=account(sql,player,name,true);if(!a.patron.equals(patron.id())||!a.pending.isBlank()||!a.active.equals(preliminary.active)||j!=null&&!j.state.equals("ACTIVE"))throw new IllegalArgumentException("Współpraca zmieniła się");
        if(j!=null&&!j.patron.equals(patron.id()))throw new IllegalArgumentException("Najpierw dokończ albo porzuć zlecenie mistrza");
        if(j!=null)try(var p=sql.prepareStatement("SELECT 1 FROM core_quest_item_ops WHERE job_id=? AND operation_state='PREPARED'")){p.setString(1,j.id);try(var r=p.executeQuery()){if(r.next())throw new IllegalArgumentException("Najpierw zakończ przekazywanie materiałów zlecenia.");}}
        Map<String,Integer> cost=exitCost(new Board(a,j,Appearance.EMPTY));if(!cost.equals(expectedCost)||before.length<1||before.length>16*1024*1024)throw new IllegalArgumentException("Warunki rezygnacji uległy zmianie");
        try(var p=sql.prepareStatement(insert()+" INTO core_inventory_restore_locks(player_uuid,snapshot_id) VALUES(?,?)")){
            p.setString(1,player.toString());p.setString(2,operation.toString());if(p.executeUpdate()!=1)throw new IllegalArgumentException("Ekwipunek jest już zablokowany przez przywracanie lub inną operację. Spróbuj po jej zakończeniu.");
        }
        try(var p=sql.prepareStatement("INSERT INTO core_quest_item_ops(operation_id,player_uuid,patron,job_id,operation_state,cost_json,before_payload,created_at) VALUES(?,?,?,?,'PREPARED',?,?,?)")){
            p.setString(1,operation.toString());p.setString(2,player.toString());p.setString(3,patron.id());p.setString(4,a.active);p.setString(5,JSON.toJson(cost));p.setBytes(6,before);p.setLong(7,at);p.executeUpdate();}
        a.pending=operation.toString();save(sql,a);if(j!=null){j.state="CANCEL_PENDING";save(sql,j);}return new Exit(operation,player,patron.id(),a.active,cost);
    }));}
    public CompletableFuture<Board> finishExit(UUID player,String name,UUID operation,boolean consumed){return db.query(c->tx(c,sql->{
        String jobId,state;try(var p=sql.prepareStatement("SELECT job_id,operation_state FROM core_quest_item_ops WHERE operation_kind='EXIT' AND operation_id=? AND player_uuid=?"+lock())){p.setString(1,operation.toString());p.setString(2,player.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Brak pokwitowania");jobId=r.getString(1);state=r.getString(2);}}
        if(state.equals("DONE")||state.equals("CANCELLED"))return board(sql,player,name);if(!state.equals("PREPARED"))throw new IllegalArgumentException("Pokwitowanie wymaga kontroli");
        boolean hasJob=false;if(!jobId.isBlank())try(var p=sql.prepareStatement("SELECT 1 FROM core_quest_jobs WHERE job_id=?")){p.setString(1,jobId);try(var r=p.executeQuery()){hasJob=r.next();}}
        Job j=hasJob?job(sql,jobId,true):null;Account a=account(sql,player,name,true);if(!a.pending.equals(operation.toString()))throw new IllegalArgumentException("Blokada rezygnacji zmieniła się");
        if(consumed){
            var patron=QuestCatalog.Patron.parse(a.patron);if(j!=null)a.stats(patron).cancelled++;QuestRules.leave(a.stats(patron));a.stats(patron).trialUsed=true;a.patron="";a.active="";
            if(j!=null){refundDeliveries(sql,j,System.currentTimeMillis());j.state="CANCELLED";for(var member:j.members){pl.lokos.core.economy.IncomeBudget.release(sql,"quest:"+j.id+":"+member.player);UUID other=UUID.fromString(member.player);if(other.equals(player))continue;Account partner=account(sql,other,member.name,true);if(partner.active.equals(j.id)){partner.active="";save(sql,partner);}}}
        }else if(j!=null)j.state="ACTIVE";
        if(j!=null){save(sql,j);if(consumed)try(var p=sql.prepareStatement("DELETE FROM core_quest_actions WHERE job_id=?")){p.setString(1,j.id);p.executeUpdate();}}a.pending="";save(sql,a);
        try(var p=sql.prepareStatement("UPDATE core_quest_item_ops SET operation_state=?,before_payload=? WHERE operation_id=? AND operation_state='PREPARED'")){p.setString(1,consumed?"DONE":"CANCELLED");p.setBytes(2,new byte[0]);p.setString(3,operation.toString());if(p.executeUpdate()!=1)throw new SQLException("Zmieniono pokwitowanie");}
        try(var p=sql.prepareStatement("DELETE FROM core_inventory_restore_locks WHERE player_uuid=? AND snapshot_id=?")){p.setString(1,player.toString());p.setString(2,operation.toString());p.executeUpdate();}
        return board(sql,player,name);
    }));}
    public record ExitRecord(UUID operation,UUID player,String state,byte[] before,String kind){}
    public CompletableFuture<ExitRecord> exitRecord(UUID id){return db.query(c->{try(var p=c.prepareStatement("SELECT player_uuid,operation_state,before_payload,operation_kind FROM core_quest_item_ops WHERE operation_id=?")){p.setString(1,id.toString());try(var r=p.executeQuery()){if(!r.next())throw new IllegalArgumentException("Nie znaleziono pokwitowania rezygnacji");return new ExitRecord(id,UUID.fromString(r.getString(1)),r.getString(2),r.getBytes(3),r.getString(4));}}});}
    public CompletableFuture<Long> pendingExits(){return db.query(c->{try(var p=c.prepareStatement("SELECT COUNT(*) FROM core_quest_item_ops WHERE operation_state NOT IN ('DONE','CANCELLED')");var r=p.executeQuery()){r.next();return r.getLong(1);}});}
    public CompletableFuture<Appearance> cosmetic(UUID player,Set<String> shown,String particle){return saveCosmetic(player,shown,particle,null);}
    public CompletableFuture<Appearance> cosmetic(UUID player,Set<String> shown,String particle,String prefix){return saveCosmetic(player,shown,particle,Objects.requireNonNull(prefix));}
    private CompletableFuture<Appearance> saveCosmetic(UUID player,Set<String> shown,String particle,String prefix){return db.query(c->tx(c,sql->{
        var old=appearance(sql,player);if(!old.unlocked().containsAll(shown)||(!particle.equals("none")&&QuestCatalog.Patron.parse(particle)==null)||!particle.equals("none")&&!old.unlocked().contains(particle))throw new IllegalArgumentException("Najpierw zdobądź mistrzostwo NPC");
        String chosen=prefix==null?old.prefix():prefix;
        if(!chosen.isEmpty()&&(!old.unlocked().contains(chosen)||QuestCatalog.Patron.parse(chosen)==null))throw new IllegalArgumentException("Najpierw zdobądź mistrzostwo tego NPC");
        try(var p=sql.prepareStatement("DELETE FROM core_quest_cosmetics WHERE player_uuid=?")){p.setString(1,player.toString());p.executeUpdate();}
        try(var p=sql.prepareStatement("INSERT INTO core_quest_cosmetics(player_uuid,shown_json,particle,prefix_patron) VALUES(?,?,?,?)")){p.setString(1,player.toString());p.setString(2,JSON.toJson(shown));p.setString(3,particle);p.setString(4,chosen);p.executeUpdate();}return appearance(sql,player);
    }));}
    public CompletableFuture<List<QuestRules.Night>> nights(long now){return db.query(c->{List<QuestRules.Night> result=new ArrayList<>();try(var p=c.prepareStatement("SELECT window_id,starts_at,ends_at,patron,multiplier FROM core_quest_nights WHERE window_id LIKE 'v4:%' AND ends_at>? ORDER BY starts_at LIMIT 160")){p.setLong(1,now-QuestRules.DAY);try(var r=p.executeQuery()){while(r.next())result.add(new QuestRules.Night(r.getString(1),r.getLong(2),r.getLong(3),QuestCatalog.Patron.parse(r.getString(4)),r.getInt(5)));}}return List.copyOf(result);});}
    public CompletableFuture<Void> ensureNights(long now){return db.query(c->tx(c,sql->{
        var today=java.time.Instant.ofEpochMilli(now).atZone(QuestRules.ZONE).toLocalDate();
        // INSERT IGNORE is not free on a remote MySQL server: an unchanged hourly
        // schedule previously sent 136 entries over JDBC even with zero players.
        Set<String> existing=new HashSet<>();
        try(var p=sql.prepareStatement("SELECT window_id FROM core_quest_nights WHERE window_id LIKE 'v4:%'");var rows=p.executeQuery()){
            while(rows.next())existing.add(rows.getString(1));
        }
        int added=0;
        try(var p=sql.prepareStatement(insert()+" INTO core_quest_nights(window_id,starts_at,ends_at,patron,multiplier) VALUES(?,?,?,?,?)")){
            for(int day=-1;day<33;day++)for(var n:QuestRules.night(today.plusDays(day))){
                if(existing.contains(n.id()))continue;
                p.setString(1,n.id());p.setLong(2,n.starts());p.setLong(3,n.ends());p.setString(4,n.patron().id());p.setInt(5,n.multiplier());p.addBatch();added++;
            }
            if(added!=0)p.executeBatch();
        }
        try(var p=sql.prepareStatement("DELETE FROM core_quest_nights WHERE ends_at<?")){p.setLong(1,now-7*QuestRules.DAY);p.executeUpdate();}return null;
    }));}
    public CompletableFuture<List<Job>> history(UUID player,QuestCatalog.Patron patron){return db.query(c->{
        List<Job> result=new ArrayList<>();try(var p=c.prepareStatement("SELECT j.payload_json FROM core_quest_jobs j JOIN core_quest_members m ON m.job_id=j.job_id WHERE m.player_uuid=? AND m.patron=? AND j.job_state IN ('PAID','CANCELLED') ORDER BY j.created_at DESC LIMIT 10")){
            p.setString(1,player.toString());p.setString(2,patron.id());try(var r=p.executeQuery()){while(r.next())result.add(JSON.fromJson(r.getString(1),Job.class));}}
        return List.copyOf(result);
    });}
}
