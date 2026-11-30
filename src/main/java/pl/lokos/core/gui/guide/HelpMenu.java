package pl.lokos.core.gui.guide;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.security.GuiInteractionPolicy;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** The single, read-only player handbook and first-login welcome. */
public final class HelpMenu implements Listener, AutoCloseable {
    private static final int[] TOPIC_SLOTS = {11, 12, 13, 14, 15, 29, 30, 31, 32, 33};
    private static final int[] ARTICLE_SLOTS = {10, 12, 14, 16, 28, 30, 32, 34};
    private static final long PACK_WAIT_MS = 15_000;
    private final JavaPlugin plugin;
    private final Predicate<Player> allowed;
    private final Predicate<Player> packReady;
    private final NamespacedKey progressKey;
    private final Map<UUID, Long> welcomes = new HashMap<>();
    private final BukkitTask delivery;
    private Consumer<Player> commandDocs = p -> { };
    private boolean closed;

    private static final class Page implements InventoryHolder {
        final UUID player;
        final Map<Integer, Runnable> actions = new HashMap<>();
        Inventory inventory;
        BukkitTask animation;
        boolean opening=true;
        Page(UUID player) { this.player = player; }
        @Override public Inventory getInventory() { return inventory; }
    }

    public HelpMenu(JavaPlugin plugin, Predicate<Player> allowed, Predicate<Player> packReady) {
        this.plugin = Objects.requireNonNull(plugin);
        this.allowed = Objects.requireNonNull(allowed);
        this.packReady = Objects.requireNonNull(packReady);
        progressKey = new NamespacedKey(plugin, "help_progress");
        delivery = Bukkit.getScheduler().runTaskTimer(plugin, this::deliverWelcomes, 20L, 20L);
    }

    public void setCommandDocs(Consumer<Player> opener) { commandDocs = Objects.requireNonNull(opener); }

    private boolean access(Player player) {
        return !closed && player != null && player.isOnline() && !player.isDead() && allowed.test(player);
    }

    private boolean packed(Player player) {
        try { return packReady.test(player); } catch (RuntimeException ignored) { return false; }
    }

    private HelpProgress progress(Player player) {
        var data = player.getPersistentDataContainer();
        String raw = data.get(progressKey, PersistentDataType.STRING);
        if (raw != null) return HelpProgress.decode(raw);
        String legacyPath = data.get(new NamespacedKey(plugin, "first_hour_path"), PersistentDataType.STRING);
        String legacyOnboarding = data.get(new NamespacedKey("core", "onboarding"), PersistentDataType.STRING);
        boolean legacyBook = data.has(new NamespacedKey("core", "tutorial_seen"), PersistentDataType.BYTE);
        boolean veteran = player.hasPlayedBefore() && System.currentTimeMillis() - player.getFirstPlayed() > 600_000L;
        HelpProgress initial = HelpProgress.fresh();
        if (HelpProgress.legacySeen(legacyPath, legacyOnboarding, legacyBook, veteran)) initial = initial.greeted();
        save(player, initial);
        return initial;
    }

    private void save(Player player, HelpProgress progress) {
        player.getPersistentDataContainer().set(progressKey, PersistentDataType.STRING, progress.encode());
    }

    /** Called after authentication; delivery retries while persistence or another screen is busy. */
    public void welcome(Player player) {
        if (closed || player == null || !player.isOnline() || progress(player).welcomed()) return;
        welcomes.putIfAbsent(player.getUniqueId(), System.currentTimeMillis());
    }

    private void deliverWelcomes() {
        if (closed) return;
        for (UUID id : List.copyOf(welcomes.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) { welcomes.remove(id); continue; }
            if (progress(player).welcomed()) { welcomes.remove(id); continue; }
            if (!access(player) || player.isSleeping() || player.isGliding()
                    || player.getOpenInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) continue;
            if (!packed(player) && System.currentTimeMillis() - welcomes.get(id) < PACK_WAIT_MS) continue;
            index(player, true);
        }
    }

    public boolean showing(UUID id) {
        Player player = Bukkit.getPlayer(id);
        return player != null && (welcomes.containsKey(id)
                || player.getOpenInventory().getTopInventory().getHolder() instanceof Page);
    }

