package pl.lokos.core.items.forge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.lokos.core.gui.CoreSounds;
import pl.lokos.core.gui.GuiSoundService;
import pl.lokos.core.helpers.Colors;
import pl.lokos.core.helpers.EnchantmentDisplay;
import pl.lokos.core.helpers.EnchantmentNames;
import pl.lokos.core.helpers.GuiTheme;
import pl.lokos.core.helpers.ProfileGuiStyle;
import pl.lokos.core.items.EventWorkshopItems;
import pl.lokos.core.items.SpecialItemService;
import pl.lokos.core.items.forge.ForgeRules.Upgrade;
import pl.lokos.core.items.forge.SmithTalk.Mood;
import pl.lokos.core.npc.NpcDefinition;
import pl.lokos.core.npc.NpcKind;
import pl.lokos.core.onboarding.DialogView;
import pl.lokos.core.onboarding.GuideScene;

/**
 * The Forge Master at the spawn: the only one who may change an item of the server. The item never leaves the player: the window
 * shows a picture of it and every action checks again that the same item still lies in the same slot, so nothing can be lost
 * in a crash or copied. All of one action (elixirs, levels, the item) happens in one tick.
 */
public final class ForgeService implements Listener {
    // The window is the same on both sides of its middle: the smith, under him the elixir, the item and the levels, five embers for
    // the improvements already made, the improvements, repair and netherite, and the usual buttons at the bottom.
    private static final int SMITH = 4, ELIXIR = 10, INPUT = 13, EXPERIENCE = 16, EMBER = 20, HINT = 31, REPAIR = 39, NETHERITE = 41, TALK = 45, CLOSE = 49, HELP = 53;
    private static final long CONFIRM_MILLIS = 6000;
    private static final int STRIKES = 3, STRIKE_TICKS = 11;
    private static final double AMBIENT_RANGE = 14;
    private final JavaPlugin plugin;
    private final SpecialItemService items;
    private final Predicate<Player> hasPlot, allowed;
    private final Supplier<List<NpcDefinition>> npcs;
    private final NamespacedKey count = new NamespacedKey("core", "forge_count"), met = new NamespacedKey("core", "forge_met");
    private Predicate<ItemStack> abyssGear = item -> false;
    private Consumer<Player> starterCore = player -> {};
    private final Map<UUID, Screen> open = new HashMap<>();
    private long beat;

    private static final class Screen implements InventoryHolder {
        final UUID viewer;
        Inventory inventory;
        /** Slot of the player's own inventory and what lay there when it was shown. */
        int slot = -1;
        ItemStack item;
        String speech;
        String confirm = "";
        long confirmUntil;
        boolean busy;
        final Map<Integer, Upgrade> upgrades = new HashMap<>();
        Screen(UUID viewer) { this.viewer = viewer; }
        @Override public Inventory getInventory() { return inventory; }
    }

    public ForgeService(JavaPlugin plugin, SpecialItemService items, Predicate<Player> hasPlot, Predicate<Player> allowed, Supplier<List<NpcDefinition>> npcs) {
        this.plugin = Objects.requireNonNull(plugin);
        this.items = Objects.requireNonNull(items);
        this.hasPlot = Objects.requireNonNull(hasPlot);
        this.allowed = Objects.requireNonNull(allowed);
        this.npcs = Objects.requireNonNull(npcs);
    }
    /** Weapons of the Abyss have a signature of their own. */
    public void setAbyssGear(Predicate<ItemStack> authentic) { abyssGear = Objects.requireNonNull(authentic); }
    /** Shows the recipe of a plot core to somebody who has no plot. */
    public void setStarterCore(Consumer<Player> guide) { starterCore = Objects.requireNonNull(guide); }

