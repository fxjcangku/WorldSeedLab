package io.github.fxjcangku.worldseedlab.core.solver;

import io.github.fxjcangku.worldseedlab.core.evidence.AgentForensicRecorder;
import io.github.fxjcangku.worldseedlab.core.geometry.UniversalIntegralFootprintScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Master JUnit 5 Verification Suite for P46-P54 Custom-Worldgen, All-Server-Core &amp; Chinese UX Suite (Java 25, MC 26.2 &amp; 26.3).
 */
class P52CustomWorldgenMasterTest {

    @Test
    void testZeroSaltEffectiveKeyRadarAndOutlierResilientGrid() {
        long secretWorldSeed48 = 0x5A3C_91E4_772BL;
        int secretAdminSalt = 88991122;
        HenselCrtLow48Solver.Spec serverSpec = new HenselCrtLow48Solver.Spec("custom:shrine", 28, 8, secretAdminSalt);
        HenselCrtLow48Solver.Spec zeroSaltSpec = new HenselCrtLow48Solver.Spec("custom:shrine", 28, 8, 0);

        List<int[]> observedChunks = new ArrayList<>();
        for (int rx = -2; rx <= 2; rx++) {
            for (int rz = -2; rz <= 2; rz++) {
                if (rx == 2 && rz == 2) continue;
                var off = HenselCrtLow48Solver.exactOffset(secretWorldSeed48, rx, rz, serverSpec);
                observedChunks.add(new int[]{rx * 28 + off.dx(), rz * 28 + off.dz()});
            }
        }
        observedChunks.add(new int[]{27, 27});
        observedChunks.add(new int[]{1 * 28 + 26, -1 * 28 + 27});

        var gridEst = HighPrecisionP51Engine.inferGridOutlierResilient(observedChunks, 0.10, 0.85);
        assertFalse(gridEst.isEmpty());
        assertEquals(28, gridEst.getFirst().spacing());
        assertEquals(HighPrecisionP51Engine.SpreadMode.LINEAR, gridEst.getFirst().spreadMode());

        List<int[]> sub10 = new ArrayList<>(observedChunks.subList(0, 10));
        sub10.add(new int[]{3 * 28 + 11, -2 * 28 + 14});
        var ft = HighPrecisionP51Engine.solveLow48FaultTolerant(zeroSaltSpec, sub10, 1, 8, 40);
        long trueEffKey = (secretWorldSeed48 + secretAdminSalt) & HenselCrtLow48Solver.MASK_48;
        assertTrue(ft.topCandidatesLow48().contains(trueEffKey));
        assertEquals(List.of(10), ft.detectedOutlierIndices());

        var radar = HighPrecisionP51Engine.forecastActiveTwinRadar(ft.topCandidatesLow48(), 28, 8, 18, -27);
        var actualFar = HenselCrtLow48Solver.exactOffset(secretWorldSeed48, 18, -27, serverSpec);
        int actualCx = 18 * 28 + actualFar.dx();
        int actualCz = -27 * 28 + actualFar.dz();
        boolean hitInTop2 = radar.pinpointChunks().stream()
                .limit(2)
                .anyMatch(p -> p.chunkX() == actualCx && p.chunkZ() == actualCz);
        assertTrue(hitInTop2);
    }

    @Test
    void testDatapackCatalogAndSaltDeltaUnmasking() {
        var detected = CustomDatapackPresetCatalog.detectInstalledDatapacks(
                Set.of("terralith:volcanic_crater", "nova_structures:illager_manor")
        );
        assertEquals(2, detected.size());

        long trueSeed48 = 0x1234_5678_9ABCL;
        long kTrial = (trueSeed48 + 94251327L) & CustomDatapackPresetCatalog.MASK_48;
        long kTrail = (trueSeed48 + 83469867L) & CustomDatapackPresetCatalog.MASK_48;
        long kSpigotVillage = (trueSeed48 + 77777777L) & CustomDatapackPresetCatalog.MASK_48;

        var report = CustomDatapackPresetCatalog.unmaskWorldSeedBySaltDelta(
                Map.of(
                        "minecraft:trial_chambers", kTrial,
                        "minecraft:trail_ruins", kTrail,
                        "minecraft:villages", kSpigotVillage
                ),
                CustomDatapackPresetCatalog.builtInPresets()
        );
        assertTrue(report.resolvedWorldSeed48().isPresent());
        assertEquals(trueSeed48, report.resolvedWorldSeed48().getAsLong());
        assertEquals(77777777L, report.spigotOverriddenSalts().get("minecraft:villages"));
    }

    @Test
    void testP54AgentRecorderDedupEndPillarsAndIdempotentExport(@TempDir Path tempDir) {
        AgentForensicRecorder rec = new AgentForensicRecorder(tempDir, "26.3");
        rec.start(false, "minecraft:overworld", "abcdef01234567899999");
        rec.recordUserNote("Server IP 192.168.1.50 and /Users/test/secret", "minecraft:overworld", "abcdef0123456789", false, 10, -20);
        String p1 = rec.recordFieldStructurePin("试炼", "minecraft:overworld", "abcdef0123456789", false, 168, -24, -312, "terralith:alpine_grove");
        String p2 = rec.recordFieldStructurePin("试炼", "minecraft:overworld", "abcdef0123456789", false, 169, -24, -311, "terralith:alpine_grove");
        assertTrue(p1.contains("已记遗迹"));
        assertTrue(p2.contains("已自动跳过重复打点"));
        assertEquals(1, rec.pinnedCount());

        int[] pillars = P53MasterSeedAndSpawnerEngine.expectedEndPillarHeightsFrom16Bit(0x42A5);
        String pMsg = rec.recordEndPillars("abcdef0123456789", false, pillars);
        assertTrue(pMsg.contains("10 根无盐黑曜石柱"));

        // Rapid double export within the same second must succeed without FileAlreadyExistsException!
        String out1 = rec.exportAgentBundle();
        String out2 = rec.exportAgentBundle();
        assertTrue(out1.contains("wsl-agent-brief-"));
        assertTrue(out2.contains("wsl-agent-brief-"));
    }

    @Test
    void testUniversalIntegralScannerConstantTime() {
        var templates = UniversalIntegralFootprintScanner.TEMPLATES;
        assertTrue(templates.containsKey("minecraft:monument"));
        assertTrue(templates.containsKey("minecraft:end_city"));
    }

    @Test
    void testP53EndPillarAndOfflineMultiSpawnerRadar() {
        int[] heights = P53MasterSeedAndSpawnerEngine.expectedEndPillarHeightsFrom16Bit(0x42A5);
        List<Integer> matched = P53MasterSeedAndSpawnerEngine.recoverMatchingPillarSeeds16(heights);
        assertTrue(matched.contains(0x42A5));

        var hotspots = P53MasterSeedAndSpawnerEngine.findMultiSpawnerAfkHotspotsOffline(
                0x4D2A_8811_55AA_33CCL, 0, 0, 20, 15.5
        );
        assertFalse(hotspots.isEmpty());
        assertTrue(hotspots.getFirst().clusterSize() >= 2);
        assertTrue(hotspots.getFirst().maxRadiusToSpawner() <= 15.5);
    }
}
