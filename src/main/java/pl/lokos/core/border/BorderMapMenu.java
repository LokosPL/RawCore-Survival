package pl.lokos.core.border;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.Messages;
import pl.lokos.core.quests.CartographerProgress;
import pl.lokos.core.quests.QuestData;
import pl.lokos.core.quests.QuestService;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Existing map layout, with a read-only, SQL-confirmed cartographer overlay. */
public final class BorderMapMenu implements Listener {
    private static final class Screen implements InventoryHolder {
        final UUID viewer;
        Inventory inventory;
        String lastRendered;boolean exploration=true;
        String job;
        java.util.Set<ExplorationService.Sector> visited=java.util.Set.of();
        String visitedKey;boolean visitedLoading;long visitedRetry,visitedRequest,visitedRevision;
        CartographerProgress.View progress;
        CartographerProgress.Sector target;
        final java.util.Map<Integer,CartographerProgress.Sector> tiles=new java.util.HashMap<>();
        boolean loading,failed;
        long request,generation,retryAt;
        /** Browsing offset of the 7 x 4 sector grid, in sectors. */
        int panX,panZ;
        /** Sector pointed at on the Cartographer's board: centred once, highlighted until another is chosen. */
        int[] focus;boolean focusPending;
        Screen(UUID viewer){this.viewer=viewer;}
        @Override public Inventory getInventory(){return inventory;}
    }

    private final BorderManager border;
    private final JavaPlugin plugin;
    private final QuestService quests;
    private final ExplorationService exploration;
    private WorldAtlasService atlas;
    public void setAtlas(WorldAtlasService service){atlas=service;}

    public BorderMapMenu(JavaPlugin plugin,BorderManager border){this(plugin,border,null);}
    public BorderMapMenu(JavaPlugin plugin,BorderManager border,QuestService quests){this(plugin,border,quests,null);}
    public BorderMapMenu(JavaPlugin plugin,BorderManager border,QuestService quests,ExplorationService exploration){
        this.exploration=exploration;
        this.plugin=Objects.requireNonNull(plugin);
        this.border=Objects.requireNonNull(border);
        this.quests=quests;
        Bukkit.getScheduler().runTaskTimer(plugin,this::refreshOpen,40L,100L);
    }

    public void open(Player player){open(player,null);}
    /** Opens the picker centred on a sector chosen on the NPC board; nothing is pinned until its tile is clicked. */
    public void openFocused(Player player,int sectorX,int sectorZ){open(player,new int[]{sectorX,sectorZ});}
    private void open(Player player,int[] focus){
        if(atlas!=null&&!atlas.allowed(player))return;
        Screen screen=new Screen(player.getUniqueId());
        if(focus!=null){screen.focus=focus;screen.focusPending=true;}
        if(atlas!=null){var target=atlas.target(player);if(target!=null)screen.target=new CartographerProgress.Sector(target.world(),target.x(),target.z());}
        screen.inventory=Bukkit.createInventory(screen,54,
                Colors.guiTitle(GuiTheme.title("Mapa • Twoja okolica")));
        for(int slot=0;slot<54;slot++)
            screen.inventory.setItem(slot,GuiTheme.border(Material.GRAY_STAINED_GLASS_PANE));
        render(screen);
        player.openInventory(screen.inventory);
    }

    private void refreshOpen(){
        for(Player player:Bukkit.getOnlinePlayers()){
            Inventory top=player.getOpenInventory().getTopInventory();
            if(top.getHolder() instanceof Screen screen
                    &&screen.viewer.equals(player.getUniqueId()))
                render(screen);
        }
    }

    private QuestData.Job activeJob(Player player){
        if(quests==null||!quests.canAct(player))return null;
        QuestData.Board board=quests.board(player.getUniqueId());
        return CartographerProgress.active(board,player.getUniqueId())?board.job():null;
    }

