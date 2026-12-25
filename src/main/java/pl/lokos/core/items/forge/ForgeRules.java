package pl.lokos.core.items.forge;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;

/** What the Forge Master can do and what it costs. Pure data: no server needed. */
public final class ForgeRules {
    private ForgeRules() {}
    /** The elixir as a special item (SpecialItemService). */
    public static final String ELIXIR = "eliksir_kuzni";
    /** One item takes five improvements in its whole life, so the player has to choose. */
    public static final int MAX_UPGRADES = 5;
    /** Levels to brew one elixir. */
    public static final int BREW_LEVELS = 30;
    public static final int NETHERITE_LEVELS = 10;
    private static final int REPAIR_LEVELS = 15, REPAIR_MIN = 3;

    /**
     * One improvement: the enchantment of the game, the highest level (never above the game's own), what it gives and extra elixirs.
     * Knockback, punch, thorns and curses are left out on purpose: they only annoy others in fights.
     */
    public record Upgrade(String enchant, int max, String gives, Material icon, int extra) {}
    public static final List<Upgrade> UPGRADES = List.of(
            new Upgrade("sharpness", 5, "Mocniejsze ciosy.", Material.IRON_SWORD, 0),
            new Upgrade("power", 5, "Mocniejsze strzały.", Material.ARROW, 0),
            new Upgrade("efficiency", 5, "Szybsze kopanie.", Material.GOLDEN_PICKAXE, 0),
            new Upgrade("protection", 4, "Mniej obrażeń od ciosów.", Material.IRON_CHESTPLATE, 0),
            new Upgrade("impaling", 5, "Mocniejsze ciosy w wodzie.", Material.PRISMARINE_SHARD, 0),
            new Upgrade("quick_charge", 3, "Kusza ładuje się szybciej.", Material.CROSSBOW, 0),
            new Upgrade("piercing", 4, "Strzała przebija kilka celów.", Material.SPECTRAL_ARROW, 0),
            new Upgrade("multishot", 1, "Trzy strzały naraz.", Material.FIREWORK_ROCKET, 0),
            new Upgrade("fire_aspect", 2, "Podpala trafionego.", Material.BLAZE_POWDER, 0),
            new Upgrade("flame", 1, "Strzały podpalają.", Material.BLAZE_POWDER, 0),
            new Upgrade("looting", 3, "Więcej łupu z mobów.", Material.BONE, 0),
            new Upgrade("fortune", 3, "Więcej surowca z rudy.", Material.DIAMOND, 0),
            new Upgrade("silk_touch", 1, "Bloki wypadają w całości.", Material.GLASS, 0),
            new Upgrade("sweeping_edge", 3, "Mocniejszy zamach w kilka mobów.", Material.FEATHER, 0),
            new Upgrade("infinity", 1, "Wystarczy jedna strzała.", Material.TIPPED_ARROW, 0),
            new Upgrade("loyalty", 3, "Trójząb wraca szybciej.", Material.LEAD, 0),
            new Upgrade("channeling", 1, "Trójząb ściąga piorun w burzy.", Material.LIGHTNING_ROD, 0),
            new Upgrade("luck_of_the_sea", 3, "Lepsze łupy z wędki.", Material.NAUTILUS_SHELL, 0),
            new Upgrade("lure", 3, "Ryby biorą szybciej.", Material.COD, 0),
            new Upgrade("feather_falling", 4, "Mniej obrażeń od upadku.", Material.FEATHER, 0),
            new Upgrade("depth_strider", 3, "Szybciej chodzisz w wodzie.", Material.TURTLE_SCUTE, 0),
            new Upgrade("respiration", 3, "Dłużej oddychasz pod wodą.", Material.PUFFERFISH, 0),
            new Upgrade("aqua_affinity", 1, "Zwykłe kopanie pod wodą.", Material.WATER_BUCKET, 0),
            new Upgrade("swift_sneak", 3, "Szybciej chodzisz, gdy kucasz.", Material.RABBIT_FOOT, 0),
            new Upgrade("unbreaking", 3, "Przedmiot wolniej się zużywa.", Material.OBSIDIAN, 0),
            new Upgrade("mending", 1, "Doświadczenie samo go naprawia.", Material.EMERALD, 1));

