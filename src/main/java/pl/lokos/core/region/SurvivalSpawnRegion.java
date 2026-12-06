package pl.lokos.core.region;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import pl.lokos.core.config.RegionsFile;

/** Reconciles the fixed Survival spawn during SQL startup, including after edition resets. */
public final class SurvivalSpawnRegion {
    public static final int EDGE = 110;
    public static final int TERRAIN_BUFFER = 50;
    private static final String NAME = "spawn";

    private SurvivalSpawnRegion() {}

    public static RegionsFile reconcile(RegionsFile file, UUID world, Region.Spawn worldSpawn) {
        RegionIndex index = new RegionIndex(file.regions());
        Region previous = index.byName(NAME);
        Region legacy = index.byName("spawn_ochrona");
        if (previous == null || legacy == null || !NAME.equals(legacy.parent())
                || !previous.encloses(legacy) || !legacy.encloses(previous)) legacy = null;

        var flags = new EnumMap<RegionFlag, Boolean>(RegionFlag.class);
        if (previous != null) flags.putAll(previous.flags());
        if (legacy != null) flags.putAll(legacy.flags());
        for (RegionFlag flag : List.of(RegionFlag.BUILD, RegionFlag.BREAK, RegionFlag.PVP, RegionFlag.DAMAGE))
            flags.put(flag, false);
        flags.putIfAbsent(RegionFlag.CUSHIONS, true);

        Region.Spawn kept = previous != null && previous.world().equals(world) ? previous.spawn() : null;
        if (kept == null || kept.x() < -EDGE || kept.x() >= EDGE + 1 || kept.z() < -EDGE || kept.z() >= EDGE + 1)
            kept = worldSpawn;
        Region spawn = new Region(NAME, world, -EDGE, EDGE, -EDGE, EDGE, null,
                previous == null ? null : previous.entryRank(), flags, kept);

        List<Region> updated = new ArrayList<>();
        for (Region region : file.regions()) {
            if (region.equals(legacy)) continue;
            if (NAME.equals(region.name())) {
                updated.add(spawn);
                continue;
            }
            if (descendsFromSpawn(region, index)) {
                String parent = legacy != null && legacy.name().equals(region.parent()) ? NAME : region.parent();
                if (NAME.equals(parent) && (region.minX() < -EDGE || region.maxX() > EDGE
                        || region.minZ() < -EDGE || region.maxZ() > EDGE)) parent = null;
                region = new Region(region.name(), world, region.minX(), region.maxX(), region.minZ(), region.maxZ(),
                        parent, region.entryRank(), region.flags(), region.spawn());
            }
            updated.add(region);
        }
        if (previous == null) updated.add(spawn);
        var settings = file.settings().withSpawnProtectionOutside(TERRAIN_BUFFER);
        if (NAME.equals(file.mainSpawn()) && updated.equals(file.regions()) && settings == file.settings()) return file;
        return RegionsFile.from(updated, NAME, settings);
    }

    private static boolean descendsFromSpawn(Region region, RegionIndex index) {
        for (String parent = region.parent(); parent != null; parent = index.byName(parent).parent()) {
            if (NAME.equals(parent)) return true;
        }
        return false;
    }
}
