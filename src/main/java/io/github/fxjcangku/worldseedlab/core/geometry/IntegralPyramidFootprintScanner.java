package io.github.fxjcangku.worldseedlab.core.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P46 Multi-Channel 2D Summed-Area Table (SAT) O(1) Desert Pyramid Footprint Scanner
 * with Sand-Burial-Tolerant Upper-Canopy Air Ring Check and Porch Twin-Tower Orientation Tightener.
 */
public final class IntegralPyramidFootprintScanner {

    public static final byte AIR = 0;
    public static final byte SANDSTONE = 1;
    public static final byte CARVED_OR_CUT = 2;
    public static final byte ORANGE_TERRACOTTA = 3;
    public static final byte BLUE_TERRACOTTA = 4;
    public static final byte OTHER = 5;
    public static final byte OUT_OF_LOADED_CLIENT_CHUNK = 6;

    public static final int PYRAMID_SIZE = 21;

    private final int width;
    private final int depth;
    private final int height;
    private final int originX;
    private final int originZ;

    private final int[][] satSandstone;
    private final int[][] satCarved;
    private final int[][] satOrange;
    private final int[][] satBlue;
    private final int[][] satUnloaded;
    private final int[][] satUpperAir;
    private final int[][] satMasonry;

    public enum Rotation {
        NONE,
        CLOCKWISE_90,
        CLOCKWISE_180,
        COUNTERCLOCKWISE_90
    }

    public record WindowMatch(
            int minX,
            int minZ,
            int maxX,
            int maxZ,
            List<Rotation> compatibleRotations
    ) {
        public WindowMatch {
            compatibleRotations = List.copyOf(compatibleRotations);
        }
    }

    public IntegralPyramidFootprintScanner(
            byte[] voxels,
            int width,
            int depth,
            int height,
            int originX,
            int originZ
    ) {
        Objects.requireNonNull(voxels, "voxels");
        if (width < 23 || depth < 23 || height < 12 || voxels.length != width * depth * height) {
            throw new IllegalArgumentException("Invalid voxel raster dimensions");
        }
        this.width = width;
        this.depth = depth;
        this.height = height;
        this.originX = originX;
        this.originZ = originZ;

        this.satSandstone = new int[width + 1][depth + 1];
        this.satCarved = new int[width + 1][depth + 1];
        this.satOrange = new int[width + 1][depth + 1];
        this.satBlue = new int[width + 1][depth + 1];
        this.satUnloaded = new int[width + 1][depth + 1];
        this.satUpperAir = new int[width + 1][depth + 1];
        this.satMasonry = new int[width + 1][depth + 1];

        int midH = height / 2;
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                int cSand = 0, cCarv = 0, cOrg = 0, cBlu = 0, cUnl = 0, cUpAir = 0;
                int baseIdx = (x * depth + z) * height;
                for (int y = 0; y < height; y++) {
                    byte v = voxels[baseIdx + y];
                    switch (v) {
                        case SANDSTONE -> cSand++;
                        case CARVED_OR_CUT -> cCarv++;
                        case ORANGE_TERRACOTTA -> cOrg++;
                        case BLUE_TERRACOTTA -> cBlu++;
                        case OUT_OF_LOADED_CLIENT_CHUNK -> cUnl++;
                        case AIR -> {
                            if (y >= midH) cUpAir++;
                        }
                        default -> {}
                    }
                }
                int cMas = cSand + cCarv + cOrg + cBlu;
                addToSat(satSandstone, x, z, cSand);
                addToSat(satCarved, x, z, cCarv);
                addToSat(satOrange, x, z, cOrg);
                addToSat(satBlue, x, z, cBlu);
                addToSat(satUnloaded, x, z, cUnl);
                addToSat(satUpperAir, x, z, cUpAir);
                addToSat(satMasonry, x, z, cMas);
            }
        }
    }

    private static void addToSat(int[][] sat, int x, int z, int val) {
        sat[x + 1][z + 1] = val + sat[x][z + 1] + sat[x + 1][z] - sat[x][z];
    }

    private static int query(int[][] sat, int x0, int z0, int x1Incl, int z1Incl) {
        return sat[x1Incl + 1][z1Incl + 1] - sat[x0][z1Incl + 1] - sat[x1Incl + 1][z0] + sat[x0][z0];
    }

    public List<WindowMatch> scan21x21Windows() {
        List<WindowMatch> matches = new ArrayList<>();
        int ringUpperCells = (23 * 23 - 21 * 21) * (height - (height / 2));
        int minUpperAir = (int) (0.75 * ringUpperCells);

        for (int x0 = 1; x0 <= width - PYRAMID_SIZE - 1; x0++) {
            int x1 = x0 + PYRAMID_SIZE - 1;
            for (int z0 = 1; z0 <= depth - PYRAMID_SIZE - 1; z0++) {
                int z1 = z0 + PYRAMID_SIZE - 1;

                if (query(satUnloaded, x0 - 1, z0 - 1, x1 + 1, z1 + 1) > 0) continue;

                int orange = query(satOrange, x0, z0, x1, z1);
                int blue = query(satBlue, x0, z0, x1, z1);
                int carved = query(satCarved, x0, z0, x1, z1);
                int sandstone = query(satSandstone, x0, z0, x1, z1);
                if (blue < 1 || orange < 6 || carved < 4 || sandstone < 80) continue;

                int wallW = query(satMasonry, x0, z0, x0, z1);
                int wallE = query(satMasonry, x1, z0, x1, z1);
                int wallN = query(satMasonry, x0, z0, x1, z0);
                int wallS = query(satMasonry, x0, z1, x1, z1);
                if (Math.min(Math.min(wallW, wallE), Math.min(wallN, wallS)) < 30) continue;

                int ringOrnament = (query(satOrange, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - orange)
                        + (query(satBlue, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - blue)
                        + (query(satCarved, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - carved);
                if (ringOrnament > 0) continue;

                int ringUpperAir = query(satUpperAir, x0 - 1, z0 - 1, x1 + 1, z1 + 1)
                        - query(satUpperAir, x0, z0, x1, z1);
                if (ringUpperAir < minUpperAir) continue;

                if (query(satBlue, x0 + 9, z0 + 9, x0 + 11, z0 + 11) < 1) continue;

                int northSig = query(satOrange, x0, z0, x1, z0 + 4) + query(satCarved, x0, z0, x1, z0 + 4);
                int southSig = query(satOrange, x0, z1 - 4, x1, z1) + query(satCarved, x0, z1 - 4, x1, z1);
                int westSig = query(satOrange, x0, z0, x0 + 4, z1) + query(satCarved, x0, z0, x0 + 4, z1);
                int eastSig = query(satOrange, x1 - 4, z0, x1, z1) + query(satCarved, x1 - 4, z0, x1, z1);

                int maxSig = Math.max(Math.max(northSig, southSig), Math.max(westSig, eastSig));
                int threshold = Math.max(1, (int) (0.8 * maxSig));
                List<Rotation> rots = new ArrayList<>(4);
                if (southSig >= threshold) rots.add(Rotation.NONE);
                if (westSig >= threshold) rots.add(Rotation.CLOCKWISE_90);
                if (northSig >= threshold) rots.add(Rotation.CLOCKWISE_180);
                if (eastSig >= threshold) rots.add(Rotation.COUNTERCLOCKWISE_90);

                matches.add(new WindowMatch(originX + x0, originZ + z0, originX + x1, originZ + z1, rots));
            }
        }
        return List.copyOf(matches);
    }
}