    /** Ingredients of one elixir: hard to get, each from another part of the world. */
    public static Map<Material, Integer> ingredients() {
        Map<Material, Integer> out = new LinkedHashMap<>();
        out.put(Material.NETHERITE_SCRAP, 2);
        out.put(Material.ECHO_SHARD, 1);
        out.put(Material.GHAST_TEAR, 2);
        out.put(Material.BLAZE_ROD, 8);
        out.put(Material.DIAMOND, 4);
        return out;
    }
    public static String ingredientName(Material material) {
        return switch (material) {
            case NETHERITE_SCRAP -> "Odłamek netherytu";
            case ECHO_SHARD -> "Odłamek echa";
            case GHAST_TEAR -> "Łza ghasta";
            case BLAZE_ROD -> "Płomienna różdżka";
            case DIAMOND -> "Diament";
            default -> material.name();
        };
    }
    /** What it is and where to get it, in short lines that fit the tooltip. Prices come from the shop itself. */
    public static java.util.List<String> ingredientSource(Material material) {
        return switch (material) {
            case NETHERITE_SCRAP -> java.util.List.of("Wykop pradawne zgliszcza w Netherze", "i przepal je w piecu.");
            case ECHO_SHARD -> java.util.List.of("Ciemny kryształ, składnik eliksiru.", "Kupisz go: /sklep → Kup → Różne, " + shop(material) + ".",
                    "Czasem za szmaragdy: /wymiana zamiana.", "Leży też w pradawnych miastach (Y −50).");
            case GHAST_TEAR -> java.util.List.of("Wypada z ghastów w Netherze.", "Kupisz ją też w /sklep za " + shop(material) + ".");
            case BLAZE_ROD -> java.util.List.of("Wypada z płomyków w Netherze.", "Kupisz ją też w /sklep za " + shop(material) + ".");
            default -> java.util.List.of("Wykop go głęboko, najlepiej przy Y −59.");
        };
    }
    private static String shop(Material material) {
        return pl.lokos.core.economy.EconomyManager.format(java.util.Objects.requireNonNull(pl.lokos.core.market.BuildingShopCatalog.product(material.name())).baseCents()) + " $";
    }
    /** Elixirs for the next improvement of an item that already has {@code done} of them: 1, 1, 1, 2, 2. */
    public static int elixirs(int done, Upgrade upgrade) { return (done < 3 ? 1 : 2) + upgrade.extra(); }
    /** Levels for the next improvement: 10, 15, 20, 25, 30. */
    public static int levels(int done) { return 10 + 5 * Math.clamp(done, 0, MAX_UPGRADES - 1); }
    /** A full repair: up to 15 levels, less for a small dent. Zero when nothing is broken. */
    public static int repairLevels(int damage, int max) {
        return damage <= 0 || max <= 0 ? 0 : Math.max(REPAIR_MIN, (int) Math.ceil(REPAIR_LEVELS * Math.min(1d, damage / (double) max)));
    }
    /** Slots of the improvements: one row that is the same on both sides of the middle, whatever their number. */
    static int[] slots(int count) {
        return switch (count) {
            case 0 -> new int[0];
            case 1 -> new int[]{31};
            case 2 -> new int[]{30, 32};
            case 3 -> new int[]{29, 31, 33};
            case 4 -> new int[]{28, 30, 32, 34};
            case 5 -> new int[]{29, 30, 31, 32, 33};
            case 6 -> new int[]{28, 29, 30, 32, 33, 34};
            case 7 -> new int[]{28, 29, 30, 31, 32, 33, 34};
            default -> throw new IllegalArgumentException("Za dużo ulepszeń w jednym rzędzie: " + count);
        };
    }
}