    private QuestData.Job cartography(Screen screen,Player player){
        QuestData.Job job=activeJob(player);
        String id=job==null?null:job.id;
        if(!Objects.equals(id,screen.job)){
            screen.job=id;screen.progress=null;if(atlas==null)screen.target=null;screen.tiles.clear();
            screen.loading=false;screen.failed=false;screen.retryAt=0;screen.request++;
            screen.generation++;screen.lastRendered=null;
        }
        if(job!=null&&!screen.loading&&System.currentTimeMillis()>=screen.retryAt
                &&(screen.progress==null||screen.progress.revision()<job.revision)){
            screen.loading=true;screen.generation++;
            long request=++screen.request;
            quests.cartography(player).copy().orTimeout(10,java.util.concurrent.TimeUnit.SECONDS)
                    .whenComplete((view,error)->{
                if(!plugin.isEnabled())return;
                try{Bukkit.getScheduler().runTask(plugin,()->{
                    if(request!=screen.request)return;
                    screen.loading=false;
                    if(Bukkit.getPlayer(screen.viewer)!=player||!player.isOnline()
                            ||!viewing(player,screen))return;
                    QuestData.Job current=activeJob(player);
                    if(current==null||!Objects.equals(current.id,id))return;
                    screen.retryAt=System.currentTimeMillis()+(error==null?5_000:15_000);
                    screen.failed=error!=null;
                    if(error==null){
                        if(view!=null&&view.player().equals(screen.viewer)&&view.job().equals(id)
                                &&view.revision()>=current.revision)screen.progress=view;
                        else if(view==null)screen.progress=null;
                    }else plugin.getLogger().log(java.util.logging.Level.WARNING,
                            "Nie odczytano mapy Kartografa: "+screen.viewer,error);
                    screen.generation++;screen.lastRendered=null;render(screen);
                });}catch(org.bukkit.plugin.IllegalPluginAccessException stopping){
                    // The inventory and its request are discarded on shutdown.
                }
            });
        }
        return job;
    }

    private void render(Screen screen){
        if(screen.exploration){renderExploration(screen);return;}
        if(!border.ready()||!border.config().enabled()){screen.exploration=true;renderExploration(screen);return;}
        screen.tiles.clear();
        BorderState state=border.state();
        int current=Math.min(WorldMapBounds.DIAMETER,state.diameter());
        if(current<1)return;
        int max=WorldMapBounds.DIAMETER;
        int next=(int)Math.min((long)max,
                (long)current+border.config().expansionDiameter());
        BorderGrowthPolicy.Progress progress=border.growthProgress();
        long eta=progress.estimatedMinutes(border.activePlayers());
        int percent=(int)Math.round(progress.fraction()*100.0);
        String signature=current+"|"+max+"|"+next+"|"+state.centerX()+
                "|"+state.centerZ()+"|"+state.paused()+"|"+eta+"|"+percent;
        if(signature.equals(screen.lastRendered))return;

        Inventory inv=screen.inventory;
        inv.setItem(2,card(Material.GRASS_BLOCK,"&#89E5B0AKTUALNY SEKTOR",
                "&#FAFAF7"+size(current),
                next>current?"&#A8B7C9Następny: &#FFE47A"+size(next):
                        "&#89E5B0Osiągnięto ostatni etap"));
        inv.setItem(4,card(Material.FILLED_MAP,"&#FFE47AMAKSYMALNA MAPA",
                "&#FAFAF7"+size(max),
                "&#A8B7C9Podgląd pokazuje obecną granicę"));
        inv.setItem(6,card(Material.CLOCK,"&#9CF2FFSZACOWANY CZAS",
                etaText(current,max,state.paused(),eta),
                current>=max?"&#89E5B0Wszystkie etapy ukończone":
                        state.paused()?"&#FF727FRozwój jest wstrzymany":
                        "&#A8B7C9Postęp rozbudowy: &#FFE47A"+percent+"%"));

        for(int row=0;row<BorderSectorProjection.SIDE;row++)
            for(int col=0;col<BorderSectorProjection.SIDE;col++){
                BorderSectorProjection.Cell cell=BorderSectorProjection.cell(
                        state.centerX(),state.centerZ(),current,next,col,row);
                inv.setItem((row+1)*9+col+2,sector(cell,current>=max));
            }
        inv.setItem(45,GuiTheme.action(Material.COMPASS,"Moja okolica • sektory "+Sectors.SIZE+" × "+Sectors.SIZE,"Kliknij • zobacz sąsiednie sektory."));
        inv.setItem(53,GuiTheme.action(Material.BARRIER,"Zamknij"));
        screen.lastRendered=signature;
    }