    // ------------------------------------------------------------------------------------ talking
    public void visit(Player player) {
        if (!allowed.test(player)) return;
        if (!hasPlot.test(player)) { talk(player, SmithTalk.NO_PLOT, 0, new DialogView.Button("Jak zrobić rdzeń?", () -> starterCore.accept(player))); return; }
        var data = player.getPersistentDataContainer();
        if (!data.has(met, PersistentDataType.BYTE)) {
            data.set(met, PersistentDataType.BYTE, (byte) 1);
            talk(player, SmithTalk.WELCOME, 0, null);
            return;
        }
        open(player);
    }
    private void talk(Player player, GuideScene scene, int page, DialogView.Button extra) {
        if (!player.isOnline()) return;
        List<DialogView.Button> buttons = new ArrayList<>();
        if (scene.last(page)) {
            if (extra != null) buttons.add(extra);
            buttons.add(new DialogView.Button(scene.finishLabel(), () -> { if (scene != SmithTalk.NO_PLOT) open(player); }));
        } else buttons.add(new DialogView.Button("Dalej", () -> talk(player, scene, page + 1, extra)));
        player.showDialog(DialogView.build(plugin, scene, page, player.getName(), CoreSounds.packLoaded(player), buttons));
        CoreSounds.play(player, CoreSounds.HELP_PAGE, .5f, .8f);
    }
    private void topics(Player player) {
        List<DialogView.Button> buttons = new ArrayList<>();
        topic(buttons, player, "Jak pracujesz?", SmithTalk.WORK);
        topic(buttons, player, "Co to za eliksir?", SmithTalk.ELIXIR);
        topic(buttons, player, "Co mi doradzisz?", SmithTalk.ADVICE);
        topic(buttons, player, "Skąd masz ten młot?", SmithTalk.STORY);
        topic(buttons, player, "Opowiedz żart", SmithTalk.JOKE);
        buttons.add(new DialogView.Button("Wracam do kucia", () -> open(player)));
        player.showDialog(DialogView.build(plugin, SmithTalk.ASK, 0, player.getName(), CoreSounds.packLoaded(player), buttons));
        CoreSounds.play(player, CoreSounds.npc(NpcKind.KUZNIA.id()), .6f, 1f, "entity.villager.trade");
    }
    private void topic(List<DialogView.Button> buttons, Player player, String label, GuideScene scene) {
        buttons.add(new DialogView.Button(label, () -> talk(player, scene, 0, null)));
    }

    // ------------------------------------------------------------------------------------ the window
    private void open(Player player) {
        if (!allowed.test(player) || !hasPlot.test(player)) return;
        Screen screen = new Screen(player.getUniqueId());
        screen.inventory = Bukkit.createInventory(screen, 54, Colors.guiTitle(GuiTheme.title("MISTRZ KUŹNI")));
        say(screen, Mood.HELLO);
        int held = player.getInventory().getHeldItemSlot();
        if (forgeable(player.getInventory().getItem(held))) lay(screen, player, held);
        render(player, screen);
        open.put(player.getUniqueId(), screen);
        player.openInventory(screen.inventory);
        CoreSounds.play(player, CoreSounds.FORGE_OPEN, .7f, 1f);
    }
    private static void say(Screen screen, Mood mood) { screen.speech = SmithTalk.line(mood, ThreadLocalRandom.current()); }
    private void lay(Screen screen, Player player, int slot) {
        ItemStack item = player.getInventory().getItem(slot);
        screen.slot = slot;
        screen.item = item == null ? null : item.clone();
        screen.confirm = "";
        say(screen, item != null && done(item) >= ForgeRules.MAX_UPGRADES ? Mood.FULL : Mood.ITEM);
    }

