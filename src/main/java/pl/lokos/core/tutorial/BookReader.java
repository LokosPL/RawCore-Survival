package pl.lokos.core.tutorial;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import pl.lokos.core.tutorial.BookText.BookPage;
import pl.lokos.core.tutorial.BookText.Face;
import pl.lokos.core.tutorial.BookText.Line;
import pl.lokos.core.tutorial.BookText.Run;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.function.Consumer;

import static pl.lokos.core.tutorial.BookLayout.*;

/**
 * One player reading "Księga RawCraft": a private 3D scene (table, book stand, book, candle, ink, buttons, text) made of
 * item and text display entities that only this player can see. The reader sits on an invisible seat, so they cannot walk
 * away; the mouse wheel turns pages, left click presses the button under the crosshair, Shift closes the book.
 *
 * <p>Every part is posed through its display {@link Transformation} while the entity itself stays at one anchor point
 * (table centre, yaw 0). The scene is turned by {@code θ = π − yaw} so that the table faces the reader.
 */
final class BookReader {
    enum Phase { OPENING, READING, FLIPPING, CLOSING, DEAD }

    private static final int STAGE_DEG = 30;
    private static final int STAGE_TICKS = 2;
    private static final int SLOTS = BODY_LINES + 2;               // title, body lines, folio
    private static final float HIDDEN = 0.0001f;

    private final Plugin plugin;
    private final Player player;
    private final BookContent content;
    private final String anchorMode;
    private final Runnable onEnd;
    private final Consumer<Player> fallback;
    private final Random random = new Random();

    private Location origin;
    private Location anchor;
    private Quaternionf base = new Quaternionf();
    private final Quaternionf tilt = new Quaternionf().rotateX((float) -Math.toRadians(TILT_DEG));
    private final Vector3f planeCentre = new Vector3f((float) PLANE_CENTRE[0], (float) PLANE_CENTRE[1], (float) PLANE_CENTRE[2]);

    private final List<Display> displays = new ArrayList<>();
    private ArmorStand seat;
    private Phase phase = Phase.OPENING;
    private boolean destroyed;
    private long tick;
    private long lastClick = -100;

    private int spread;
    private int pendingTarget = -1;
    private double openness;
    private Runnable afterClose;

    private Part table, backdrop, candle, flame, inkwell, stand, spine, halfL, halfR, leaf, arrowL, arrowR, seal;
    private final Part[] tabs = new Part[TABS];
    private Slot[] left, right, leafSlots;
    private List<Placed> leftPlaced = List.of(), rightPlaced = List.of();
    private List<Region> regions = new ArrayList<>();
    private Region hover;

    BookReader(Plugin plugin, Player player, BookContent content, String anchorMode, Runnable onEnd, Consumer<Player> fallback) {
        this.plugin = plugin;
        this.player = player;
        this.content = content;
        this.anchorMode = anchorMode;
        this.onEnd = onEnd;
        this.fallback = fallback;
    }

    Player player() {
        return player;
    }

    boolean alive() {
        return !destroyed;
    }

    // ================================================================================================ frames
    private Vector3f tablePos(double x, double y, double z) {
        return base.transform(new Vector3f((float) x, (float) y, (float) z));
    }

    private Vector3f planePos(double x, double y, double z) {
        Vector3f v = new Vector3f((float) x, (float) y, (float) z);
        tilt.transform(v);
        v.add(planeCentre);
        return base.transform(v);
    }

    private Quaternionf planeRot(Quaternionf local) {
        return new Quaternionf(base).mul(tilt).mul(local);
    }

    private static Quaternionf ry(double radians) {
        return new Quaternionf().rotateY((float) radians);
    }

    // ================================================================================================ parts
    /** A display plus the pose it should have; {@link #flush} sends it to the client. */
    private final class Part {
        final Display display;
        final Vector3f pos = new Vector3f();
        final Quaternionf rot = new Quaternionf();
        final Vector3f scale = new Vector3f(1);
        boolean shown = true;

        Part(Display display) {
            this.display = display;
        }

        Part table(double x, double y, double z, double s) {
            pos.set(tablePos(x, y, z));
            rot.set(base);
            scale.set((float) s);
            return this;
        }

        Part plane(double x, double y, double z, Quaternionf local, double sx, double sy, double sz) {
            pos.set(planePos(x, y, z));
            rot.set(planeRot(local));
            scale.set((float) sx, (float) sy, (float) sz);
            return this;
        }