    private void renderExploration(Screen screen){
        Player p=Bukkit.getPlayer(screen.viewer);if(p==null)return;
        QuestData.Job job=cartography(screen,p);
        var at=p.getLocation();
        org.bukkit.World mapWorld=atlas==null?at.getWorld():atlas.world();
        if(atlas!=null){
            var target=atlas.target(p);
            screen.target=target==null?null:new CartographerProgress.Sector(target.world(),target.x(),target.z());
        }
        // The spawn's border is not the Survival map. Never advertise unclickable spawn sectors.
        if(mapWorld==null){
            screen.tiles.clear();screen.lastRendered=null;
            pl.lokos.core.helpers.ProfileGuiStyle.fill(screen.inventory);
            screen.inventory.setItem(22,GuiTheme.button(Material.CLOCK,"Mapa Survivalu się wczytuje",
                    "Czekamy na załadowanie świata i jego granicy.","Menu odświeży się automatycznie; otworzysz je też przez /mapa."));
            screen.inventory.setItem(53,GuiTheme.action(Material.BARRIER,"Zamknij"));return;
        }
        boolean sameWorld=mapWorld==at.getWorld();
        var worldBorder=mapWorld.getWorldBorder();var center=worldBorder.getCenter();
        int hx=Sectors.ofBlock(sameWorld?at.getBlockX():center.getBlockX()),hz=Sectors.ofBlock(sameWorld?at.getBlockZ():center.getBlockZ());
        if(screen.focusPending){
            screen.focusPending=false;
            screen.panX=Math.clamp(screen.focus[0]-hx,-240,240);screen.panZ=Math.clamp(screen.focus[1]-hz,-240,240);
        }
        int sx=hx+screen.panX,sz=hz+screen.panZ;
        double diameter=Math.min(WorldMapBounds.DIAMETER,worldBorder.getSize());
        String signature=mapWorld.getUID()+"/"+sameWorld+"/"+hx+"/"+hz+"/"+screen.panX+"/"+screen.panZ+"/"+diameter+"/"+center.getX()+"/"+center.getZ();
        refreshVisited(screen,p,mapWorld.getUID(),sx,sz);signature+="/visited/"+screen.visitedRevision;
        signature+="/target/"+screen.target+"/focus/"+(screen.focus==null?"-":screen.focus[0]+","+screen.focus[1]);
        if(screen.target!=null)signature+="/position/"+at.getBlockX()/16+"/"+at.getBlockZ()/16;
        if(job!=null)signature+="/quest/"+job.id+"/"+job.revision+"/"+screen.generation;
        if(signature.equals(screen.lastRendered))return;
        screen.tiles.clear();
        Inventory inv=screen.inventory;pl.lokos.core.helpers.ProfileGuiStyle.fill(inv);
        // Header: what to do, in one short card.
        var header=new java.util.ArrayList<String>();
        header.add("Kliknij sektor, do którego chcesz iść.");
        header.add("Pasek u góry i znacznik na pasku lokalizatora");
        header.add("poprowadzą Cię do celu; przy samym celu");
        header.add("zobaczysz stały znacznik widoczny tylko dla Ciebie.");
        header.add("Odkrycie: zbadaj "+(exploration==null?30:exploration.targetPercent(p.getUniqueId()))+"% terenu sektora.");
        header.add(sameWorld?"Jesteś w sektorze "+WorldMapBounds.label(hx,hz)+".":"Cel wybierzesz na spawnie; prowadzenie ruszy w Survivalu.");
        if(job!=null){
            header.add(" ");header.add("Zlecenie Kartografa:");
            var member=job.member(screen.viewer);
            for(var goal:job.goalsFor(member))header.add("• "+goal.label()+": "+member.progress.getOrDefault(goal.key(),0)+"/"+goal.target());
        }
        inv.setItem(4,GuiTheme.button(Material.COMPASS,job!=null?"Kartograf • wybierz sektor":"Wybierz sektor celu",header.toArray(String[]::new)));
        renderTarget(screen,p);
        // 7 x 4 sector grid; the player's row is the third one, the middle column is col 3.
        for(int row=0;row<4;row++)for(int col=0;col<7;col++){
            int x=sx+col-3,z=sz+row-2,slot=10+row*9+col;boolean here=sameWorld&&x==hx&&z==hz;
            var bounds=WorldMapBounds.sector(x,z,center.getX(),center.getZ(),diameter);
            if(bounds.empty()){
                inv.setItem(slot,GuiTheme.button(Material.BLACK_STAINED_GLASS_PANE,
                        "Poza dostępną mapą","Tutaj kończy się dostępny obszar świata."));continue;
            }
            var tile=new CartographerProgress.Sector(mapWorld.getUID(),x,z);
            if(job!=null||atlas!=null&&atlas.world()!=null&&atlas.world().getUID().equals(mapWorld.getUID()))screen.tiles.put(slot,tile);
            boolean questDone=job!=null&&screen.progress!=null&&screen.progress.visited(tile);
            boolean explored=screen.visited.contains(new ExplorationService.Sector(tile.world(),x,z));
            boolean selected=tile.equals(screen.target);
            boolean pointed=!selected&&screen.focus!=null&&screen.focus[0]==x&&screen.focus[1]==z;
            var lines=new java.util.ArrayList<String>();
            lines.add("X: "+bounds.minX()+" do "+bounds.maxX());
            lines.add("Z: "+bounds.minZ()+" do "+bounds.maxZ());
            if(sameWorld&&!here){
                var guide=CartographerNavigation.guide(p.getX(),p.getZ(),bounds);
                lines.add(guide.direction()+" • około "+guide.distance()+" bloków");
            }
            if(questDone)for(String label:screen.progress.labels(tile))lines.add("Zaliczono: "+label);
            lines.add(explored?"Odkryty • jest na Twojej mapie.":"Nieodkryty • zbadaj "+(exploration==null?30:exploration.targetPercent(p.getUniqueId()))+"% terenu, aby go odkryć.");
            var partial=explored||exploration==null?null:exploration.progress(p.getUniqueId(),new ExplorationService.Sector(tile.world(),x,z));
            if(partial!=null&&partial.visited()>0&&!partial.discovered())lines.add("Zbadano "+partial.percent()+"% z wymaganych "+partial.requiredPercent()+"%.");
            lines.add(" ");
            if(pointed)lines.add("Wskazany na tablicy Kartografa.");
            if(selected){lines.add("&#FFE47ATo jest Twój aktualny cel.");lines.add("Kliknij ponownie, aby wyłączyć prowadzenie");}
            else lines.add("Kliknij, aby ustawić tu cel");
            Material material=selected?Material.ORANGE_STAINED_GLASS_PANE:pointed?Material.YELLOW_STAINED_GLASS_PANE:here?Material.LIGHT_BLUE_STAINED_GLASS_PANE
                    :questDone?Material.GREEN_STAINED_GLASS_PANE:explored?Material.LIME_STAINED_GLASS_PANE:Material.WHITE_STAINED_GLASS_PANE;
            String name=(selected?"Twój cel • ":"")+(here?"Jesteś tutaj":"Sektor "+WorldMapBounds.label(x,z));
            ItemStack item=GuiTheme.button(material,name,lines.toArray(String[]::new));
            if(selected||pointed){ItemMeta meta=item.getItemMeta();if(meta!=null){meta.setEnchantmentGlintOverride(true);item.setItemMeta(meta);}}
            inv.setItem(slot,item);
        }
        inv.setItem(45,GuiTheme.action(Material.ARROW,"◀ Zachód","Przesuń mapę o 3 sektory na zachód."));
        inv.setItem(46,GuiTheme.action(Material.ARROW,"▲ Północ","Przesuń mapę o 2 sektory na północ."));
        inv.setItem(47,GuiTheme.action(Material.ARROW,"▼ Południe","Przesuń mapę o 2 sektory na południe."));
        inv.setItem(48,GuiTheme.action(Material.ARROW,"Wschód ▶","Przesuń mapę o 3 sektory na wschód."));
        if(screen.target!=null)inv.setItem(49,GuiTheme.button(Material.RECOVERY_COMPASS,"Wyłącz prowadzenie",
                "Usuwa Twój cel i wskazówki.","Skrót: /mapa stop."));
        if(screen.panX!=0||screen.panZ!=0)inv.setItem(50,GuiTheme.action(Material.COMPASS,sameWorld?"Wróć do mojego sektora":"Wróć do środka mapy","Wyśrodkuj siatkę sektorów."));
        if(border.ready()&&border.config().enabled())inv.setItem(51,GuiTheme.action(Material.FILLED_MAP,"Granica całego świata","Kliknij, aby zobaczyć rozwój dostępnego terenu."));
        inv.setItem(53,GuiTheme.action(Material.BARRIER,"Zamknij"));screen.lastRendered=signature;
    }