    /** A signed weapon, tool or piece of armour of the server; souvenirs and things that never wear out do not count. */
    private boolean forgeable(ItemStack item) {
        if (item == null || item.getType().isAir() || item.getType().getMaxDurability() <= 0 || item.getAmount() != 1 || EventWorkshopItems.marked(item) != null) return false;
        if (!items.ready().isDone() || items.ready().isCompletedExceptionally()) return false;
        ItemStack copy = item.clone();
        String id = items.identity(copy);
        return id != null && items.isSpecial(copy, id) || abyssGear.test(copy);
    }
    private int done(ItemStack item) {
        Integer value = item.getItemMeta().getPersistentDataContainer().get(count, PersistentDataType.INTEGER);
        return value == null ? 0 : Math.clamp(value, 0, ForgeRules.MAX_UPGRADES);
    }
    private static Enchantment enchantment(Upgrade upgrade) { return Registry.ENCHANTMENT.get(NamespacedKey.minecraft(upgrade.enchant())); }
    /** Every improvement that fits this kind of item, also the finished ones, in the order of {@link ForgeRules#UPGRADES}. */
    private static List<Upgrade> fitting(ItemStack item) {
        ItemStack bare = new ItemStack(item.getType());
        List<Upgrade> out = new ArrayList<>();
        for (Upgrade upgrade : ForgeRules.UPGRADES) {
            Enchantment enchant = enchantment(upgrade);
            if (enchant != null && (enchant.canEnchantItem(bare) || item.containsEnchantment(enchant))) out.add(upgrade);
        }
        return out.size() > 7 ? out.subList(0, 7) : out;
    }
    private static int cap(Upgrade upgrade, Enchantment enchant) { return Math.min(upgrade.max(), enchant.getMaxLevel()); }
    private static Enchantment conflict(ItemStack item, Enchantment enchant) {
        return item.getEnchantments().keySet().stream().filter(other -> !other.equals(enchant) && enchant.conflictsWith(other)).findFirst().orElse(null);
    }
    private int elixirs(Player player) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents())
            if (stack != null && ForgeRules.ELIXIR.equals(items.identity(stack)) && items.isSpecial(stack.clone(), ForgeRules.ELIXIR)) total += stack.getAmount();
        return total;
    }
    private static int plain(Player player, Material material) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) if (ordinary(stack, material)) total += stack.getAmount();
        return total;
    }
    /** Never burn an item of the server that happens to look like an ingredient. */
    private static boolean ordinary(ItemStack stack, Material material) {
        return stack != null && stack.getType() == material && !pl.lokos.core.items.SpecialItemGuard.marked(stack);
    }

    private void render(Player player, Screen screen) {
        Inventory inv = screen.inventory;
        ProfileGuiStyle.fill(inv);
        screen.upgrades.clear();
        int elixirs = elixirs(player), level = player.getLevel();
        inv.setItem(SMITH, GuiTheme.button(Material.MACE, "&#FF9D63&l" + SmithTalk.NAME, "&#E8EEF6„" + screen.speech + "”"));
        inv.setItem(ELIXIR, brewButton(player, screen, elixirs, level));
        inv.setItem(EXPERIENCE, GuiTheme.button(Material.EXPERIENCE_BOTTLE, "&#89E5B0&lTwoje doświadczenie",
                "&#BBC8D7Masz poziomów: &#FFE47A" + level, "&#BBC8D7Zbierzesz je z mobów, rud, pieca i zleceń.", "&#BBC8D7Zapas możesz trzymać w magazynie działki."));
        if (screen.item == null) {
            inv.setItem(INPUT, GuiTheme.button(Material.ANVIL, "&#FFE47A&lPołóż przedmiot",
                    "&#E8EEF6Kliknij go w swoim ekwipunku na dole.", "&#BBC8D7Pasują bronie, narzędzia i zbroje specjalne.", "&#70D6E8Skąd je wziąć: /przedmioty"));
            inv.setItem(HINT, GuiTheme.button(Material.PAPER, "&#BBC8D7Tu pojawią się ulepszenia", "&#8D99A8Najpierw połóż przedmiot na kowadle."));
        } else {
            inv.setItem(INPUT, picture(screen.item));
            int done = done(screen.item);
            List<Upgrade> fitting = fitting(screen.item);
            int[] slots = ForgeRules.slots(fitting.size());
            for (int i = 0; i < slots.length; i++) {
                screen.upgrades.put(slots[i], fitting.get(i));
                inv.setItem(slots[i], upgradeButton(screen, fitting.get(i), done, elixirs, level));
            }
            for (int i = 0; i < ForgeRules.MAX_UPGRADES; i++) inv.setItem(EMBER + i, ember(i < done, done));
            inv.setItem(REPAIR, repairButton(screen, level));
            inv.setItem(NETHERITE, netheriteButton(player, screen, level));
        }
        inv.setItem(TALK, GuiTheme.action(Material.WRITABLE_BOOK, "&#70D6E8Pogadaj z mistrzem", "&#BBC8D7Opowie o pracy, eliksirze i swoim młocie."));
        inv.setItem(CLOSE, GuiTheme.action(Material.BARRIER, "&#FF727FZamknij"));
        inv.setItem(HELP, GuiTheme.button(Material.KNOWLEDGE_BOOK, "&#FFE47AWażne zasady",
                "&#E8EEF6Przedmiot cały czas leży u Ciebie. Nie zginie.", "&#E8EEF6Ulepszenia nie da się cofnąć ani przenieść.",
                "&#E8EEF6Nazwy nie zmienimy. Taki jest ten przedmiot.", "&#BBC8D7Zwykłe kowadło, stół do zaklinania i kamień", "&#BBC8D7szlifierski nie działają na te przedmioty."));
    }
    /** One of five places for an improvement: a glowing one is used, a cold one is still free. */
    private static ItemStack ember(boolean used, int done) {
        return GuiTheme.button(used ? Material.FIRE_CHARGE : Material.FIREWORK_STAR, "&#FFB366&lUlepszenia: " + done + " z " + ForgeRules.MAX_UPGRADES,
                "&#E8EEF6Tyle zniesie jeden przedmiot. Wybieraj z głową.", "&#BBC8D7Im dalej, tym więcej poziomów i eliksirów.");
    }
    private static ItemStack glowing(ItemStack icon) { icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true)); return icon; }
    /** A copy without any mark, so the client never holds something that looks like a real item of ours. */
    private static ItemStack picture(ItemStack item) {
        ItemStack copy = item.clone();
        var meta = copy.getItemMeta();
        for (NamespacedKey key : Set.copyOf(meta.getPersistentDataContainer().getKeys())) meta.getPersistentDataContainer().remove(key);
        copy.setItemMeta(meta);
        return copy;
    }
    private static String need(String what, int have, int need) {
        return (have >= need ? "&#89E5B0✔ " : "&#FF727F✘ ") + what + ": &#E8EEF6" + need + " &#687A8C(masz " + have + ")";
    }
    private static boolean waiting(Screen screen, String action) { return action.equals(screen.confirm) && System.currentTimeMillis() < screen.confirmUntil; }
    private static String click(Screen screen, String action, boolean ready, String verb) {
        return !ready ? "&#FF727FCzegoś jeszcze brakuje" : waiting(screen, action) ? "&#FFE47A&lKliknij jeszcze raz, aby " + verb + "!" : "&#89E5B0Kliknij, aby " + verb;
    }
    private ItemStack upgradeButton(Screen screen, Upgrade upgrade, int done, int elixirs, int level) {
        Enchantment enchant = enchantment(upgrade);
        int now = screen.item.getEnchantmentLevel(enchant), cap = cap(upgrade, enchant);
        String name = EnchantmentNames.polish(upgrade.enchant());
        if (now >= cap) return glowing(GuiTheme.button(upgrade.icon(), "&#89E5B0&l" + name + " " + EnchantmentDisplay.level(now), "&#E8EEF6" + upgrade.gives(), "&#89E5B0✔ To już najwyższy poziom."));
        String title = "&#9CF2FF&l" + name + " " + (now == 0 ? "" : EnchantmentDisplay.level(now) + " &#687A8C→ ") + "&#FFE47A" + EnchantmentDisplay.level(now + 1);
        Enchantment other = conflict(screen.item, enchant);
        if (other != null) return GuiTheme.button(upgrade.icon(), title, "&#E8EEF6" + upgrade.gives(), "&#FF727FNie łączy się z: " + EnchantmentNames.polish(other.getKey().getKey()) + ".");
        if (done >= ForgeRules.MAX_UPGRADES) return GuiTheme.button(upgrade.icon(), title, "&#E8EEF6" + upgrade.gives(), "&#FF727FTen przedmiot ma już " + ForgeRules.MAX_UPGRADES + " ulepszeń.");
        int price = ForgeRules.elixirs(done, upgrade), levels = ForgeRules.levels(done);
        return GuiTheme.button(upgrade.icon(), title, "&#E8EEF6" + upgrade.gives(), " ", need("Eliksir Kuźni", elixirs, price), need("Poziomy", level, levels), " ",
                click(screen, upgrade.enchant(), elixirs >= price && level >= levels, "ulepszyć"));
    }
    private ItemStack brewButton(Player player, Screen screen, int elixirs, int level) {
        List<String> lore = new ArrayList<>(List.of("&#E8EEF6Bez niego nie ulepszysz przedmiotu.", "&#BBC8D7Masz: &#FFE47A" + elixirs + " szt.", " ", "&#FFB366Składniki na 1 eliksir:"));
        boolean ready = level >= ForgeRules.BREW_LEVELS;
        for (var entry : ForgeRules.ingredients().entrySet()) {
            int have = plain(player, entry.getKey());
            ready &= have >= entry.getValue();
            lore.add(need(ForgeRules.ingredientName(entry.getKey()), have, entry.getValue()));
            if (have >= entry.getValue()) continue;
            for (String line : ForgeRules.ingredientSource(entry.getKey())) lore.add("&#687A8C• &#A8B7C9" + line);
        }
        lore.add(need("Poziomy", level, ForgeRules.BREW_LEVELS));
        lore.add(" ");
        lore.add(click(screen, "brew", ready, "uwarzyć eliksir"));
        return pl.lokos.core.items.CoreItemModels.apply(GuiTheme.button(Material.DRAGON_BREATH, "&#FF9D63&lEliksir Kuźni", lore.toArray(String[]::new)), ForgeRules.ELIXIR);
    }
    private static int damage(ItemStack item) { return item.getItemMeta() instanceof Damageable meta && meta.hasDamage() ? meta.getDamage() : 0; }
    private ItemStack repairButton(Screen screen, int level) {
        int damage = damage(screen.item), max = screen.item.getType().getMaxDurability();
        if (damage == 0) return GuiTheme.button(Material.IRON_INGOT, "&#89E5B0&lNaprawa", "&#89E5B0✔ Przedmiot jest cały.");
        int price = ForgeRules.repairLevels(damage, max);
        return GuiTheme.button(Material.IRON_INGOT, "&#9CF2FF&lNapraw do końca", "&#BBC8D7Zostało: &#FFE47A" + Math.max(1, Math.round(100f * (max - damage) / max)) + "%",
                "&#BBC8D7Nie zużywa ulepszeń ani eliksiru.", " ", need("Poziomy", level, price), " ", click(screen, "repair", level >= price, "naprawić"));
    }
    private ItemStack netheriteButton(Player player, Screen screen, int level) {
        if (screen.item.getType().name().startsWith("NETHERITE_")) return GuiTheme.button(Material.NETHERITE_INGOT, "&#89E5B0&lNetheryt", "&#89E5B0✔ Ten przedmiot jest już z netherytu.");
        if (toNetherite(screen.item) == null) return GuiTheme.button(Material.NETHERITE_INGOT, "&#8D99A8&lNetheryt", "&#BBC8D7Przekuję tylko przedmioty z diamentu.");
        int ingots = plain(player, Material.NETHERITE_INGOT), templates = plain(player, Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE);
        return GuiTheme.button(Material.NETHERITE_INGOT, "&#B58AFF&lPrzekuj w netheryt", "&#E8EEF6Mocniejszy, trwalszy i nie spłonie w lawie.", "&#BBC8D7Zaklęcia, moc i wygląd zostają.", " ",
                need("Sztabka netherytu", ingots, 1), need("Szablon netherytowego ulepszenia", templates, 1), need("Poziomy", level, ForgeRules.NETHERITE_LEVELS), " ",
                click(screen, "netherite", ingots >= 1 && templates >= 1 && level >= ForgeRules.NETHERITE_LEVELS, "przekuć"));
    }
    /** Only diamond pieces signed by SpecialItemService: their signature allows this one change of the material. */
    private Material toNetherite(ItemStack item) {
        String name = item.getType().name();
        return !name.startsWith("DIAMOND_") || items.identity(item) == null ? null : Material.getMaterial("NETHERITE_" + name.substring("DIAMOND_".length()));
    }

    // ------------------------------------------------------------------------------------ work
    /** The item on the anvil, only when it is still exactly the one the player sees. */
    private ItemStack current(Player player, Screen screen) {
        if (screen.item == null) return null;
        ItemStack real = player.getInventory().getItem(screen.slot);
        return real != null && real.equals(screen.item) && forgeable(real) ? real.clone() : null;
    }
    private void refuse(Player player, Screen screen, Mood mood) {
        say(screen, mood);
        CoreSounds.play(player, CoreSounds.FORGE_DENY, .6f, 1f);
        render(player, screen);
    }
    /** The first click asks, the second one works. */
    private boolean confirmed(Player player, Screen screen, String action) {
        if (waiting(screen, action)) { screen.confirm = ""; return true; }
        screen.confirm = action;
        screen.confirmUntil = System.currentTimeMillis() + CONFIRM_MILLIS;
        player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, .5f, 1.5f);
        render(player, screen);
        return false;
    }
    private boolean stale(Player player, Screen screen, ItemStack real) {
        if (real != null) return false;
        if (screen.slot >= 0 && forgeable(player.getInventory().getItem(screen.slot))) lay(screen, player, screen.slot);
        else { screen.item = null; screen.slot = -1; }
        refuse(player, screen, screen.item == null ? Mood.HELLO : Mood.ITEM);
        return true;
    }
    private void upgrade(Player player, Screen screen, Upgrade upgrade) {
        ItemStack real = current(player, screen);
        if (stale(player, screen, real)) return;
        Enchantment enchant = enchantment(upgrade);
        int done = done(real), now = real.getEnchantmentLevel(enchant), price = ForgeRules.elixirs(done, upgrade), levels = ForgeRules.levels(done);
        if (now >= cap(upgrade, enchant) || conflict(real, enchant) != null || done >= ForgeRules.MAX_UPGRADES) { refuse(player, screen, Mood.FULL); return; }
        if (elixirs(player) < price || player.getLevel() < levels) { refuse(player, screen, Mood.POOR); return; }
        if (!confirmed(player, screen, upgrade.enchant())) return;
        take(player, stack -> ForgeRules.ELIXIR.equals(items.identity(stack)) && items.isSpecial(stack.clone(), ForgeRules.ELIXIR), price);
        player.setLevel(player.getLevel() - levels);
        var meta = real.getItemMeta();
        meta.addEnchant(enchant, now + 1, true);
        meta.getPersistentDataContainer().set(count, PersistentDataType.INTEGER, done + 1);
        real.setItemMeta(meta);
        EnchantmentDisplay.style(real);
        finish(player, screen, real, Mood.DONE);
        plugin.getLogger().info("Kuźnia: " + player.getName() + " • " + name(real) + " • " + upgrade.enchant() + " " + (now + 1) + " • ulepszenie " + (done + 1));
    }
    private void repair(Player player, Screen screen) {
        ItemStack real = current(player, screen);
        if (stale(player, screen, real)) return;
        int damage = damage(real), price = ForgeRules.repairLevels(damage, real.getType().getMaxDurability());
        if (damage == 0) return;
        if (player.getLevel() < price) { refuse(player, screen, Mood.POOR); return; }
        if (!confirmed(player, screen, "repair")) return;
        player.setLevel(player.getLevel() - price);
        real.editMeta(Damageable.class, meta -> meta.setDamage(0));
        finish(player, screen, real, Mood.REPAIRED);
    }
    private void netherite(Player player, Screen screen) {
        ItemStack real = current(player, screen);
        if (stale(player, screen, real)) return;
        Material next = toNetherite(real);
        if (next == null) return;
        if (plain(player, Material.NETHERITE_INGOT) < 1 || plain(player, Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE) < 1 || player.getLevel() < ForgeRules.NETHERITE_LEVELS) {
            refuse(player, screen, Mood.POOR); return;
        }
        if (!confirmed(player, screen, "netherite")) return;
        ItemStack forged = real.withType(next);
        // The signature service recognises this change and signs the new material; anything else must stay untouched.
        if (!items.isSpecial(forged, items.identity(forged))) { refuse(player, screen, Mood.FULL); return; }
        take(player, stack -> ordinary(stack, Material.NETHERITE_INGOT), 1);
        take(player, stack -> ordinary(stack, Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE), 1);
        player.setLevel(player.getLevel() - ForgeRules.NETHERITE_LEVELS);
        finish(player, screen, forged, Mood.NETHERITE);
        plugin.getLogger().info("Kuźnia: " + player.getName() + " • " + name(forged) + " • netheryt");
    }
    private void brew(Player player, Screen screen) {
        boolean ready = player.getLevel() >= ForgeRules.BREW_LEVELS;
        for (var entry : ForgeRules.ingredients().entrySet()) ready &= plain(player, entry.getKey()) >= entry.getValue();
        if (!ready) { refuse(player, screen, Mood.POOR); return; }
        if (!confirmed(player, screen, "brew")) return;
        for (var entry : ForgeRules.ingredients().entrySet()) take(player, stack -> ordinary(stack, entry.getKey()), entry.getValue());
        player.setLevel(player.getLevel() - ForgeRules.BREW_LEVELS);
        // The ingredients just freed the place; a full inventory still drops the bottle at the feet of its owner.
        for (ItemStack rest : player.getInventory().addItem(items.create(ForgeRules.ELIXIR)).values())
            player.getWorld().dropItem(player.getLocation(), rest, dropped -> dropped.setOwner(player.getUniqueId()));
        say(screen, Mood.BREWED);
        CoreSounds.play(player, CoreSounds.FORGE_BREW, .8f, 1f);
        render(player, screen);
    }
    private static void take(Player player, Predicate<ItemStack> what, int amount) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < 36 && amount > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || !what.test(stack)) continue;
            int used = Math.min(amount, stack.getAmount());
            amount -= used;
            if (used == stack.getAmount()) inventory.setItem(slot, null);
            else { stack.setAmount(stack.getAmount() - used); inventory.setItem(slot, stack); }
        }
        if (amount > 0) throw new IllegalStateException("Kuźnia: zabrakło składnika po sprawdzeniu.");
    }
    private String name(ItemStack item) { String id = items.identity(item); return id == null ? item.getType().name() : id; }

    /** The item is already changed; what follows is only the show: three blows and a finished piece. */
    private void finish(Player player, Screen screen, ItemStack forged, Mood mood) {
        player.getInventory().setItem(screen.slot, forged);
        screen.item = forged.clone();
        screen.busy = true;
        Inventory inv = screen.inventory;
        // While he works only the anvil and the embers stay: every blow lights more of them.
        ItemStack cold = GuiTheme.button(Material.FIREWORK_STAR, "&#FFB366&lKuję…", "&#BBC8D7Jeszcze chwila.");
        ItemStack hot = GuiTheme.button(Material.FIRE_CHARGE, "&#FFB366&lKuję…", "&#BBC8D7Jeszcze chwila.");
        inv.setItem(INPUT, glowing(picture(forged)));
        for (int k = 0; k < ForgeRules.MAX_UPGRADES; k++) inv.setItem(EMBER + k, cold);
        for (int slot = 28; slot <= 34; slot++) inv.setItem(slot, ProfileGuiStyle.pane());
        for (int slot : new int[]{REPAIR, NETHERITE}) inv.setItem(slot, ProfileGuiStyle.pane());
        for (int i = 0; i < STRIKES; i++) {
            float pitch = .9f + i * .12f;
            int lit = 1 + i * 2;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline()) return;
                CoreSounds.play(player, CoreSounds.FORGE_HIT, .8f, pitch);
                for (int k = 0; k < Math.min(lit, ForgeRules.MAX_UPGRADES); k++) inv.setItem(EMBER + (ForgeRules.MAX_UPGRADES - lit) / 2 + k, hot);
                sparks(player, 14);
            }, (long) i * STRIKE_TICKS);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            screen.busy = false;
            say(screen, mood);
            if (!player.isOnline()) return;
            CoreSounds.play(player, CoreSounds.FORGE_DONE, .9f, 1f);
            sparks(player, 30);
            if (open.get(player.getUniqueId()) == screen) render(player, screen);
        }, (long) STRIKES * STRIKE_TICKS + 4);
    }

    // ------------------------------------------------------------------------------------ sparks around the smith
    private static Location anvil(NpcDefinition npc) {
        var world = Bukkit.getWorld(npc.worldId());
        if (world == null || !world.isChunkLoaded((int) Math.floor(npc.x()) >> 4, (int) Math.floor(npc.z()) >> 4)) return null;
        double yaw = Math.toRadians(npc.yaw());
        return new Location(world, npc.x() - Math.sin(yaw) * .75, npc.y() + .95, npc.z() + Math.cos(yaw) * .75);
    }
    private void sparks(Player player, int amount) {
        npcs.get().stream().filter(npc -> npc.kind() == NpcKind.KUZNIA && npc.worldId().equals(player.getWorld().getUID())).map(ForgeService::anvil).filter(Objects::nonNull)
                .min(Comparator.comparingDouble(at -> at.distanceSquared(player.getLocation()))).ifPresent(at -> {
                    if (at.distanceSquared(player.getLocation()) > 12 * 12) return;
                    for (Player near : at.getWorld().getNearbyPlayers(at, 12)) {
                        near.spawnParticle(Particle.LAVA, at, Math.max(1, amount / 6), .1, .05, .1, 0);
                        near.spawnParticle(Particle.CRIT, at, amount, .15, .1, .15, .35);
                        near.spawnParticle(Particle.SMALL_FLAME, at, amount / 2, .2, .1, .2, .03);
                    }
                });
    }
    /** Twice a second: glowing embers around the smith and, every fourth second, a blow of the hammer. */
    public void ambient() {
        beat++;
        if (Bukkit.getTPS()[0] < 18) return;
        Set<UUID> heard = new HashSet<>();
        for (NpcDefinition npc : npcs.get()) {
            if (npc.kind() != NpcKind.KUZNIA) continue;
            Location at = anvil(npc);
            if (at == null) continue;
            var viewers = at.getWorld().getNearbyPlayers(at, AMBIENT_RANGE);
            if (viewers.isEmpty()) continue;
            boolean strike = beat % 8 == 0;
            double turn = beat * .55;
            Location ember = new Location(at.getWorld(), npc.x() + Math.cos(turn) * .8, npc.y() + .15 + (beat % 6) * .28, npc.z() + Math.sin(turn) * .8);
            for (Player viewer : viewers) {
                viewer.spawnParticle(Particle.SMALL_FLAME, ember, 1, .03, .03, .03, .004);
                if (beat % 3 == 0) viewer.spawnParticle(Particle.SMOKE, at, 1, .08, .02, .08, .01);
                if (!strike) continue;
                viewer.spawnParticle(Particle.CRIT, at, 7, .1, .05, .1, .3);
                viewer.spawnParticle(Particle.LAVA, at, 1, .05, .02, .05, 0);
                if (heard.add(viewer.getUniqueId()) && !open.containsKey(viewer.getUniqueId()))
                    viewer.playSound(at, org.bukkit.Sound.BLOCK_ANVIL_LAND, .09f, 1.75f);
            }
        }
    }

    // ------------------------------------------------------------------------------------ clicks
    @EventHandler(priority = EventPriority.HIGHEST) public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Screen screen)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !player.getUniqueId().equals(screen.viewer) || event.getClickedInventory() == null
                || !(event.getClick().isLeftClick() || event.getClick().isRightClick()) || !allowed.test(player)) return;
        boolean bottom = event.getClickedInventory() == event.getView().getBottomInventory();
        int slot = event.getSlot();
        // The slots change on the next tick: a window must not be redrawn inside its own click.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || open.get(player.getUniqueId()) != screen || player.getOpenInventory().getTopInventory() != screen.inventory) return;
            if (screen.busy) { say(screen, Mood.WAIT); return; }
            if (bottom) choose(player, screen, slot); else act(player, screen, slot);
        });
    }
    private void choose(Player player, Screen screen, int slot) {
        ItemStack item = player.getInventory().getItem(slot);
        if (item == null || item.getType().isAir()) return;
        if (!forgeable(item)) { refuse(player, screen, Mood.WRONG); return; }
        lay(screen, player, slot);
        render(player, screen);
        CoreSounds.play(player, CoreSounds.FORGE_LAY, .8f, 1f);
    }
    private void act(Player player, Screen screen, int slot) {
        if (screen.upgrades.containsKey(slot)) { upgrade(player, screen, screen.upgrades.get(slot)); return; }
        switch (slot) {
            case ELIXIR -> brew(player, screen);
            case INPUT -> {
                if (screen.item == null) return;
                screen.item = null; screen.slot = -1; screen.confirm = "";
                say(screen, Mood.HELLO);
                render(player, screen);
                CoreSounds.play(player, CoreSounds.FORGE_LAY, .5f, .8f);
            }
            case REPAIR -> { if (screen.item != null) repair(player, screen); }
            case NETHERITE -> { if (screen.item != null) netherite(player, screen); }
            case TALK, SMITH -> { player.closeInventory(); topics(player); }
            case CLOSE -> { GuiSoundService.play(player, GuiSoundService.Cue.NAVIGATE); player.closeInventory(); }
            default -> {}
        }
    }
    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Screen) event.setCancelled(true);
    }
    @EventHandler public void close(org.bukkit.event.inventory.InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof Screen screen) open.remove(screen.viewer, screen);
    }
    @EventHandler public void quit(PlayerQuitEvent event) { open.remove(event.getPlayer().getUniqueId()); }
}
