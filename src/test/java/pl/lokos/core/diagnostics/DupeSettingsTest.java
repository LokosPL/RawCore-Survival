package pl.lokos.core.diagnostics;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class DupeSettingsTest {
    private static final String YAML="""
            # Paper
            proxies:
              velocity:
                secret: abc
            unsupported-settings:
              allow-headless-pistons: false
              # rails and TNT
              allow-piston-duplication: true
              allow-unsafe-end-portal-teleportation: true # sand
              compression-format: ZLIB
            other:
              allow-piston-duplication: true
            """;
    @Test void onlyTheOpenSwitchesAreTurnedOff(){
        var off=new ArrayList<String>();String after=DupeSettings.patch(YAML,off);
        assertEquals(java.util.List.of("allow-piston-duplication","allow-unsafe-end-portal-teleportation"),off);
        assertEquals(YAML.replaceFirst("  allow-piston-duplication: true","  allow-piston-duplication: false")
                .replace("  allow-unsafe-end-portal-teleportation: true # sand","  allow-unsafe-end-portal-teleportation: false"),after);
        var again=new ArrayList<String>();assertEquals(after,DupeSettings.patch(after,again));assertTrue(again.isEmpty());
    }
    @Test void theFileKeepsACopyAndASafeOneIsLeftAlone(@TempDir Path root)throws Exception{
        assertFalse(DupeSettings.apply(root).startsWith("!"));
        Path file=Files.createDirectories(root.resolve("config")).resolve("paper-global.yml");Files.writeString(file,YAML);
        assertTrue(DupeSettings.apply(root).startsWith("!"));
        assertEquals(YAML,Files.readString(file.resolveSibling("paper-global.yml.core-backup")));
        String safe=Files.readString(file);assertFalse(DupeSettings.apply(root).startsWith("!"));assertEquals(safe,Files.readString(file));
        assertTrue(safe.contains("secret: abc"));
    }
}