    private void refreshVisited(Screen screen,Player player,UUID world,int x,int z){
        if(exploration==null)return;
        String key=world+"/"+x+"/"+z;
        if(!key.equals(screen.visitedKey)){screen.visitedKey=key;screen.visited=java.util.Set.of();screen.visitedRevision++;screen.visitedRequest++;screen.visitedLoading=false;screen.visitedRetry=0;}
        if(screen.visitedLoading||System.currentTimeMillis()<screen.visitedRetry)return;
        screen.visitedLoading=true;long request=++screen.visitedRequest;
        exploration.nearby(screen.viewer,world,x,z).whenComplete((visited,error)->{
            if(!plugin.isEnabled())return;
            Bukkit.getScheduler().runTask(plugin,()->{
                if(screen.visitedRequest!=request)return;
                screen.visitedLoading=false;screen.visitedRetry=System.currentTimeMillis()+(error==null?5_000:15_000);
                if(!player.isOnline()||!viewing(player,screen))return;
                if(error==null&&!visited.equals(screen.visited)){screen.visited=visited;screen.visitedRevision++;render(screen);}
                else if(error!=null){screen.inventory.setItem(2,GuiTheme.button(Material.BOOK,"Mapa • zapis niedostępny","Nie odczytano odwiedzonych sektorów. Spróbujemy ponownie."));}
            });
        });
    }