    public void open(Player player) { if (access(player)) index(player, false); }

    public void open(Player player, String topic) {
        if (!access(player)) return;
        HelpTopics.Section section = HelpTopics.get(topic);
        if (section == null) { index(player, false); return; }
        HelpProgress state = progress(player);
        int page = section.id().equals(state.topic()) ? state.page() : 0;
        section(player, section, page);
    }

    private Page page(Player player, String caption) {
        Page page = new Page(player.getUniqueId());
        page.inventory = Bukkit.createInventory(page, 54, HelpStyle.title(caption));
        ProfileGuiStyle.fill(page.inventory);
        return page;
    }

    private void action(Page page, int slot, Material icon, String title, Runnable action, String... lore) {
        if (HelpCards.navigation(icon, title)) {
            page.inventory.setItem(slot, HelpCards.nav(icon, title));
            page.actions.put(slot, action);
            return;
        }
        List<Component> lines=new ArrayList<>(HelpStyle.lore(lore));
        if(!lines.isEmpty())lines.add(Component.empty());
        lines.add(HelpStyle.actionHint("Otwórz"));
        page.inventory.setItem(slot, HelpCards.card(icon, title, lines));
        page.actions.put(slot, action);
    }

    private void show(Player player,Page page,boolean firstOpening){
        page.animation=HelpAnimation.open(plugin,player,page.inventory,firstOpening,
                ()->access(player),()->page.opening=false);
    }

    private void index(Player player, boolean welcome) {
        if (!access(player)) return;
        welcomes.remove(player.getUniqueId());
        HelpProgress state = progress(player).greeted();
        save(player, state);
        Page page = page(player, welcome ? "Witaj na RAWCRAFT" : "Pomoc | RAWCRAFT");
        List<HelpTopics.Section> sections = HelpTopics.sections();
        List<Component> introduction=new ArrayList<>(HelpStyle.lore(
                "Spawn, pierwsza praca, własna baza i wspólne wyprawy. Wybierz swój kolejny krok."," "));
        introduction.add(Component.empty());
        introduction.add(HelpStyle.stat("Działy",sections.size()));
        introduction.add(HelpStyle.stat("Odwiedzone",state.read().size()+" / "+sections.size()));
        introduction.add(Component.empty());
        introduction.addAll(HelpStyle.lore("Powrót do przewodnika: /pomoc"));
        page.inventory.setItem(4,HelpCards.card(Material.BOOK,
                welcome?"Witaj, "+player.getName():"Twój przewodnik po RAWCRAFT",introduction));
        for (int i = 0; i < sections.size(); i++) {
            HelpTopics.Section section = sections.get(i);
            List<Component> lines=new ArrayList<>(HelpStyle.lore(section.description()));
            lines.add(Component.empty());
            lines.add(HelpStyle.stat("Tematy",section.articles().size()));
            lines.add(HelpStyle.stat("Status",state.read().contains(section.id())?"Odwiedzony":"Nowy dział"));
            lines.add(Component.empty());lines.add(HelpStyle.actionHint("Otwórz rozdział"));
            page.inventory.setItem(TOPIC_SLOTS[i],HelpCards.card(section.icon(),section.title(),lines));
            page.actions.put(TOPIC_SLOTS[i],()->section(player,section,0));
        }
        action(page, 40, Material.WRITABLE_BOOK, "Wszystkie komendy i ich użycie", () -> commandDocs.accept(player),
                "Składnia, przykłady, warunki i ograniczenia komend.",
                "Poradnik opisuje mechaniki; katalog wyjaśnia polecenia.");
        HelpTopics.Section last = HelpTopics.get(state.topic());
        if (last != null && state.read().contains(last.id())) action(page, 51, Material.BOOK, "Kontynuuj czytanie",
                () -> section(player, last, state.page()), "Dział: " + last.title(), "Powrót do ostatniej zapisanej strony.");
        action(page, 47, Material.CLOCK, "Plan wydarzeń", () -> {
            player.closeInventory();
            player.performCommand("wydarzenia");
        }, "Dni tygodnia, godziny oraz zasady najbliższych aktywności.");
        action(page, 49, Material.BARRIER, welcome ? "Pomiń na razie" : "Zamknij", player::closeInventory,
                "Poradnik zawsze otworzysz przez /pomoc.", "Zamknięcie nie kasuje postępu ani żadnych nagród.");
        show(player,page,true);
    }

