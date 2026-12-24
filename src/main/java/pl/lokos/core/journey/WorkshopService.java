package pl.lokos.core.journey;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.*;
import pl.lokos.core.abyss.*;
import pl.lokos.core.combat.CombatManager;
import pl.lokos.core.database.DatabaseExecutor;
import pl.lokos.core.economy.EconomyManager;
import pl.lokos.core.helpers.*;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.manager.RegionManager;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.security.GuiInteractionPolicy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

/** One shared recovery tick. Inventory is saved with a receipt before SQL charges anything. */
public final class WorkshopService implements Listener,AutoCloseable {
    private final JavaPlugin plugin;private final SurvivalProgressService journey;private final SpecialItemService special;
    private final AbyssItems abyss;private final AbyssReactorManager reactors;private final PlotsManager plots;
    private final RegionManager regions;private final EconomyManager economy;private final CombatManager combat;
    private final pl.lokos.core.journey.events.SettlementEventRepository eventCatalog;
    private final Predicate<UUID> blocked;private final BooleanSupplier ready;private final WorkshopRepository repository;
    private final Set<UUID> busy=new HashSet<>(),loaded=new HashSet<>(),loading=new HashSet<>();
    private final Map<UUID,List<WorkshopRepository.Operation>> operations=new HashMap<>();
    private final Map<UUID,Long> cooldowns=new HashMap<>();private boolean closed;private long seconds;
    private static final NamespacedKey RECEIPT=new NamespacedKey("core","journey_input_receipt"),UNCERTAIN=new NamespacedKey("core","journey_input_uncertain");
    private record Inputs(ItemStack[] before,ItemStack[] after,List<String> consumed,String parent){}
    private static final class Menu implements InventoryHolder{
        public String guideActivity(){return relics?"visit_relics":"visit_workshop";}
        final UUID owner;final boolean relics;final Map<Integer,String> recipes=new HashMap<>();Inventory inventory;
        Menu(UUID owner,boolean relics){this.owner=owner;this.relics=relics;}public Inventory getInventory(){return inventory;}
    }
    public WorkshopService(JavaPlugin plugin,DatabaseExecutor db,SurvivalProgressService journey,SpecialItemService special,
                           AbyssItems abyss,AbyssReactorManager reactors,PlotsManager plots,RegionManager regions,
                           EconomyManager economy,CombatManager combat,Predicate<UUID> blocked,BooleanSupplier ready){
        this.plugin=plugin;this.repository=new WorkshopRepository(db);this.eventCatalog=new pl.lokos.core.journey.events.SettlementEventRepository(db,pl.lokos.core.config.GeneralConfig.active().eventDevelopment());this.journey=journey;this.special=special;this.abyss=abyss;
        this.reactors=reactors;this.plots=plots;this.regions=regions;this.economy=economy;this.combat=combat;this.blocked=blocked;this.ready=ready;
    }
    private java.util.function.ToIntBiFunction<String,Integer> energyQuote=(plot,base)->base;
    public void energyQuote(java.util.function.ToIntBiFunction<String,Integer> quote){energyQuote=Objects.requireNonNull(quote);}
    public CompletableFuture<Void> ready(){return repository.ready();}
    private boolean allowed(Player p){return !closed&&ready.getAsBoolean()&&p.isOnline()&&!blocked.test(p.getUniqueId());}
    private boolean calm(Player p){return allowed(p)&&!p.isDead()&&pl.lokos.core.security.GameplayAccess.allModes(p)&&!combat.tagged(p.getUniqueId(),System.currentTimeMillis());}
    private void main(Runnable work){if(!closed&&plugin.isEnabled())try{Bukkit.getScheduler().runTask(plugin,()->{if(!closed)work.run();});}catch(org.bukkit.plugin.IllegalPluginAccessException ignored){}}
    private void load(Player player){
        UUID id=player.getUniqueId();if(!allowed(player)||!loading.add(id))return;
        repository.pending(id).whenComplete((rows,error)->main(()->{
            loading.remove(id);if(!player.isOnline())return;
            if(error!=null){plugin.getLogger().warning("Nie wczytano warsztatu "+id+": "+error);return;}
            operations.put(id,rows);loaded.add(id);
        }));
    }
    private WorkshopRepository.Operation pending(Player p){var rows=operations.get(p.getUniqueId());return rows==null||rows.isEmpty()?null:rows.getFirst();}
    public void tick(){
        if(closed||!ready.getAsBoolean())return;seconds++;
        for(Player p:Bukkit.getOnlinePlayers()){
            if(!allowed(p))continue;UUID id=p.getUniqueId();
            if(!loaded.contains(id)){load(p);continue;}
            var op=pending(p);if(op==null||seconds%15!=0||!calm(p)||busy.contains(id))continue;
            if(op.state().equals("PREPARED"))reconcile(p,op);
            else if((op.state().equals("INPUTS")||op.state().equals("PAID"))&&atStation(p,op.plot()))resume(p,op);
        }
        if(seconds%300==0)cooldowns.entrySet().removeIf(e->e.getValue()<System.currentTimeMillis());
    }
    private void reconcile(Player p,WorkshopRepository.Operation op){
        String receipt=p.getPersistentDataContainer().get(RECEIPT,PersistentDataType.STRING);
        String uncertain=p.getPersistentDataContainer().get(UNCERTAIN,PersistentDataType.STRING);
        String target=WorkshopRecoveryPolicy.state(op.id().toString(),receipt,uncertain);
        UUID id=p.getUniqueId();if(!busy.add(id))return;
        repository.acknowledge(op.id(),id,target).whenComplete((done,error)->main(()->{busy.remove(id);load(p);
            if(target.equals("REVIEW")&&allowed(p))Messages.error(p,"Twoja praca w warsztacie została przerwana. Napisz na /helpop — administracja ją sprawdzi.");
        }));
    }
    private int quote(Player p,int base){var at=plots.at(p.getLocation());return energyQuote.applyAsInt(at==null?"":at.id(),base);}
    private boolean atStation(Player p,String plot){var at=plots.at(p.getLocation());return at!=null&&at.id().equals(plot)&&at.manager(p.getUniqueId());}
    private static ItemStack[] copy(ItemStack[] items){return Arrays.stream(items).map(i->i==null?null:i.clone()).toArray(ItemStack[]::new);}
    private boolean matches(ItemStack item,WorkshopRecipes.Ingredient ingredient){
        if(item==null||item.getType().isAir())return false;
        return switch(ingredient.kind()){
            case "vanilla"->item.isSimilar(new ItemStack(Material.valueOf(ingredient.id())));
            case "special"->special.isSpecial(item.clone(),ingredient.id())&&special.relicStage(item).isEmpty();
            case "abyss"->abyss.is(item,ingredient.id());
            case "relic"->special.isSpecial(item.clone(),"ostrze_komety")&&special.relicStage(item).equals(ingredient.id());
            default->false;
        };
    }
    private Inputs inputs(Player p,WorkshopRecipes.Recipe recipe){
        ItemStack[] before=copy(p.getInventory().getStorageContents()),after=copy(before);var consumed=new ArrayList<String>();String parent="";
        for(var ingredient:recipe.ingredients()){
            int remaining=ingredient.amount();
            for(int i=0;i<after.length&&remaining>0;i++){
                ItemStack item=after[i];if(!matches(item,ingredient))continue;
                int amount=Math.min(remaining,item.getAmount());ItemStack taken=item.clone();taken.setAmount(amount);
                consumed.add(Base64.getEncoder().encodeToString(taken.serializeAsBytes()));
                if(ingredient.kind().equals("relic"))parent=special.relicInstance(taken);
                remaining-=amount;if(amount==item.getAmount())after[i]=null;else item.setAmount(item.getAmount()-amount);
            }
            if(remaining>0)throw new IllegalArgumentException("Brakuje składnika: "+WorkshopRecipes.ingredientName(ingredient.id())+" × "+remaining);
        }
        return new Inputs(before,after,List.copyOf(consumed),parent);
    }
    /** The recipe tile shows the finished product, not a crafting table for every recipe. */
    private Material output(String output){
        String[] id=output.split(":",2);var def=id[0].equals("special")?special.config().get(id[1]):null;
        return def!=null?Material.valueOf(def.material()):id[0].equals("potion")?Material.POTION:Material.CRAFTING_TABLE;
    }
    private static String model(String output){return switch(output){
        case "potion:fire"->"journey_fire_tonic";case "potion:fall"->"journey_fall_tonic";
        default->output.startsWith("relic:")?"relic_komety_"+output.substring(6):output.startsWith("special:")?output.substring(8):"";
    };}
    private ItemStack product(WorkshopRecipes.Recipe recipe,UUID nonce,String author){
        String[] output=recipe.output().split(":",2);ItemStack item;
        if(output[0].equals("event"))item=special.eventSouvenir(recipe.id(),nonce,author);
        else if(output[0].equals("relic"))item=special.markRelic(special.create("ostrze_komety"),nonce,output[1]);
        else if(output[0].equals("special"))item=special.create(output[1]);
        else{
            item=new ItemStack(Material.POTION);PotionMeta meta=(PotionMeta)item.getItemMeta();
            boolean fire=output[1].equals("fire");meta.setColor(fire?Color.ORANGE:Color.AQUA);
            meta.displayName(pl.lokos.core.helpers.ItemStyle.name("&#70D6E8"+recipe.title()));
            pl.lokos.core.items.CoreItemModels.apply(meta,fire?"journey_fire_tonic":"journey_fall_tonic");
            meta.addCustomEffect(new PotionEffect(fire?PotionEffectType.FIRE_RESISTANCE:PotionEffectType.SLOW_FALLING,180*20,0),true);
            meta.addCustomEffect(new PotionEffect(fire?PotionEffectType.ABSORPTION:PotionEffectType.SPEED,90*20,0),true);
            meta.lore(pl.lokos.core.helpers.GuiTheme.lore("&#FFE47ADziałanie",
                    fire?"&7Odporność na ogień I przez 180 sekund.":"&7Powolne opadanie I przez 180 sekund.",
                    "&#FFE47ABonusy i parametry",fire?"&7Absorpcja I przez 90 sekund.":"&7Szybkość I przez 90 sekund.",
                    "&7Wypicie zużywa 1 tonik; jest to mikstura do wypicia."));item.setItemMeta(meta);
        }
        var meta=item.getItemMeta();meta.getPersistentDataContainer().set(new NamespacedKey("core","journey_product_id"),PersistentDataType.STRING,nonce.toString());var lore=new ArrayList<net.kyori.adventure.text.Component>();if(meta.lore()!=null)lore.addAll(meta.lore());
        lore.add(Colors.color("&#BBC8D7Wykonawca: "+author));
        if(output[0].equals("relic")){
            String stage=output[1];lore.add(Colors.color("&#FFE47AEtap reliktu: "+stage+"."));
            lore.add(Colors.color(stage.equals("uspiony")?"&7Brak aktywnego impulsu; rozwiń relikt w warsztacie.":
                    "&7Skradanie + PPM: "+(stage.equals("zamieci")?"Spowolnienie II":stage.equals("pustki")?"Podświetlenie I":"Słabość I")+" przez 5 sekund."));
            lore.add(Colors.color("&7Zasięg: 5 bloków w poziomie i 3 w pionie; odnowienie: 90 sekund."));
            lore.add(Colors.color("&7Działa na naturalne potwory poza regionami i działkami; bez bonusu PvP."));
        }
        meta.lore(pl.lokos.core.helpers.GuiLore.components(lore));item.setItemMeta(meta);return item;
    }
    private void begin(Player p,WorkshopRecipes.Recipe recipe){
        UUID id=p.getUniqueId();if(!calm(p)||!loaded.contains(id)||!busy.add(id))return;
        if(pending(p)!=null){busy.remove(id);Messages.error(p,"Najpierw rozlicz poprzednią pracę.");return;}
        WorkshopRepository.Operation op;Inputs input;
        try{
            if(!recipe.available(journey.profile(id)))throw new IllegalArgumentException("Brakuje osobistych wymaganych prób.");
            var at=plots.at(p.getLocation());if(at==null||!at.manager(id))throw new IllegalArgumentException("Stań przy reaktorze na działce, którą zarządzasz.");
            var station=reactors.state().get(at.id());
            if(station==null||reactors.state().hold(at.id())!=null||!station.module().equals(recipe.module())||station.level()<recipe.level()||station.energy()<quote(p,recipe.energy()))
                throw new IllegalArgumentException("Wymagane stanowisko: "+WorkshopRecipes.station(recipe.module())+", poziom "+recipe.level()+", energia "+recipe.energy()+".");
            if(economy.money(id)<recipe.fee())throw new IllegalArgumentException("Brakuje pieniędzy na wykonanie.");
            input=inputs(p,recipe);UUID nonce=UUID.randomUUID();
            op=new WorkshopRepository.Operation(nonce,id,p.getName(),at.id(),recipe.id(),input.parent,"PREPARED",input.consumed,product(recipe,nonce,p.getName()).serializeAsBytes(),recipe.fee(),quote(p,recipe.energy()),System.currentTimeMillis());
        }catch(RuntimeException error){busy.remove(id);Messages.error(p,error.getMessage());return;}
        repository.prepare(op).whenComplete((saved,error)->main(()->{
            if(error!=null){busy.remove(id);load(p);if(allowed(p))Messages.error(p,"Praca się nie rozpoczęła. Materiały zostały w ekwipunku.");return;}
            if(!calm(p)||!atStation(p,op.plot())||!Arrays.equals(input.before,p.getInventory().getStorageContents())){
                repository.acknowledge(op.id(),id,"CANCELLED").whenComplete((v,e)->main(()->{busy.remove(id);load(p);}));return;
            }
            try{
                p.getInventory().setStorageContents(input.after);
                p.getPersistentDataContainer().set(RECEIPT,PersistentDataType.STRING,op.id().toString());
                p.getPersistentDataContainer().remove(UNCERTAIN);p.saveData();
            }catch(RuntimeException failure){
                p.getPersistentDataContainer().set(UNCERTAIN,PersistentDataType.STRING,op.id().toString());
                try{p.saveData();}catch(RuntimeException saveFailure){pl.lokos.core.diagnostics.ErrorReport.report(WorkshopService.class,"zapis danych gracza po warsztacie",saveFailure);}
                repository.acknowledge(op.id(),id,"REVIEW").whenComplete((v,e)->main(()->{busy.remove(id);load(p);}));
                plugin.getLogger().severe("Niepewny zapis ekwipunku warsztatu "+op.id()+": "+failure);return;
            }
            repository.acknowledge(op.id(),id,"INPUTS").whenComplete((done,ackError)->main(()->{
                busy.remove(id);load(p);
                if(ackError==null&&calm(p))resume(p,op.state("INPUTS"));
            }));
        }));
    }
    private void resume(Player p,WorkshopRepository.Operation op){
        UUID id=p.getUniqueId();if(!calm(p)||!atStation(p,op.plot())||!busy.add(id))return;
        if(!Set.of("INPUTS","PAID").contains(op.state())){busy.remove(id);return;}
        CompletableFuture<?> payment=op.state().equals("PAID")?CompletableFuture.completedFuture(null)
                :economy.journeyTransaction(id,p.getName(),-op.fee(),"journey:craft:"+op.id(),repository.pay(op.id(),id));
        payment.thenCompose(done->{var recipe=WorkshopRecipes.get(op.recipe());return reactors.workshop(op.plot(),recipe.module(),recipe.level(),op.energy(),repository.finish(op.id(),id));})
                .whenComplete((done,error)->main(()->{
                    busy.remove(id);load(p);journey.refresh(p);
                    if(!allowed(p))return;
                    if(error==null)Messages.success(p,"Wykonano: "+WorkshopRecipes.get(op.recipe()).title()+". Odbierz przez /odbierz.");
                    else Messages.info(p,"Brakuje pieniędzy lub energii. Uzupełnij je i dokończ pracę w warsztacie albo ją anuluj. Materiały są bezpieczne.");
                }));
    }
    private void cancel(Player p){
        var op=pending(p);UUID id=p.getUniqueId();if(op==null||!calm(p)||!busy.add(id))return;
        CompletableFuture<?> work;
        if(op.state().equals("INPUTS"))work=repository.cancelUnpaid(op.id(),id);
        else if(op.state().equals("PAID"))work=economy.journeyTransaction(id,p.getName(),op.fee(),"journey:refund:"+op.id(),repository.cancelPaid(op.id(),id));
        else{busy.remove(id);Messages.error(p,"Tę pracę musi sprawdzić administracja. Napisz na /helpop.");return;}
        work.whenComplete((done,error)->main(()->{busy.remove(id);load(p);if(allowed(p)){
            if(error==null)Messages.success(p,"Anulowano pracę. Materiały: /odbierz. Pobrana opłata została zwrócona.");else Messages.error(p,"Nie anulowano pracy; spróbuj ponownie po wczytaniu stanu.");
        }}));
    }
    private ActionConfirmation confirmations;
    public void setConfirmations(ActionConfirmation value){confirmations=Objects.requireNonNull(value);}
    private void confirm(Player p,String title,String cost,String result,Runnable action,Runnable back){
        if(confirmations==null){Messages.info(p,"Panel potwierdzenia jest jeszcze niedostępny.");return;}
        confirmations.open(p,title,cost,result,()->calm(p),action,back);
    }
    private java.util.function.Consumer<Player> eventProjects;
    public void setEventProjects(java.util.function.Consumer<Player> opener){eventProjects=Objects.requireNonNull(opener);}
    public void open(Player p,boolean relics){
        if(plots.memberPlot(p)==null){journey.open(p);return;}
        if(!calm(p)){Messages.info(p,"Warsztat jest teraz niedostępny. Spróbuj po zakończeniu walki.");return;}
        SurvivalProgress profile=journey.profile(p.getUniqueId());if(profile==null)return;
        if(!loaded.contains(p.getUniqueId())){load(p);Messages.info(p,"Wczytuję warsztat. Otwórz go ponownie za chwilę.");return;}
        if(relics){render(p,true,Map.of());return;}
        String plot=plots.memberPlot(p).id();Inventory previous=p.getOpenInventory().getTopInventory();
        eventCatalog.workshopRights(p.getUniqueId(),plot).whenComplete((rights,error)->main(()->{
            var current=plots.memberPlot(p);if(!calm(p)||current==null||!current.id().equals(plot)||p.getOpenInventory().getTopInventory()!=previous)return;
            if(error!=null){Messages.error(p,"Nie wczytano odblokowań warsztatu.");return;}render(p,false,rights);
        }));
    }
    private void render(Player p,boolean relics,Map<String,pl.lokos.core.journey.events.SettlementEventRepository.WorkshopRight> rights){
        SurvivalProgress profile=journey.profile(p.getUniqueId());if(profile==null||plots.memberPlot(p)==null)return;
        Menu holder=new Menu(p.getUniqueId(),relics);Inventory inv=Bukkit.createInventory(holder,54,Colors.guiTitle(GuiTheme.title(relics?"RELIKTY KOMETY":"WARSZTAT DZIAŁKI")));holder.inventory=inv;ProfileGuiStyle.fill(inv);
        inv.setItem(4,GuiTheme.button(Material.CRAFTING_TABLE,"&#70D6E8"+(relics?"Osobiste próby i rozwój":"Warsztat Twojej działki"),
                relics?"&#BBC8D7Próby: meteoryt "+profile.count("meteor")+", Tytan "+profile.count("titan")+", Otchłań "+profile.count("abyss"):"&#BBC8D7Robisz tu przedmioty, których nie zrobisz w stole.",
                "&#E8EEF6Potrzebujesz: &#FFE47Amateriałów, pieniędzy i energii reaktora","&#BBC8D7Pracę zaczyna właściciel lub zarządca, stojąc na działce.","&#89E5B0Gotowy przedmiot odbierzesz przez /odbierz."));
        int[] slots={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34};int n=0;
        for(var recipe:WorkshopRecipes.ALL){if(recipe.output().startsWith("relic:")!=relics)continue;
            List<String> lore=new ArrayList<>();lore.add("&#E8EEF6Koszt: &#FFE47A"+EconomyManager.format(recipe.fee())+" $ i "+quote(p,recipe.energy())+" energii");
            lore.add("&#E8EEF6Reaktor: &#FFE47Amoduł "+WorkshopRecipes.station(recipe.module())+", poziom "+recipe.level()+" lub wyższy");
            if(recipe.output().equals("potion:fire"))lore.add("&#71DC93Odporność na ogień 3 minuty i dodatkowe serca 90 s.");
            if(recipe.output().equals("potion:fall"))lore.add("&#71DC93Powolne opadanie 3 minuty i szybkość 90 s.");
            for(var trial:recipe.trials().entrySet())lore.add((profile.count(trial.getKey())>=trial.getValue()?"&#89E5B0":"&#FF727F")+"Najpierw pokonaj lub zdobądź: "+WorkshopRecipes.trialName(trial.getKey())+" "+Math.min(profile.count(trial.getKey()),trial.getValue())+"/"+trial.getValue());
            for(var ingredient:recipe.ingredients())lore.add("&#BBC8D7"+ingredient.amount()+" × "+WorkshopRecipes.ingredientName(ingredient.id()));
            if(pl.lokos.core.journey.events.EventWorkshopCatalog.get(recipe.id())!=null){
                lore.add("&#B58AFFWymaga ukończonego projektu Twojej osady.");
                lore.add("&#BBC8D7"+pl.lokos.core.journey.events.EventWorkshopCatalog.requirement(recipe.id()));
                lore.add("&#BBC8D7Jedna sztuka na gracza w jednym wydarzeniu.");
            }
            var souvenir=pl.lokos.core.journey.events.EventWorkshopCatalog.get(recipe.id());var right=rights.get(recipe.id());
            var config=pl.lokos.core.config.GeneralConfig.active();
            boolean selectable=souvenir==null||config.eventIntegration().enabled()&&config.eventDevelopment().enabled()&&config.eventDevelopment().workshopEnabled()&&right!=null&&!right.alreadyCrafted();
            lore.add(!selectable?right!=null&&right.alreadyCrafted()?"&#89E5B0Masz już pamiątkę z tego wydarzenia.":"&#FF727FZablokowane. Ukończcie projekt osady.":recipe.available(profile)?"&#70D6E8Kliknij, aby wykonać":"&#FF727FNajpierw spełnij czerwone wymagania.");
            int slot=slots[n++];if(selectable)holder.recipes.put(slot,recipe.id());
            Material icon=souvenir!=null?Material.valueOf(souvenir.material()):relics?Material.NETHERITE_SWORD:output(recipe.output());
            ItemStack card=selectable?GuiTheme.action(icon,"&#70D6E8"+recipe.title(),lore.toArray(String[]::new)):GuiTheme.button(icon,"&#A8B7C9"+recipe.title(),lore.toArray(String[]::new));
            String model=souvenir!=null?souvenir.model():model(recipe.output());
            if(!model.isEmpty()){var meta=card.getItemMeta();pl.lokos.core.items.CoreItemModels.apply(meta,model);card.setItemMeta(meta);}inv.setItem(slot,card);
        }
        SystemPanels.explain(inv,relics?"relics":"workshop","Wybierz recepturę. Potrzebujesz materiałów, pieniędzy i energii reaktora.");
        var op=pending(p);inv.setItem(40,GuiTheme.button(Material.CLOCK,"&#FFE47A"+(op==null?"Brak pracy w toku":"Praca: "+switch(op.state()){case "PREPARED"->"przygotowanie";case "INPUTS"->"materiały oddane, brakuje pieniędzy";case "PAID"->"opłacona, brakuje energii";default->"sprawdza ją administracja";}),op==null?"&#BBC8D7Wybierz recepturę, aby zacząć.":"&#70D6E8Uzupełnij, czego brakuje, i kliknij, aby dokończyć"));
        if(eventProjects!=null)inv.setItem(42,GuiTheme.action(Material.AMETHYST_SHARD,"&#B58AFFProjekty osady","&#BBC8D7Ukończone projekty odblokowują pamiątki z wydarzeń.","&#70D6E8Kliknij, aby otworzyć"));
        inv.setItem(45,GuiTheme.action(Material.COMPASS,"&#70D6E8Rozwój działki"));inv.setItem(49,GuiTheme.action(Material.BARRIER,"&#FF737FZamknij"));
        inv.setItem(50,GuiTheme.action(Material.RED_DYE,"&#FF737FAnuluj pracę","&#BBC8D7Materiały wrócą do /odbierz, a pieniądze na konto."));p.openInventory(inv);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Menu m))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(m.owner)||!calm(p)||!GuiInteractionPolicy.action(e.getRawSlot(),54,e.getClick(),e.getCursor().getType().isAir()))return;
        int slot=e.getRawSlot();main(()->{if(calm(p)&&p.getOpenInventory().getTopInventory()==m.inventory)activate(p,m,slot);});
    }
    private void activate(Player p,Menu m,int slot){
        if(slot==42&&eventProjects!=null){eventProjects.accept(p);return;}
        if(slot==49){p.closeInventory();return;}if(slot==45){journey.open(p);return;}
        if(slot==50){p.closeInventory();cancel(p);return;}if(slot==40){var op=pending(p);p.closeInventory();if(op!=null){if(op.state().equals("PREPARED"))reconcile(p,op);else resume(p,op);}return;}
        String recipe=m.recipes.get(slot);if(recipe!=null){var r=WorkshopRecipes.get(recipe);int energy=quote(p,r.energy());
            confirm(p,"Wykonaj: "+r.title(),EconomyManager.format(r.fee())+" $, "+energy+" energii oraz składniki z receptury.",
                    "Gotowy przedmiot w /odbierz. Poprzedni etap reliktu zostanie zużyty, jeśli receptura go wymaga.",()->{
                        if(quote(p,r.energy())>energy){Messages.info(p,"Zmienił się koszt energii. Sprawdź nową cenę przed wykonaniem.");open(p,m.relics);return;}
                        begin(p,r);
                    },()->open(p,m.relics));}
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=false)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Menu)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.MONITOR)public void ability(PlayerInteractEvent e){
        if(e.useItemInHand()==org.bukkit.event.Event.Result.DENY)return; // air clicks always arrive cancelled; the item's own flag decides
        Player p=e.getPlayer();if(e.getHand()!=EquipmentSlot.HAND||!e.getAction().name().startsWith("RIGHT_CLICK")||!p.isSneaking()||!calm(p))return;
        ItemStack item=e.getItem();String stage=special.relicStage(item);
        if(stage.isEmpty()||stage.equals("uspiony")||!special.isSpecial(item.clone(),"ostrze_komety")||regions.at(p.getLocation())!=null||regions.inHalo(p.getLocation())||plots.at(p.getLocation())!=null)return;
        long now=System.currentTimeMillis();UUID id=p.getUniqueId();if(cooldowns.getOrDefault(id,0L)>now)return;
        boolean affected=false;
        for(Entity entity:p.getNearbyEntities(5,3,5))if(entity instanceof Monster mob
                &&mob.getEntitySpawnReason().name().equals("NATURAL")&&regions.at(mob.getLocation())==null&&!regions.inHalo(mob.getLocation())&&plots.at(mob.getLocation())==null){
            PotionEffectType effect=stage.equals("zamieci")?PotionEffectType.SLOWNESS:stage.equals("pustki")?PotionEffectType.GLOWING:PotionEffectType.WEAKNESS;
            mob.addPotionEffect(new PotionEffect(effect,100,stage.equals("zamieci")?1:0));affected=true;
        }
        if(affected){cooldowns.put(id,now+90_000);p.getWorld().spawnParticle(Particle.ENCHANT,p.getLocation().add(0,1,0),30,1,.4,1,0);p.playSound(p.getLocation(),Sound.BLOCK_AMETHYST_BLOCK_CHIME,.7f,1.2f);}
    }
    @EventHandler public void quit(PlayerQuitEvent e){UUID id=e.getPlayer().getUniqueId();operations.remove(id);loaded.remove(id);loading.remove(id);}
    public void close(){closed=true;operations.clear();loaded.clear();loading.clear();busy.clear();cooldowns.clear();}
}