    private WorldMapBounds.Sector targetBounds(Player p,CartographerProgress.Sector target){
        org.bukkit.World targetWorld=Bukkit.getWorld(target.world());
        if(targetWorld==null)return WorldMapBounds.sector(target.x(),target.z(),0,0,0);
        var wb=targetWorld.getWorldBorder();var center=wb.getCenter();
        return WorldMapBounds.sector(target.x(),target.z(),center.getX(),center.getZ(),wb.getSize());
    }

    private void renderTarget(Screen screen,Player p){
        if(screen.target==null){
            screen.inventory.setItem(6,GuiTheme.button(Material.BOOK,"Cel • nie wybrano",
                    screen.failed?"Odczyt SQL niedostępny; ostatnie potwierdzenia pozostają ważne.":screen.loading?"Wczytywanie zaliczonych lokacji…":"Kliknij kafelek sektora, aby wybrać cel.",
                    "Wskazówki podają kierunek i dystans w poziomie, nie trasę.",
                    "Mapa nie wyszukuje ani nie zgaduje biomów."));return;
        }
        if(!screen.target.world().equals(p.getWorld().getUID())){
            screen.inventory.setItem(6,GuiTheme.button(Material.COMPASS,"Cel Survival • X "+screen.target.x()+", Z "+screen.target.z(),
                    "Cel został przypięty. Wejdź do świata Survival.","Pasek kierunku włączy się automatycznie po wejściu.","Wyłącz prowadzenie: /mapa stop."));return;
        }
        var bounds=targetBounds(p,screen.target);
        if(bounds.empty()){screen.target=null;renderTarget(screen,p);return;}
        var guide=CartographerNavigation.guide(p.getX(),p.getZ(),bounds);
        String hint=quests==null?"Strzałka na pasku pokazuje kierunek do granicy sektora.":
                quests.cartographyTerrainHint(new org.bukkit.Location(p.getWorld(),guide.x(),p.getY(),guide.z()));
        screen.inventory.setItem(6,GuiTheme.button(Material.COMPASS,"Cel • X "+screen.target.x()+", Z "+screen.target.z(),
                guide.inside()?"Jesteś w sektorze; to nie oznacza zaliczenia.":guide.direction()+" • około "+guide.distance()+" bloków w poziomie.",
                "X: "+bounds.minX()+" do "+bounds.maxX(),"Z: "+bounds.minZ()+" do "+bounds.maxZ(),hint,
                "Kliknij, aby udostępnić cel członkom działki."));
    }

