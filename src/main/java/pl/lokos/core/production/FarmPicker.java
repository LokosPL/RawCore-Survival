package pl.lokos.core.production;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.helpers.PolishMaterials;
import pl.lokos.core.plots.FarmSearch;
import pl.lokos.core.plots.PlotIndustry;
import pl.lokos.core.plots.PlotsManager;
import pl.lokos.core.plots.PlotsState;

/** "Wybór farm": every separate field the farmer spirit found on the plot; the owner chooses which ones it serves. */
public final class FarmPicker {
    private static final int[] GRID={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34};
    /** What stands on the fields is read from the world, so an open window looks again only every few seconds. */
    private static final long LOOK_MS=4_000L;
    private record Look(long at,List<FarmSearch.Farm> farms,List<PlotsManager.FarmView> views){}
    private final JavaPlugin plugin;
    private final PlotsManager plots;
    private final ProductionMenu menus;
    private final BiConsumer<Player,String> back;
    private final Map<String,Look> looks=new HashMap<>();
    private final Set<String> saving=new java.util.HashSet<>();

    public FarmPicker(JavaPlugin plugin,PlotsManager plots,ProductionMenu menus,BiConsumer<Player,String> back){
        this.plugin=plugin;this.plots=plots;this.menus=menus;this.back=back;
    }
    private Look look(PlotsState.Plot plot){
        long now=System.currentTimeMillis();
        Look old=looks.get(plot.id());
        if(old!=null&&now-old.at()<LOOK_MS)return old;
        looks.values().removeIf(look->now-look.at()>60_000L);
        var farms=plots.farms(plot.id());
        var fresh=new Look(now,farms,farms.stream().limit(GRID.length).map(farm->plots.farmView(plot,farm)).toList());
        looks.put(plot.id(),fresh);
        return fresh;
    }
    private PlotsState.Plot plot(Player player,String id){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayUse(player,plot,"magazyn"))throw new ProductionMenu.Gone();
        return plot;
    }
    private List<String> skipped(String id){return plots.state().meta(id).industry().farm().skipped();}

    public void open(Player player,String id){
        menus.open(player,54,"Wybór farm",view->{
            var plot=plot(player,id);var look=look(plot);var skipped=skipped(id);boolean manager=plots.mayManage(player,plot);
            long chosen=look.farms().stream().filter(farm->!farm.skipped(skipped)).count();
            view.put(4,Material.ALLAY_SPAWN_EGG,"&#89E5B0Które farmy zbiera Duszek?",List.of(
                    "&#E8EEF6Znalezione farmy: &#FFE47A"+look.farms().size(),"&#E8EEF6Duszek zbiera z: &#89E5B0"+chosen,
                    "&#BBC8D7Duszek sam znajduje pola i poznaje, co na nich rośnie.","&#BBC8D7Osobna farma to pole na innym poziomie,","&#BBC8D7za przerwą 2 bloków albo z inną uprawą za przerwą 1 bloku."),null);
            for(int i=0;i<look.views().size();i++){
                var farm=look.farms().get(i);var seen=look.views().get(i);boolean on=!farm.skipped(skipped);
                var lines=new ArrayList<String>();
                lines.add(on?"&#89E5B0Duszek tu zbiera":"&#FF727FDuszek omija tę farmę");
                lines.add("&#E8EEF6Miejsce: &#FFE47A"+farm.x()+", "+farm.y()+", "+farm.z()+" &#BBC8D7("+where(player,plot,farm)+")");
                lines.add("&#E8EEF6Pola: &#FFE47A"+farm.size());
                lines.add(seen.loaded()?"&#E8EEF6Gotowe do zbioru: &#FFE47A"+seen.ripe():"&#BBC8D7Podejdź bliżej, aby zobaczyć plony.");
                if(farm.mixed()){
                    lines.add("&#E8EEF6Rosną: &#FFE47A"+String.join(", ",farm.crops().stream().map(PolishMaterials::name).toList()));
                    lines.add("&#BBC8D7Te uprawy rosną tuż obok siebie, więc wybierasz je razem.");lines.add("&#BBC8D7Zrób między nimi przerwę 1 bloku, a będą osobno.");
                }else if(farm.crops().isEmpty())lines.add("&#BBC8D7Nic tu jeszcze nie rosło.");
                lines.add(" ");
                if(manager){
                    lines.add("&#70D6E8Lewy klik: "+(on?"omijaj tę farmę":"zbieraj z tej farmy"));
                    if(look.farms().size()>1)lines.add("&#70D6E8Prawy klik: zbieraj tylko stąd");
                }else lines.add("&#FF727FWybiera właściciel albo zarządca.");
                Material icon=farm.crops().isEmpty()?Material.IRON_HOE:farm.mixed()?Material.COMPOSTER:Material.matchMaterial(farm.crops().getFirst());
                if(icon==null||!icon.isItem())icon=Material.WHEAT;
                var item=pl.lokos.core.helpers.GuiTheme.button(icon,(on?"&#89E5B0":"&#BBC8D7")+kind(farm),lines.toArray(String[]::new));
                if(on)item.editMeta(meta->meta.setEnchantmentGlintOverride(true));
                view.put(GRID[i],item,manager?(p,click)->choose(p,id,farm,click.isRightClick()):null);
            }
            if(look.farms().isEmpty())view.put(22,Material.GRAY_DYE,"&#BBC8D7Nie widać jeszcze żadnej farmy",plot.farmer()==0
                    ?List.of("&#FFB366Duszek nie jest kupiony.","&#BBC8D7Kup go w panelu Duszka Farmera.")
                    :List.of("&#BBC8D7Duszek rozgląda się co 20 sekund.","&#BBC8D7Zrób ziemię uprawną blisko wody i chwilę poczekaj."),null);
            if(!look.farms().isEmpty())view.put(47,Material.SPYGLASS,"&#9CF2FFPokaż farmy w terenie",List.of("&#89E5B0Zielone iskry: &#BBC8D7Duszek tu zbiera.",
                    "&#FFB366Pomarańczowe: &#BBC8D7Duszek omija.","&#70D6E8Kliknij, aby zobaczyć"),(p,click)->{p.closeInventory();show(p,id);});
            if(manager&&!skipped.isEmpty())view.put(51,Material.LIME_DYE,"&#89E5B0Zbieraj ze wszystkich",List.of("&#70D6E8Kliknij, aby włączyć każdą farmę"),(p,click)->save(p,id,List.of(),"Duszek zbiera ze wszystkich farm."));
            view.back(49,"Wróć do Duszka",p->back.accept(p,id));
        });
    }
    /** "12 m na północ": from the player, or from the plot core when the player is elsewhere. */
    private static String where(Player player,PlotsState.Plot plot,FarmSearch.Farm farm){
        Location at=player.getLocation();
        boolean here=at.getWorld().getUID().toString().equals(plot.world())&&Math.hypot(farm.x()-at.getX(),farm.z()-at.getZ())<200;
        return distance(farm.x()+.5-(here?at.getX():plot.x()+.5),farm.z()+.5-(here?at.getZ():plot.z()+.5))+(here?" od Ciebie":" od rdzenia");
    }
    /** "Farma marchewek", "Farma mieszana" or "Puste pole". */
    static String kind(FarmSearch.Farm farm){
        if(farm.crops().isEmpty())return "Puste pole";
        if(farm.mixed())return "Farma mieszana";
        return "Farma "+switch(farm.crops().getFirst()){
            case "WHEAT"->"pszenicy";case "CARROT"->"marchewek";case "POTATO"->"ziemniaków";case "BEETROOT"->"buraków";case "NETHER_WART"->"brodawek";
            case "COCOA_BEANS"->"kakao";case "SWEET_BERRIES"->"słodkich jagód";case "TORCHFLOWER"->"ogniokwiatów";default->PolishMaterials.name(farm.crops().getFirst());
        };
    }
    static String distance(double x,double z){
        long far=Math.round(Math.hypot(x,z));
        if(far<3)return "tuż obok";
        String side=Math.abs(x)>2*Math.abs(z)?x>0?"na wschód":"na zachód":Math.abs(z)>2*Math.abs(x)?z>0?"na południe":"na północ"
                :"na "+(z>0?"południowy ":"północny ")+(x>0?"wschód":"zachód");
        return far+" m "+side;
    }
    private void choose(Player player,String id,FarmSearch.Farm farm,boolean only){
        var farms=plots.farms(id);var skipped=new ArrayList<>(skipped(id));
        if(only){
            skipped.clear();
            for(var other:farms)if(!other.place().equals(farm.place()))skipped.add(other.place());
            if(skipped.size()>PlotIndustry.Farm.MAX_SKIPPED){Messages.error(player,"Na działce jest za dużo osobnych farm. Wyłącz je pojedynczo.");return;}
            save(player,id,skipped,"Duszek zbiera teraz tylko z tej farmy.");
            return;
        }
        if(farm.skipped(skipped)){
            skipped.removeIf(place->farm.skipped(List.of(place)));
            save(player,id,skipped,"Duszek będzie zbierał z tej farmy.");
        }else{
            // Places whose field no longer exists only take up room; forget them when the list is long.
            if(skipped.size()>=PlotIndustry.Farm.MAX_SKIPPED)skipped.removeIf(place->farms.stream().noneMatch(other->other.skipped(List.of(place))));
            if(skipped.size()>=PlotIndustry.Farm.MAX_SKIPPED){Messages.error(player,"Możesz wyłączyć najwyżej "+PlotIndustry.Farm.MAX_SKIPPED+" farm.");return;}
            skipped.add(farm.place());
            save(player,id,skipped,"Duszek będzie omijał tę farmę.");
        }
    }
    private void save(Player player,String id,List<String> skipped,String done){
        var plot=plots.state().plots().get(id);
        if(plot==null||!plots.mayManage(player,plot)){Messages.error(player,"Farmy wybiera właściciel albo zarządca.");return;}
        if(!saving.add(id)){Messages.info(player,"Poprzednia zmiana jeszcze się zapisuje.");return;}
        plots.industry(old->{
            if(!old.plots().containsKey(id))throw new IllegalArgumentException("Ta działka już nie istnieje.");
            return old.withMeta(id,m->m.withIndustry(m.industry().withFarm(m.industry().farm().withSkipped(skipped))));
        }).whenComplete((ok,error)->{if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->{
            saving.remove(id);
            if(error!=null){plugin.getLogger().log(Level.WARNING,"Wybór farm działki "+id,error);Messages.error(player,"Nie udało się zapisać. Spróbuj ponownie.");return;}
            if(player.isOnline()){Messages.success(player,done);menus.refresh(player);}
        });});
    }
    /** Sparks over every farm for ten seconds, only for this player. */
    private void show(Player player,String id){
        var plot=plots.state().plots().get(id);
        World world=plot==null?null:Bukkit.getWorld(java.util.UUID.fromString(plot.world()));
        if(world==null||player.getWorld()!=world){Messages.info(player,"Wróć na działkę, aby zobaczyć farmy.");return;}
        var farms=plots.farms(id);var skipped=skipped(id);
        Messages.info(player,"Farmy świecą przez 10 sekund. Zielone zbiera Duszek, pomarańczowe omija.");
        new org.bukkit.scheduler.BukkitRunnable(){
            int step;
            @Override public void run(){
                if(++step>20||!player.isOnline()||player.getWorld()!=world){cancel();return;}
                int left=400;
                for(var farm:farms){
                    var dust=new Particle.DustOptions(farm.skipped(skipped)?Color.fromRGB(0xFFB366):Color.fromRGB(0x89E5B0),1.4f);
                    int every=Math.max(1,farm.size()/60);
                    for(int i=step%every;i<farm.size()&&left>0;i+=every,left--){
                        var field=farm.fields().get(i);
                        player.spawnParticle(Particle.DUST,field.x()+.5,field.y()+1.3,field.z()+.5,1,.1,.1,.1,0,dust);
                    }
                    for(int up=0;up<8;up++)player.spawnParticle(Particle.DUST,farm.x()+.5,farm.y()+2+up*.5,farm.z()+.5,1,0,0,0,0,dust);
                }
            }
        }.runTaskTimer(plugin,0L,10L);
    }
}
