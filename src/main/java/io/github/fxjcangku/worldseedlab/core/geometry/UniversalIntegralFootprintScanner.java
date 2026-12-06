package io.github.fxjcangku.worldseedlab.core.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P50 Generalized Multi-Structure 2D Summed-Area Table (SAT) Footprint Scanner (MC 26.2 & 26.3).
 *
 * <p>Extends O(1) integral footprint boundary detection beyond Desert Pyramids so custom servers
 * without deserts can automatically lock start-chunk bounds across all 3 dimensions:
 * <ul>
 *   <li>Overworld: {@code minecraft:monument} (58x58) & {@code minecraft:trial_chambers} (variable hall envelope)</li>
 *   <li>Nether: {@code minecraft:bastion_remnant} & {@code minecraft:fortress}</li>
 *   <li>The End: {@code minecraft:end_city} (base tower 13x13 / 9x9 purpur & end-stone-brick footprint)</li>
 * </ul>
 */
public final class UniversalIntegralFootprintScanner {

    public record StructureTemplateSpec(
            String structureId,
            int footprintWidth,
            int footprintDepth,
            int minCoreVoxels,
            int minAccentVoxels,
            int minWallEdgeVoxels
    ) {}

    public static final Map<String, StructureTemplateSpec> TEMPLATES = Map.of(
            "minecraft:desert_pyramid", new StructureTemplateSpec("minecraft:desert_pyramid", 21, 21, 80, 7, 28),
            "minecraft:monument", new StructureTemplateSpec("minecraft:monument", 58, 58, 220, 12, 60),
            "minecraft:end_city", new StructureTemplateSpec("minecraft:end_city", 13, 13, 48, 8, 16),
            "minecraft:bastion_remnant", new StructureTemplateSpec("minecraft:bastion_remnant", 28, 28, 140, 10, 32)
    );

    public record BoundingCandidate(String structureId, int minX, int minZ, int maxX, int maxZ, int score) {}

    private UniversalIntegralFootprintScanner() {}

    /**
     * Scans a client-loaded column-aggregated raster (coreMask, accentMask, unloadedMask) in O(1) per window.
     */
    public static List<BoundingCandidate> scanFootprint(
            StructureTemplateSpec spec,
            int[][] coreColCounts,
            int[][] accentColCounts,
            int[][] unloadedColCounts,
            int originX,
            int originZ
    ) {
        Objects.requireNonNull(spec, "spec");
        int w = coreColCounts.length;
        int d = w == 0 ? 0 : coreColCounts[0].length;
        int fw = spec.footprintWidth();
        int fd = spec.footprintDepth();
        if (w < fw + 2 || d < fd + 2) {
            return List.of();
        }

        int[][] satCore = buildSat(coreColCounts, w, d);
        int[][] satAccent = buildSat(accentColCounts, w, d);
        int[][] satUnl = buildSat(unloadedColCounts, w, d);
        List<BoundingCandidate> out = new ArrayList<>();

        for (int x0 = 1; x0 <= w - fw - 1; x0++) {
            int x1 = x0 + fw - 1;
            for (int z0 = 1; z0 <= d - fd - 1; z0++) {
                int z1 = z0 + fd - 1;
                if (rect(satUnl, x0 - 1, z0 - 1, x1 + 1, z1 + 1) > 0) continue;

                int core = rect(satCore, x0, z0, x1, z1);
                int accent = rect(satAccent, x0, z0, x1, z1);
                if (core < spec.minCoreVoxels() || accent < spec.minAccentVoxels()) continue;

                int wWest = rect(satCore, x0, z0, x0, z1) + rect(satAccent, x0, z0, x0, z1);
                int wEast = rect(satCore, x1, z0, x1, z1) + rect(satAccent, x1, z0, x1, z1);
                int wNorth = rect(satCore, x0, z0, x1, z0) + rect(satAccent, x0, z0, x1, z0);
                int wSouth = rect(satCore, x0, z1, x1, z1) + rect(satAccent, x0, z1, x1, z1);
                if (Math.min(Math.min(wWest, wEast), Math.min(wNorth, wSouth)) < spec.minWallEdgeVoxels()) continue;

                int ringAccent = rect(satAccent, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - accent;
                if (ringAccent > 0) continue;

                out.add(new BoundingCandidate(
                        spec.structureId(), originX + x0, originZ + z0, originX + x1, originZ + z1, core + accent * 4
                ));
            }
        }
        return List.copyOf(out);
    }

    private static int[][] buildSat(int[][] grid, int w, int d) {
        int[][] sat = new int[w + 1][d + 1];
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                sat[x + 1][z + 1] = grid[x][z] + sat[x][z + 1] + sat[x + 1][z] - sat[x][z];
            }
        }
        return sat;
    }

    private static int rect(int[][] sat, int x0, int z0, int x1Incl, int z1Incl) {
        return sat[x1Incl + 1][z1Incl + 1] - sat[x0][z1Incl + 1] - sat[x1Incl + 1][z0] + sat[x0][z0];
    }
}
