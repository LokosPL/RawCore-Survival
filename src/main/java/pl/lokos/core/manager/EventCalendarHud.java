package pl.lokos.core.manager;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.abyss.NetherAdmissionController;
import pl.lokos.core.abyss.NetherStatusText;
import pl.lokos.core.events.EventCalendarState;
import pl.lokos.core.events.EventManager;
import pl.lokos.core.events.EventProgramme;
import pl.lokos.core.events.EventRotation;
import pl.lokos.core.events.EventType;
import pl.lokos.core.helpers.Colors;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** One read-only public programme: confirmed events, the actual night patron and live SQL Nether clock. */
public final class EventCalendarHud implements AutoCloseable {
    private record Ended(EventType type,long at){}
    private final EventRotation rotation;
    private final EventManager events;
    private final BossBarHub bars;
    private final BossBar bar;
    private final BukkitTask task;
    private final Map<String,EventProgramme.Live> observed=new HashMap<>();
    private final Map<String,Ended> ended=new LinkedHashMap<>();
    private Function<Instant,NetherAdmissionController.View> netherView=now->null;
    private java.util.function.LongFunction<List<String>> additionalFrames=now->List.of();

    public EventCalendarHud(JavaPlugin plugin,EventRotation rotation,EventManager events,BossBarHub bars){
        this.rotation=Objects.requireNonNull(rotation);
        this.events=Objects.requireNonNull(events);
        this.bars=Objects.requireNonNull(bars);
        bar=BossBar.bossBar(Colors.color("&#FFB366Wczytywanie programu • /wydarzenia"),1f,
                BossBar.Color.YELLOW,BossBar.Overlay.PROGRESS);
        bars.setGlobal(BossBarHub.Slot.CALENDAR,bar,null);
        task=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,20L);
    }
    public void setNetherView(Function<Instant,NetherAdmissionController.View> source){
        netherView=Objects.requireNonNull(source);
    }
    public void setAdditionalFrames(java.util.function.LongFunction<List<String>> source){
        additionalFrames=Objects.requireNonNull(source);
    }
    private void tick(){
        long now=System.currentTimeMillis();
        Instant instant=Instant.ofEpochMilli(now);
        var calendar=rotation.calendar();
        List<EventProgramme.Live> live=events.liveProgramme().stream()
                .filter(value->value.startedAt()<=now&&now<value.endsAt()).toList();
        Map<String,EventProgramme.Live> current=new HashMap<>();
        for(var value:live)current.put(value.type().id()+":"+value.startedAt(),value);
        for(var previous:observed.entrySet())if(!current.containsKey(previous.getKey()))
            ended.put(previous.getKey(),new Ended(previous.getValue().type(),now));
        observed.clear();observed.putAll(current);
        ended.values().removeIf(value->now-value.at()>=EventHudStatus.END_NOTICE_MILLIS);
        List<String> frames=new ArrayList<>();
        if(calendar.version()==EventCalendarState.VERSION){
            var programme=events.publicProgramme();
            EventHudStatus.events(programme,live,now,rotation.zone()).forEach(frame->frames.add(frame.text()));
            if(programme.isEmpty()&&live.isEmpty())frames.add(rotation.automaticEnabled()
                    ?"Brak opublikowanych terminów eventów • /wydarzenia"
                    :"Automatyczne eventy wstrzymane • /wydarzenia");
        }else{
            EventHudStatus.events(List.of(),live,now,rotation.zone()).forEach(frame->frames.add(frame.text()));
            frames.add("Trwa wczytywanie kalendarza wydarzeń • /wydarzenia");
        }
        for(var value:ended.values()){
            var notice=EventHudStatus.ended(value.type(),value.at(),now);
            if(notice!=null)frames.add(notice.text());
        }
        EventHudStatus.night(now).forEach(frame->frames.add(frame.text()));
        NetherAdmissionController.View nether;
        try{nether=netherView.apply(instant);}catch(RuntimeException unavailable){nether=null;}
        if(nether!=null)frames.add(NetherStatusText.bossbar(nether.cause(),nether.clock(),instant));
        frames.addAll(additionalFrames.apply(now));
        if(frames.isEmpty())frames.add("Plan, godziny i zasady aktywności • /wydarzenia");
        // Different from the hub's 10-second rotation so every category is eventually visible.
        int selected=(int)Math.floorMod(now/17_000L,frames.size());
        bar.name(Colors.color(HudMessages.gradient(frames.get(selected),0xFFB366,0xFFE47A)));
    }
    @Override public void close(){
        task.cancel();observed.clear();ended.clear();
        bars.setGlobal(BossBarHub.Slot.CALENDAR,null,null);
    }
}
