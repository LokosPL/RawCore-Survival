package pl.lokos.core.diagnostics;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class AntiXrayConfiguratorTest {
    private static final String PAPER="""
            _version: 31
            anticheat:
              anti-xray:
                enabled: false
                engine-mode: 1
                hidden-blocks:
                - copper_ore
                - diamond_ore
                lava-obscures: false
                max-block-height: 64
              obfuscation:
                items:
                  all-models: {}
            chunks:
              auto-save-interval: default
            """;
    @Test void switchesOnAndKeepsEveryOtherLine(){
        String out=AntiXrayConfigurator.patch(PAPER,AntiXrayConfigurator.values(AntiXrayConfigurator.Kind.OVERWORLD));
        assertTrue(out.contains("    enabled: true\n"));assertTrue(out.contains("    engine-mode: 2\n"));
        assertTrue(out.contains("    - diamond_ore\n"),"Paper's own ore list stays");
        assertTrue(out.contains("  obfuscation:\n"));assertTrue(out.contains("chunks:\n  auto-save-interval: default\n"));
        assertEquals(out,AntiXrayConfigurator.patch(out,AntiXrayConfigurator.values(AntiXrayConfigurator.Kind.OVERWORLD)),"Second start changes nothing");
        var parsed=AntiXrayCheck.parse(out);assertTrue(parsed.enabled());assertEquals(2,parsed.engineMode());
    }
    @Test void netherListsReplaceBlockListsAndEndIsOff(){
        String nether=AntiXrayConfigurator.patch(PAPER,AntiXrayConfigurator.values(AntiXrayConfigurator.Kind.NETHER));
        assertTrue(nether.contains("    hidden-blocks: [ancient_debris, nether_gold_ore, nether_quartz_ore]\n    lava-obscures: false\n"),nether);
        assertFalse(nether.contains("- copper_ore"));
        assertTrue(nether.contains("    replacement-blocks: [basalt, blackstone, gravel, netherrack, soul_sand, soul_soil]"));
        String end=AntiXrayConfigurator.patch("_version: 31\n",AntiXrayConfigurator.values(AntiXrayConfigurator.Kind.END));
        assertEquals("_version: 31\nanticheat:\n  anti-xray:\n    enabled: false\n",end);
        assertEquals(AntiXrayConfigurator.Kind.NETHER,AntiXrayConfigurator.kind("otchlan_nether"));
        assertEquals(AntiXrayConfigurator.Kind.END,AntiXrayConfigurator.kind("the_end"));
        assertEquals(AntiXrayConfigurator.Kind.OVERWORLD,AntiXrayConfigurator.kind("overworld"));
    }
    @Test void appliesToDefaultsAndExistingWorldFilesWithABackup()throws Exception{
        Path root=Files.createTempDirectory("srv"),level=root.resolve("world");
        Files.createDirectories(root.resolve("config"));Files.writeString(root.resolve("config/paper-world-defaults.yml"),PAPER);
        Path nether=Files.createDirectories(level.resolve("dimensions/minecraft/otchlan_nether"));Files.writeString(nether.resolve("paper-world.yml"),"_version: 31\n");
        Path auth=Files.createDirectories(level.resolve("dimensions/core/auth_void"));Files.writeString(auth.resolve("paper-world.yml"),"_version: 31\n");
        String report=AntiXrayConfigurator.apply(root,level,java.util.logging.Logger.getLogger("t"));
        assertTrue(report.contains("paper-world-defaults.yml"));assertTrue(report.contains("minecraft/otchlan_nether"));
        assertEquals(PAPER,Files.readString(root.resolve("config/paper-world-defaults.yml.core-backup")));
        assertTrue(Files.readString(nether.resolve("paper-world.yml")).contains("ancient_debris"));
        assertEquals("_version: 31\n",Files.readString(auth.resolve("paper-world.yml")),"Auth void untouched");
        assertTrue(AntiXrayConfigurator.apply(root,level,java.util.logging.Logger.getLogger("t")).contains("już włączone"));
    }
}