    private final java.util.Map<UUID,Long> lastPick=new java.util.concurrent.ConcurrentHashMap<>();
    private void select(Screen screen,Player player,CartographerProgress.Sector tile,String renderedJob){
        if(!screen.exploration||targetBounds(player,tile).empty())return;
        boolean navigation=atlas!=null&&atlas.world()!=null&&atlas.world().getUID().equals(tile.world());
        if(atlas!=null&&!navigation){
            Messages.warning(player,"Mapa Survivalu zmieniła się lub jeszcze się wczytuje. Wybierz sektor ponownie.");
            screen.lastRendered=null;render(screen);return;
        }
        // A double click arrives as two clicks: the second one must not undo the first.
        long now=System.currentTimeMillis();Long last=lastPick.get(player.getUniqueId());
        if(last!=null&&now-last<700)return;
        lastPick.put(player.getUniqueId(),now);
        // Clicking the current target again switches guidance off completely, exactly like /mapa stop.
        var current=navigation?atlas.target(player):null;
        if(current!=null&&current.x()==tile.x()&&current.z()==tile.z()){
            atlas.clearDestination(player);screen.target=null;screen.lastRendered=null;render(screen);return;
        }
        if(navigation&&!atlas.setDestination(player,tile.x(),tile.z()))return;
        screen.focus=null;screen.target=tile;screen.lastRendered=null;render(screen);
        if(navigation)player.closeInventory();
        QuestData.Job job=activeJob(player);
        if(job==null||!Objects.equals(job.id,renderedJob)||!screen.exploration
                ||!tile.world().equals(player.getWorld().getUID()))return;
        if(player.getWorld().getEnvironment()!=org.bukkit.World.Environment.NORMAL){
            Messages.info(player,"Kartograf zalicza sektory tylko w zwykłym świecie.");return;
        }
        var bounds=targetBounds(player,tile);
        if(bounds.empty()){Messages.info(player,"Ten sektor nie jest już dostępny w granicy świata.");return;}
        screen.target=tile;screen.lastRendered=null;render(screen);
        var guide=CartographerNavigation.guide(player.getX(),player.getZ(),bounds);
        Messages.info(player,"Cel Kartografa • X "+bounds.minX()+"…"+bounds.maxX()+", Z "+bounds.minZ()+"…"+bounds.maxZ()+". "+
                (guide.inside()?"Jesteś w sektorze; zaczekaj na rzeczywiste zaliczenie.":guide.direction()+" • około "+guide.distance()+" bloków w poziomie."));
        Messages.info(player,quests.cartographyTerrainHint(new org.bukkit.Location(player.getWorld(),guide.x(),player.getY(),guide.z())));
    }