        Part plane(double x, double y, double z, double s) {
            return plane(x, y, z, new Quaternionf(), s, s, s);
        }

        void flush(int ticks) {
            flush(ticks, false);
        }

        void flush(int ticks, boolean collapsed) {
            Vector3f s = shown && !collapsed ? scale : new Vector3f(HIDDEN);
            if (!display.isValid()) return;
            if (ticks > 0) {
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(ticks);
            } else {
                display.setInterpolationDuration(0);
            }
            display.setTransformation(new Transformation(new Vector3f(pos), new Quaternionf(rot), s, new Quaternionf()));
        }
    }

    private void common(Display d) {
        d.setPersistent(false);
        d.setVisibleByDefault(false);
        d.setGravity(false);
        d.setInvulnerable(true);
        d.setBillboard(Display.Billboard.FIXED);
        d.setBrightness(new Display.Brightness(15, 15));
        d.setViewRange(1.2f);
        d.setShadowRadius(0f);
        d.setShadowStrength(0f);
        // Spawn collapsed; the opening animation grows it.
        d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(HIDDEN), new Quaternionf()));
        displays.add(d);
    }

    private Part item(String model) {
        ItemDisplay d = anchor.getWorld().spawn(anchor, ItemDisplay.class, e -> {
            common(e);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            e.setItemStack(modelStack(model));
        });
        player.showEntity(plugin, d);
        return new Part(d);
    }

    private ItemStack modelStack(String model) {
        ItemStack stack = new ItemStack(Material.PAPER);
        ItemMeta meta = stack.getItemMeta();
        meta.setItemModel(new NamespacedKey("core", model));
        stack.setItemMeta(meta);
        return stack;
    }

    private final class Slot {
        final Part part;
        final TextDisplay text;
        Component shown = Component.empty();
        // plane-frame position of the slot's text (centre of the line) and its scale
        double x, y, z = TEXT_Z;
        float scale = (float) TEXT_SCALE;

        Slot(Part part, TextDisplay text) {
            this.part = part;
            this.text = text;
        }

        void text(Component value) {
            if (!Objects.equals(shown, value)) {
                shown = value;
                text.text(value);
            }
        }
    }

    private Slot[] textSet() {
        Slot[] set = new Slot[SLOTS];
        for (int i = 0; i < SLOTS; i++) {
            TextDisplay d = anchor.getWorld().spawn(anchor, TextDisplay.class, e -> {
                common(e);
                e.setAlignment(TextDisplay.TextAlignment.LEFT);
                e.setLineWidth(2000);
                e.setShadowed(false);
                e.setSeeThrough(false);
                e.setDefaultBackground(false);
                e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                e.text(Component.empty());
            });
            player.showEntity(plugin, d);
            set[i] = new Slot(new Part(d), d);
            set[i].part.shown = true;
        }
        return set;
    }

    // ================================================================================================ lifecycle
    /**
     * Mounts the reader on an invisible seat and, two ticks later (once the seated eye position is known), builds the
     * scene. Returns false when the player cannot read now; a failure after that is reported through the fallback callback (a chat hint).
     */
    boolean start() {
        if (player.isInsideVehicle() || player.isSleeping() || player.isDead() || player.isFlying() || player.isSwimming()) return false;
        origin = player.getLocation().clone();
        place(player.getEyeLocation());
        if (obstructed(player.getEyeLocation())) return false;
        seat = origin.getWorld().spawn(origin, ArmorStand.class, e -> {
            e.setPersistent(false);
            e.setInvisible(true);
            e.setMarker(true);
            e.setSmall(true);
            e.setGravity(false);
            e.setInvulnerable(true);
            e.setSilent(true);
            e.setBasePlate(false);
            e.setArms(false);
        });
        if (!seat.isValid() || !seat.addPassenger(player)) {
            seat.remove();
            seat = null;
            return false;
        }
        Bukkit.getScheduler().runTaskLater(plugin, this::begin, 2L);
        return true;
    }

    /** Anchors the table in front of the given eye position and turns the scene to face it. */
    private void place(Location eye) {
        double yaw = Math.toRadians(eye.getYaw());
        anchor = new Location(eye.getWorld(), eye.getX() - Math.sin(yaw) * DIST, eye.getY() - EYE_ABOVE, eye.getZ() + Math.cos(yaw) * DIST, 0f, 0f);
        base = ry(Math.PI - yaw);
    }

    private void begin() {
        if (destroyed) return;
        if (!player.isOnline() || seat == null || !seat.isValid() || player.getVehicle() != seat) {
            destroy();
            return;
        }
        Location eye = player.getEyeLocation();
        place(eye);
        boolean ok = !obstructed(eye);
        if (ok) {
            try {
                build();
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Tutorial book scene failed: " + ex);
                ok = false;
            }
        }
        if (!ok) {
            destroy();
            if (player.isOnline() && fallback != null) fallback.accept(player);
            return;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            if (destroyed) {
                task.cancel();
                return;
            }
            tick();
        }, 1L, 1L);
        appear();
    }

    private boolean obstructed(Location eye) {
        World world = anchor.getWorld();
        double[] xs = {-0.9, 0.0, 0.9};
        double[] zs = {-0.5, 0.0, 0.5};
        for (double x : xs) {
            for (double z : zs) {
                Vector3f p = tablePos(x, 0.12, z);
                if (solid(world.getBlockAt(anchor.clone().add(p.x, p.y, p.z)))) return true;
            }
        }
        for (double y : new double[]{-0.4, 0.0, 0.4}) {
            Vector3f p = planePos(0, y, 0.05);
            if (solid(world.getBlockAt(anchor.clone().add(p.x, p.y, p.z)))) return true;
        }
        Vector3f book = planePos(0, 0, 0.05);
        Vector dir = anchor.clone().add(book.x, book.y, book.z).toVector().subtract(eye.toVector());
        double dist = dir.length();
        if (dist < 0.3) return true;
        RayTraceResult hit = world.rayTraceBlocks(eye, dir.normalize(), dist, FluidCollisionMode.NEVER, true);
        return hit != null;
    }

    private static boolean solid(Block block) {
        return !block.isPassable() || block.isLiquid();
    }

    private void build() {
        backdrop = item("book_backdrop");
        table = item("book_table");
        inkwell = item("book_inkwell");
        candle = item("book_candle");
        flame = item("book_flame");
        stand = item("book_stand");
        spine = item("book_spine");
        halfL = item("book_half_l");
        halfR = item("book_half_r");
        leaf = item("book_leaf");
        arrowL = item("book_arrow_l");
        arrowR = item("book_arrow_r");
        seal = item("book_seal");
        for (int i = 0; i < TABS; i++) tabs[i] = item("book_tab_" + i);
        left = textSet();
        right = textSet();
        leafSlots = textSet();
        poseStatic();
        poseBook(0);
        poseButtons(false);
        for (Part p : allParts()) p.flush(0, true);
    }

    private List<Part> allParts() {
        List<Part> parts = new ArrayList<>(List.of(backdrop, table, inkwell, candle, flame, stand, spine, halfL, halfR, leaf, arrowL, arrowR, seal));
        parts.addAll(List.of(tabs));
        for (Slot[] set : new Slot[][]{left, right, leafSlots}) for (Slot s : set) parts.add(s.part);
        return parts;
    }

    private void poseStatic() {
        backdrop.table(0, BACKDROP_Y, BACKDROP_Z, BACKDROP_SCALE);
        table.table(0, 0, 0, 1);
        inkwell.table(INKWELL_POS[0], INKWELL_POS[1], INKWELL_POS[2], INKWELL_SCALE);
        candle.table(CANDLE_POS[0], CANDLE_POS[1], CANDLE_POS[2], CANDLE_SCALE);
        flame.table(CANDLE_POS[0], CANDLE_POS[1], CANDLE_POS[2], CANDLE_SCALE);
        stand.plane(0, 0, 0, 1);
        leaf.plane(0, 0, 0, 1);
        leaf.shown = false;
    }

    /** Book geometry for an openness between 0 (closed) and 1 (open). */
    private void poseBook(double o) {
        openness = o;
        double shift = CLOSED_SHIFT * (1 - o);
        double fz = SPINE_OPEN_FACTOR + (1 - SPINE_OPEN_FACTOR) * (1 - o);
        double dz = (6.35 - 8.0) / 16.0 * (1 - fz);
        spine.plane(shift, 0, dz, new Quaternionf(), 1, 1, fz);
        halfL.plane(shift, 0, 0, 1);
        halfR.plane(shift, 0, 0, ry(-Math.PI * (1 - o)), 1, 1, 1);
    }

    private void poseButtons(boolean open) {
        arrowL.plane(-ARROW_X, BUTTON_Y, 0, ARROW_SCALE);
        arrowR.plane(ARROW_X, BUTTON_Y, 0, ARROW_SCALE);
        seal.plane(0, BUTTON_Y, 0, SEAL_SCALE);
        for (int i = 0; i < TABS; i++) tabs[i].plane(TAB_X, tabY(i), 0, TAB_SCALE);
        boolean any = open && phase != Phase.CLOSING;
        arrowL.shown = any && spread > 0;
        arrowR.shown = any && spread < spreadCount() - 1;
        seal.shown = any;
        for (Part t : tabs) t.shown = any;
        int current = currentTab();
        for (int i = 0; i < TABS; i++) if (i == current) tabs[i].plane(TAB_X + 0.035, tabY(i), 0, TAB_SCALE);
    }

    private int spreadCount() {
        return content.pageCount() / 2;
    }

    private int currentTab() {
        int chapter = content.chapterOf(spread * 2);
        int tab = -1;
        for (int i = 0; i < TAB_FIRST_CHAPTER_LEN; i++) if (BookContent.TAB_FIRST_CHAPTER[i] <= chapter) tab = i;
        return chapter < 0 ? -1 : tab;
    }

    private static final int TAB_FIRST_CHAPTER_LEN = BookContent.TAB_FIRST_CHAPTER.length;

    private void later(int ticks, Runnable action) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!destroyed) action.run();
        }, ticks);
    }

    // ================================================================================================ opening
    private void appear() {
        for (Part p : allParts()) p.flush(8);
        sound(TutorialSounds.BOOK_CANDLE, 0.6f, 1f);
        later(12, () -> {
            sound(TutorialSounds.BOOK_OPEN, 1f, 1f);
            animateBook(0, 1, 0, () -> {
                phase = Phase.READING;
                showSpread(spread, true);
                poseButtons(true);
                for (Part t : tabs) t.flush(6);
                arrowL.flush(6);
                arrowR.flush(6);
                seal.flush(6);
                hintBar();
            });
        });
    }

    /** Turns the cover (and fattens/slims the spine) from one openness to another in 30-degree stages. */
    private void animateBook(double from, double to, int step, Runnable done) {
        int stages = 180 / STAGE_DEG;
        if (step >= stages) {
            done.run();
            return;
        }
        poseBook(from + (to - from) * (step + 1) / stages);
        halfR.flush(STAGE_TICKS);
        halfL.flush(STAGE_TICKS);
        spine.flush(STAGE_TICKS);
        later(STAGE_TICKS, () -> animateBook(from, to, step + 1, done));
    }

    // ================================================================================================ page layout
    /** A laid-out text line: where it goes on the plane and what it says. */
    private record Placed(double x, double y, float scale, Component text, Line line, double width) {}

    private double anchorShift(double lineHeight) {
        return switch (anchorMode) {
            case "top" -> lineHeight / 2;
            case "bottom" -> -lineHeight / 2;
            default -> 0;
        };
    }

    private static Component component(List<Run> runs, int override, boolean underline) {
        TextComponent.Builder b = Component.text();
        for (Run r : runs) {
            b.append(Component.text(r.face().encode(r.text().replace('\u00a0', ' ')))
                    .font(Key.key("core", r.face().font))
                    .color(TextColor.color(override >= 0 ? override : r.rgb()))
                    .decoration(TextDecoration.UNDERLINED, underline)
                    .decoration(TextDecoration.ITALIC, false));
        }
        return b.build();
    }

    private List<Placed> layout(BookPage page, int side) {
        List<Placed> out = new ArrayList<>(SLOTS);
        double regionLeft = side == 0 ? LEFT_TEXT_X : RIGHT_TEXT_X;
        double regionCentre = regionLeft + TEXT_W / 2;
        for (int i = 0; i < SLOTS; i++) out.add(new Placed(0, 0, (float) TEXT_SCALE, Component.empty(), null, 0));
        if (page == null) return out;
        if (page.title() != null) {
            float w = Face.TITLE.width(page.title());
            double fit = Math.min(1.5, LINE_LIMIT_PX / (double) w);
            double scale = TEXT_SCALE * fit;
            double cx = regionLeft + w * PX * scale / 2;
            double cy = TITLE_TOP + anchorShift(BOX_PX * PX * scale);
            out.set(0, new Placed(cx, cy, (float) scale, component(List.of(new Run(page.title(), Face.TITLE, BookText.TITLE)), -1, false), null, w * PX * scale));
        }
        for (int i = 0; i < page.lines().size() && i < BODY_LINES; i++) {
            Line line = page.lines().get(i);
            if (line.blank()) continue;
            double text = line.width() - line.indent();
            double cx = line.centred() ? regionCentre : regionLeft + (line.indent() + text / 2) * BODY_PX;
            double cy = BODY_TOP - (i + 0.5) * LINE_H + anchorShift(BOX_H);
            out.set(1 + i, new Placed(cx, cy, (float) TEXT_SCALE, component(line.runs(), -1, false), line, text * BODY_PX));
        }
        String folio = "– " + page.number() + " –";
        float fw = Face.ITALIC.width(folio);
        if (page.number() > 0 && !(page.lines().isEmpty() && page.title() == null)) {
            out.set(SLOTS - 1, new Placed(regionCentre, FOLIO_Y + anchorShift(BOX_H), (float) TEXT_SCALE,
                    component(List.of(new Run(folio, Face.ITALIC, BookText.MUTED)), -1, false), null, fw * BODY_PX));
        }
        return out;
    }

    private void applyFlat(Slot[] set, List<Placed> placed) {
        for (int i = 0; i < SLOTS; i++) {
            Placed p = placed.get(i);
            Slot s = set[i];
            s.x = p.x();
            s.y = p.y();
            s.z = TEXT_Z;
            s.scale = p.scale();
            s.text(p.text());
            s.part.plane(p.x(), p.y(), TEXT_Z, p.scale());
            s.part.shown = true;
            s.part.flush(0);
        }
    }

    private BookPage page(int index) {
        return index >= 0 && index < content.pageCount() ? content.pages().get(index) : null;
    }

    private void showSpread(int target, boolean first) {
        spread = target;
        leftPlaced = layout(page(2 * target), 0);
        rightPlaced = layout(page(2 * target + 1), 1);
        applyFlat(left, leftPlaced);
        applyFlat(right, rightPlaced);
        buildRegions();
        poseButtons(true);
        if (!first) {
            arrowL.flush(2);
            arrowR.flush(2);
            for (Part t : tabs) t.flush(4);
        }
    }

    // ================================================================================================ page flip
    void flipTo(int target) {
        target = Math.max(0, Math.min(spreadCount() - 1, target));
        if (phase == Phase.FLIPPING) {
            pendingTarget = target;
            return;
        }
        if (phase != Phase.READING || target == spread) return;
        phase = Phase.FLIPPING;
        endHover();
        final int to = target;
        final boolean forward = to > spread;
        List<Placed> newLeft = layout(page(2 * to), 0), newRight = layout(page(2 * to + 1), 1);
        // The leaf carries, on its front, the page that lay on the right and, on its back, the page that will lie on the left.
        final List<Placed> front = forward ? rightPlaced : newRight;
        final List<Placed> back = forward ? newLeft : leftPlaced;
        double phi0 = forward ? 0 : Math.PI;
        leaf.shown = true;
        leaf.plane(0, 0, 0, ry(-phi0), 1, 1, 1);
        leaf.flush(0);
        leafFace(forward, front, back, phi0, 0);
        // the page that is being uncovered gets its new text right away; the leaf hides it until it moves on
        if (forward) applyFlat(right, newRight); else applyFlat(left, newLeft);
        sound(TutorialSounds.BOOK_FLIP, 0.9f, 0.92f + random.nextFloat() * 0.16f);
        int stages = 180 / STAGE_DEG;
        for (int k = 0; k < stages; k++) {
            final int stage = k;
            final boolean secondHalf = k >= stages / 2;
            later(1 + k * STAGE_TICKS + (secondHalf ? 1 : 0), () -> {
                double phi = Math.toRadians(forward ? STAGE_DEG * (stage + 1) : 180 - STAGE_DEG * (stage + 1));
                leaf.plane(0, 0, 0, ry(-phi), 1, 1, 1);
                leaf.flush(STAGE_TICKS);
                leafFace(forward != secondHalf, front, back, phi, STAGE_TICKS);
            });
        }
        // Edge-on (leaf upright): the lines jump to the other face of the leaf without moving.
        later(1 + (stages / 2) * STAGE_TICKS, () -> leafFace(!forward, front, back, Math.PI / 2, 0));
        later(2 + stages * STAGE_TICKS + 1, () -> {
            leaf.shown = false;
            leaf.flush(0);
            for (Slot s : leafSlots) {
                s.text(Component.empty());
                s.part.shown = false;
                s.part.flush(0);
            }
            showSpread(to, false);
            phase = Phase.READING;
            if (pendingTarget >= 0) {
                int next = pendingTarget;
                pendingTarget = -1;
                if (next != spread) flipTo(next);
            }
        });
    }

    /** Poses the leaf's text lines at the leaf angle {@code phi}, showing its front or its back face. */
    private void leafFace(boolean frontFace, List<Placed> front, List<Placed> back, double phi, int ticks) {
        List<Placed> placed = frontFace ? front : back;
        for (int i = 0; i < SLOTS; i++) {
            Placed p = placed.get(i);
            Slot s = leafSlots[i];
            double x = frontFace ? p.x() : -p.x();
            double z = frontFace ? LEAF_TEXT_Z : -LEAF_TEXT_Z;
            Vector3f turned = ry(-phi).transform(new Vector3f((float) x, (float) p.y(), (float) z));
            Quaternionf local = ry(-phi);
            if (!frontFace) local.mul(ry(Math.PI));
            s.text(p.text());
            s.part.pos.set(planePos(turned.x, turned.y, turned.z));
            s.part.rot.set(planeRot(local));
            s.part.scale.set(p.scale());
            s.part.shown = true;
            s.part.flush(ticks);
        }
    }

    // ================================================================================================ regions and hover
    private enum Kind { LINE, ARROW_L, ARROW_R, SEAL, TAB }

    private record Region(Kind kind, double x0, double x1, double y0, double y1, int index, BookText.Action action, Slot slot, Placed placed, String label) {
        boolean contains(double x, double y) {
            return x >= x0 && x <= x1 && y >= y0 && y <= y1;
        }
    }

    private void buildRegions() {
        List<Region> list = new ArrayList<>();
        for (int side = 0; side < 2; side++) {
            List<Placed> placed = side == 0 ? leftPlaced : rightPlaced;
            Slot[] set = side == 0 ? left : right;
            for (int i = 0; i < placed.size(); i++) {
                Placed p = placed.get(i);
                if (p.line() == null || p.line().action() == null) continue;
                String label = switch (p.line().action()) {
                    case BookText.Page pg -> "Przejdź do strony " + (pg.page() + 1);
                    case BookText.Command c -> "Kliknij, aby użyć " + c.command();
                };
                list.add(new Region(Kind.LINE, p.x() - p.width() / 2 - 0.015, p.x() + p.width() / 2 + 0.015,
                        p.y() - LINE_H * 0.55 - anchorShift(BOX_H), p.y() + LINE_H * 0.55 - anchorShift(BOX_H), i, p.line().action(), set[i], p, label));
            }
        }
        if (spread > 0) list.add(new Region(Kind.ARROW_L, -ARROW_X - 0.14, -ARROW_X + 0.14, BUTTON_Y - 0.085, BUTTON_Y + 0.085, 0, null, null, null, "Poprzednia strona"));
        if (spread < spreadCount() - 1) list.add(new Region(Kind.ARROW_R, ARROW_X - 0.14, ARROW_X + 0.14, BUTTON_Y - 0.085, BUTTON_Y + 0.085, 0, null, null, null, "Następna strona"));
        list.add(new Region(Kind.SEAL, -0.09, 0.09, BUTTON_Y - 0.09, BUTTON_Y + 0.09, 0, null, null, null, "Zamknij księgę"));
        for (int i = 0; i < TABS; i++) {
            list.add(new Region(Kind.TAB, PAGE_W - 0.03, PAGE_W + 0.26, tabY(i) - TAB_HALF_H, tabY(i) + TAB_HALF_H, i, null, null, null,
                    "Zakładka: " + BookContent.TAB_NAMES.get(i)));
        }
        regions = list;
        hover = null;
    }

    /** Where the player's crosshair meets the page plane, in plane coordinates; null when it does not. */
    private double[] aim() {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        Quaternionf q = planeRot(new Quaternionf());
        Vector3f ex = q.transform(new Vector3f(1, 0, 0));
        Vector3f ey = q.transform(new Vector3f(0, 1, 0));
        Vector3f ez = q.transform(new Vector3f(0, 0, 1));
        Vector3f o = planePos(0, 0, 0);
        double ox = anchor.getX() + o.x, oy = anchor.getY() + o.y, oz = anchor.getZ() + o.z;
        double denom = dir.getX() * ez.x + dir.getY() * ez.y + dir.getZ() * ez.z;
        if (denom > -1e-3) return null;
        double t = ((ox - eye.getX()) * ez.x + (oy - eye.getY()) * ez.y + (oz - eye.getZ()) * ez.z) / denom;
        if (t < 0 || t > 4) return null;
        double rx = eye.getX() + dir.getX() * t - ox, dy = eye.getY() + dir.getY() * t - oy, rz = eye.getZ() + dir.getZ() * t - oz;
        return new double[]{rx * ex.x + dy * ex.y + rz * ex.z, rx * ey.x + dy * ey.y + rz * ey.z};
    }

    private void updateHover() {
        Region now = null;
        double[] at = phase == Phase.READING ? aim() : null;
        if (at != null) for (Region r : regions) if (r.contains(at[0], at[1])) {
            now = r;
            break;
        }
        if (now == hover) return;
        endHover();
        hover = now;
        if (now == null) return;
        sound(TutorialSounds.BOOK_HOVER, 0.5f, 1f + random.nextFloat() * 0.1f);
        switch (now.kind()) {
            case LINE -> {
                now.slot().text(component(now.placed().line().runs(), BookText.LINK_HOT, true));
                now.slot().part.flush(0);
            }
            case ARROW_L -> grow(arrowL, -ARROW_X, ARROW_SCALE * 1.18);
            case ARROW_R -> grow(arrowR, ARROW_X, ARROW_SCALE * 1.18);
            case SEAL -> grow(seal, 0, SEAL_SCALE * 1.18);
            case TAB -> tabs[now.index()].plane(TAB_X + 0.07, tabY(now.index()), 0, TAB_SCALE).flush(2);
        }
        bar("&6" + now.label());
    }

    private void grow(Part part, double x, double scale) {
        part.plane(x, BUTTON_Y, 0, scale).flush(2);
    }

    private void endHover() {
        Region was = hover;
        hover = null;
        if (was == null) return;
        switch (was.kind()) {
            case LINE -> {
                was.slot().text(was.placed().text());
                was.slot().part.flush(0);
            }
            case ARROW_L -> grow(arrowL, -ARROW_X, ARROW_SCALE);
            case ARROW_R -> grow(arrowR, ARROW_X, ARROW_SCALE);
            case SEAL -> grow(seal, 0, SEAL_SCALE);
            case TAB -> {
                boolean current = currentTab() == was.index();
                tabs[was.index()].plane(TAB_X + (current ? 0.035 : 0), tabY(was.index()), 0, TAB_SCALE).flush(2);
            }
        }
    }

    // ================================================================================================ input
    void scroll(int direction) {
        if (destroyed || direction == 0) return;
        int target = (pendingTarget >= 0 ? pendingTarget : spread) + (direction > 0 ? 1 : -1);
        if (target < 0 || target >= spreadCount()) return;
        flipTo(target);
    }

    void click() {
        if (destroyed || tick - lastClick < 4) return;
        lastClick = tick;
        if (phase != Phase.READING || hover == null) return;
        Region r = hover;
        sound(TutorialSounds.BOOK_CLICK, 0.9f, 1f);
        switch (r.kind()) {
            case ARROW_L -> flipTo(spread - 1);
            case ARROW_R -> flipTo(spread + 1);
            case SEAL -> close(null);
            case TAB -> flipTo(content.chapterPage(BookContent.TAB_FIRST_CHAPTER[r.index()]) / 2);
            case LINE -> {
                if (r.action() instanceof BookText.Page pg) flipTo(pg.page() / 2);
                else if (r.action() instanceof BookText.Command cmd) {
                    String command = cmd.command().startsWith("/") ? cmd.command().substring(1) : cmd.command();
                    close(() -> player.performCommand(command));
                }
            }
        }
    }

    // ================================================================================================ ticking
    private void tick() {
        tick++;
        if (!player.isOnline() || player.isDead() || seat == null || !seat.isValid() || player.getVehicle() != seat
                || player.getWorld() != anchor.getWorld()) {
            destroy();
            return;
        }
        if (tick % 3 == 0) flicker();
        if (tick % 5 == 0) {
            Vector3f f = tablePos(CANDLE_POS[0], CANDLE_POS[1] + 0.56, CANDLE_POS[2]);
            player.spawnParticle(Particle.SMALL_FLAME, anchor.getX() + f.x, anchor.getY() + f.y, anchor.getZ() + f.z, 1, 0.01, 0.01, 0.01, 0.0);
        }
        if (tick % 90 == 0 && random.nextInt(3) == 0) sound(TutorialSounds.BOOK_CANDLE, 0.5f, 1f);
        if (phase == Phase.READING) updateHover();
        if (phase == Phase.READING && tick % 40 == 0 && hover == null) hintBar();
    }

    private void flicker() {
        if (flame == null || !flame.display.isValid()) return;
        double sx = CANDLE_SCALE * (1 + (random.nextDouble() - 0.5) * 0.18);
        double sy = CANDLE_SCALE * (1 + (random.nextDouble() - 0.4) * 0.30);
        flame.table(CANDLE_POS[0], CANDLE_POS[1], CANDLE_POS[2], CANDLE_SCALE);
        flame.scale.set((float) sx, (float) sy, (float) sx);
        flame.flush(3);
    }

    private void hintBar() {
        bar("&7Kółko myszy: kartkuj  •  Kliknięcie: wybierz  •  Shift: zamknij");
    }

    /**
     * The book's hints go through the Core actionbar compositor as one named notice, like every other source, so the
     * pack places them in their own lane instead of being overwritten each tick by the location bar.
     */
    private static final String BAR_SOURCE = "book-reader";

    private void bar(String legacy) {
        pl.lokos.core.manager.ActionBarBridge.send(player, legacy, BAR_SOURCE);
    }

    private void sound(String event, float volume, float pitch) {
        TutorialSounds.play(player, event, volume, pitch, true);
    }

    // ================================================================================================ closing
    /** Closes the book with the closing animation; {@code after} runs once the reader is back on their feet. */
    void close(Runnable after) {
        if (destroyed || phase == Phase.CLOSING) return;
        if (phase == Phase.OPENING || phase == Phase.FLIPPING) {
            later(4, () -> close(after));
            return;
        }
        phase = Phase.CLOSING;
        afterClose = after;
        endHover();
        for (Slot[] set : new Slot[][]{left, right, leafSlots}) {
            for (Slot s : set) {
                s.text(Component.empty());
                s.part.shown = false;
                s.part.flush(0);
            }
        }
        for (Part p : new Part[]{leaf, arrowL, arrowR, seal}) {
            p.shown = false;
            p.flush(4);
        }
        for (Part t : tabs) {
            t.shown = false;
            t.flush(4);
        }
        sound(TutorialSounds.BOOK_CLOSE, 1f, 1f);
        animateBook(1, 0, 0, () -> {
            for (Part p : new Part[]{backdrop, table, inkwell, candle, flame, stand, spine, halfL, halfR}) {
                p.shown = false;
                p.flush(6);
            }
            later(8, this::destroy);
        });
    }

    /** Removes everything immediately (also used on quit, death, teleport and plugin disable). */
    void destroy() {
        if (destroyed) return;
        destroyed = true;
        phase = Phase.DEAD;
        for (Display d : displays) if (d.isValid()) d.remove();
        displays.clear();
        Runnable after = afterClose;
        if (seat != null) {
            if (seat.isValid()) {
                seat.removePassenger(player);
                seat.remove();
            }
            seat = null;
        }
        if (player.isOnline() && !player.isDead() && origin != null && origin.getWorld() == player.getWorld()) {
            Location back = origin.clone();
            back.setYaw(player.getLocation().getYaw());
            back.setPitch(player.getLocation().getPitch());
            player.teleport(back);
        }
        if (player.isOnline()) pl.lokos.core.manager.ActionBarBridge.clear(player, BAR_SOURCE);
        onEnd.run();
        if (after != null && player.isOnline()) Bukkit.getScheduler().runTask(plugin, after);
    }
}