    private void section(Player player, HelpTopics.Section section, int requestedPage) {
        if (!access(player)) return;
        welcomes.remove(player.getUniqueId());
        int pages = Math.max(1, (section.articles().size() + ARTICLE_SLOTS.length - 1) / ARTICLE_SLOTS.length);
        int number = Math.max(0, Math.min(pages - 1, requestedPage));
        save(player, progress(player).visit(section.id(), number));
        Page page = page(player, section.title());
        List<Component> chapter=new ArrayList<>(HelpStyle.lore(section.description()));
        chapter.add(Component.empty());chapter.add(HelpStyle.stat("Strona",(number+1)+" / "+pages));
        chapter.add(HelpStyle.stat("Tematy",section.articles().size()));
        chapter.add(Component.empty());chapter.addAll(HelpStyle.lore("Najedź na kartę, aby przeczytać zasady."));
        page.inventory.setItem(4,HelpCards.card(section.icon(),section.title(),chapter));
        for (int i = 0; i < ARTICLE_SLOTS.length; i++) {
            int offset = number * ARTICLE_SLOTS.length + i;
            if (offset >= section.articles().size()) break;
            HelpTopics.Article article = section.articles().get(offset);
            List<String> paragraphs=new ArrayList<>();
            for(String line:article.lines()){if(!paragraphs.isEmpty())paragraphs.add(" ");paragraphs.add(line);}
            page.inventory.setItem(ARTICLE_SLOTS[i],HelpCards.card(article.icon(),article.title(),
                    paragraphs.toArray(String[]::new)));
        }
        action(page, 45, Material.ARROW, "Wróć do spisu treści", () -> index(player, false), "Wszystkie działy poradnika.");
        if (number > 0) action(page, 48, Material.ARROW, "Poprzednia strona", () -> section(player, section, number - 1));
        action(page, 53, Material.WRITABLE_BOOK, "Katalog komend", () -> commandDocs.accept(player), "Dokładna składnia i przykłady.");
        if (number + 1 < pages) action(page, 50, Material.ARROW, "Następna strona", () -> section(player, section, number + 1));
        action(page, 49, Material.BARRIER, "Zamknij", player::closeInventory, "Powrót: /pomoc.");
        show(player,page,false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Page page)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !page.player.equals(player.getUniqueId())
                || !access(player) || page.opening || event.getClickedInventory() != page.inventory
                || !GuiInteractionPolicy.action(event.getRawSlot(), page.inventory.getSize(), event.getClick(),
                        event.getCursor() == null || event.getCursor().getType().isAir())) return;
        Runnable action = page.actions.get(event.getRawSlot());
        if (action != null && !isBack(event.getCurrentItem())) pl.lokos.core.gui.GuiSoundService.play(player, pl.lokos.core.gui.GuiSoundService.Cue.NAVIGATE);
        if (action != null) Bukkit.getScheduler().runTask(plugin, () -> {
            if (access(player) && player.getOpenInventory().getTopInventory() == page.inventory) action.run();
        });
    }

    /** The back arrow already has its own sound (GuiBackFeedback). */
    static boolean isBack(org.bukkit.inventory.ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(pl.lokos.core.gui.GuiBackFeedback.KEY, PersistentDataType.BYTE);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Page) event.setCancelled(true);
    }

    @EventHandler public void closed(InventoryCloseEvent event){
        if(event.getInventory().getHolder() instanceof Page page&&page.animation!=null)page.animation.cancel();
    }

    @EventHandler public void quit(PlayerQuitEvent event) { welcomes.remove(event.getPlayer().getUniqueId()); }

    @Override public void close() {
        closed = true;
        delivery.cancel();
        welcomes.clear();
        for (Player player : Bukkit.getOnlinePlayers())
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Page) player.closeInventory();
    }
}