    private static String size(int diameter){return diameter+" × "+diameter;}
    private static String etaText(int current,int max,boolean paused,long minutes){
        if(current>=max)return "&#89E5B0Zakończony";
        if(paused)return "&#FF727FWstrzymany";
        if(minutes<0)return "&#FFE47AZależy od aktywności";
        if(minutes==0)return "&#89E5B0Wkrótce";
        if(minutes>=1440)return "&#FFE47Aza około "+(minutes/1440)+" d "+((minutes%1440)/60)+" godz.";
        if(minutes>=60)return "&#FFE47Aza około "+(minutes/60)+" godz."+(minutes%60==0?"":" "+(minutes%60)+" min");
        return "&#FFE47Aza około "+minutes+" min";
    }
    private static ItemStack card(Material material,String name,String... lines){
        ItemStack stack=new ItemStack(material);ItemMeta meta=stack.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(GuiTheme.itemTitle(name)));
        meta.lore(GuiTheme.lore(lines));stack.setItemMeta(meta);return stack;
    }
    private static ItemStack sector(BorderSectorProjection.Cell cell,boolean completed){
        if(cell.empty())return GuiTheme.button(Material.BLACK_STAINED_GLASS_PANE,
                "Poza maksymalną mapą","Ten sektor nie należy do mapy 30 000 × 30 000.","Granica X i Z: −15 000 do 15 000.");
        BorderSectorProjection.Zone zone=cell.zone();
        Material material=switch(zone){case CURRENT->Material.LIME_STAINED_GLASS_PANE;case NEXT->Material.YELLOW_STAINED_GLASS_PANE;case OUTSIDE->Material.BLACK_STAINED_GLASS_PANE;};
        String name=switch(zone){case CURRENT->"&#89E5B0DOSTĘPNY SEKTOR";case NEXT->"&#FFE47ANASTĘPNY SEKTOR";case OUTSIDE->"&#A8B7C9TEREN POZA GRANICĄ";};
        String detail=switch(zone){case CURRENT->"&#89E5B0Cały sektor jest już dostępny";case NEXT->"&#FFE47AJego fragment odkryje następny etap";case OUTSIDE->completed?"&#687A8CPoza maksymalną mapą":"&#687A8BPoza następnym etapem rozwoju";};
        ItemStack stack=new ItemStack(material);ItemMeta meta=stack.getItemMeta();
        meta.displayName(pl.lokos.core.helpers.GuiTheme.text(GuiTheme.itemTitle(name)));
        meta.lore(pl.lokos.core.helpers.GuiLore.components(List.of(
                Colors.color("&#A8B7C9X: &#FAFAF7"+edge(cell.fromX())+" do "+edge(cell.toX())),
                Colors.color("&#A8B7C9Z: &#FAFAF7"+edge(cell.fromZ())+" do "+edge(cell.toZ())),Colors.color(detail))));
        if(zone==BorderSectorProjection.Zone.CURRENT)meta.setEnchantmentGlintOverride(true);
        stack.setItemMeta(meta);return stack;
    }
    private static long edge(double coordinate){return Math.round(coordinate);}

    private static boolean viewing(Player player,Screen screen){
        return player.getOpenInventory().getTopInventory().getHolder()==screen;
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Screen screen))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player p)||!screen.viewer.equals(p.getUniqueId())
                // This read-only map cancels every transfer. A held cursor item must not disable navigation.
                ||!pl.lokos.core.security.GuiInteractionPolicy.action(event.getRawSlot(),54,event.getClick(),true))return;
        int slot=event.getRawSlot();
        CartographerProgress.Sector clicked=screen.tiles.get(slot);
        String renderedJob=screen.job;
        Bukkit.getScheduler().runTask(plugin,()->{
            if(!p.isOnline()||!viewing(p,screen))return;
            if(slot==53){p.closeInventory();return;}
            if(screen.exploration&&slot>=45&&slot<=50&&slot!=49){
                int dx=slot==45?-3:slot==48?3:0,dz=slot==46?-2:slot==47?2:0;
                if(slot==50){screen.panX=0;screen.panZ=0;}else{screen.panX=Math.clamp(screen.panX+dx,-240,240);screen.panZ=Math.clamp(screen.panZ+dz,-240,240);}
                screen.lastRendered=null;render(screen);
                pl.lokos.core.gui.GuiSoundService.play(p,pl.lokos.core.gui.GuiSoundService.Cue.NAVIGATE);return;
            }
            if(slot==49&&atlas!=null){atlas.clearDestination(p);screen.target=null;screen.lastRendered=null;render(screen);return;}
            // The target card shares the pinned target with online plot mates (they still have to accept).
            if(slot==6&&screen.target!=null&&atlas!=null&&atlas.target(p)!=null){p.closeInventory();p.performCommand("mapa udostepnij");return;}
            if((screen.exploration?slot==51:slot==45)&&border.ready()&&border.config().enabled()){
                screen.exploration=!screen.exploration;screen.lastRendered=null;pl.lokos.core.helpers.ProfileGuiStyle.fill(screen.inventory);render(screen);
                pl.lokos.core.gui.GuiSoundService.play(p,pl.lokos.core.gui.GuiSoundService.Cue.NAVIGATE);
            }else if(clicked!=null)select(screen,p,clicked,renderedJob);
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Screen)event.setCancelled(true);
    }
}
