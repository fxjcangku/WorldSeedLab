package io.github.fxjcangku.worldseedlab.core.solver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * P47 Clean-Room O(1) 2D Gauss-Lagrange Lattice Reverser for {@code java.util.Random#nextLong()}.
 *
 * <p>Targets Minecraft Java 26.2 and 26.3 exclusively (26.1.2 retired).
 * Replaces 65,536-step brute-force enumeration with a compile-time reduced 2D lattice basis
 * over Z^2, checking ~11 integer points per 48-bit structureSeed (~5,867x reduction).
 */
public final class NextLongLatticeReverser {

    public static final List<String> SUPPORTED_VERSIONS = List.of("26.2", "26.3");
    public static final long MASK_48 = (1L << 48) - 1L;
    public static final long LCG_MULT = 0x5DEECE66DL;
    public static final long LCG_ADD = 0xBL;
    public static final long LCG_INV_MULT = 0xDFE0_5BCB_1365L;
    private static final long AINV_32 = LCG_INV_MULT & 0xFFFF_FFFFL;

    private static final long B1_X;
    private static final long B1_Y;
    private static final long B2_X;
    private static final long B2_Y;
    private static final double DET_B;

    static {
        long v1x = 1L, v1y = AINV_32;
        long v2x = 0L, v2y = 1L << 32;
        while (true) {
            double n1 = (double) v1x * v1x + (double) v1y * v1y;
            double n2 = (double) v2x * v2x + (double) v2y * v2y;
            if (n2 < n1) {
                long tx = v1x, ty = v1y;
                v1x = v2x; v1y = v2y;
                v2x = tx;  v2y = ty;
                n1 = n2;
            }
            double dot = (double) v1x * v2x + (double) v1y * v2y;
            long q = Math.round(dot / n1);
            if (q == 0L) break;
            v2x -= q * v1x;
            v2y -= q * v1y;
        }
        B1_X = v1x; B1_Y = v1y;
        B2_X = v2x; B2_Y = v2y;
        DET_B = (double) B1_X * B2_Y - (double) B1_Y * B2_X;
    }

    private NextLongLatticeReverser() {}

    public record ReversalOutcome(List<Long> worldSeeds64, int latticePointsChecked) {
        public ReversalOutcome {
            worldSeeds64 = List.copyOf(worldSeeds64);
        }
    }

    public static ReversalOutcome reverseStructureSeed(long structureSeed48) {
        long s48 = structureSeed48 & MASK_48;
        long low32Unsigned = s48 & 0xFFFF_FFFFL;
        int bSigned = (int) low32Unsigned;
        long aLow16 = ((s48 >>> 32) + (bSigned < 0 ? 1L : 0L)) & 0xFFFFL;

        long s2Base = (low32Unsigned << 16) & MASK_48;
        long s1Base32 = ((s2Base - LCG_ADD) * LCG_INV_MULT) & 0xFFFF_FFFFL;
        long yMin = ((aLow16 << 16) - s1Base32) & 0xFFFF_FFFFL;
        long yMax = yMin + 0xFFFFL;

        long[][] intervals = yMax >= (1L << 32)
                ? new long[][]{{yMin, 0xFFFF_FFFFL}, {0L, yMax & 0xFFFF_FFFFL}}
                : new long[][]{{yMin, yMax}};

        List<Long> found = new ArrayList<>(2);
        int checked = 0;

        for (long[] iv : intervals) {
            long loY = iv[0], hiY = iv[1];
            double minU = Double.POSITIVE_INFINITY, maxU = Double.NEGATIVE_INFINITY;
            double minV = Double.POSITIVE_INFINITY, maxV = Double.NEGATIVE_INFINITY;
            for (long cx : new long[]{0L, 65535L}) {
                for (long cy : new long[]{loY, hiY}) {
                    double u = (cx * (double) B2_Y - cy * (double) B2_X) / DET_B;
                    double v = (-cx * (double) B1_Y + cy * (double) B1_X) / DET_B;
                    minU = Math.min(minU, u); maxU = Math.max(maxU, u);
                    minV = Math.min(minV, v); maxV = Math.max(maxV, v);
                }
            }
            long uLo = (long) Math.floor(minU), uHi = (long) Math.ceil(maxU);
            long vLo = (long) Math.floor(minV), vHi = (long) Math.ceil(maxV);

            for (long u = uLo; u <= uHi; u++) {
                for (long v = vLo; v <= vHi; v++) {
                    checked++;
                    long x = u * B1_X + v * B2_X;
                    long y = u * B1_Y + v * B2_Y;
                    if (x >= 0L && x <= 65535L && y >= loY && y <= hiY) {
                        long s2 = ((low32Unsigned << 16) | x) & MASK_48;
                        long s1 = ((s2 - LCG_ADD) * LCG_INV_MULT) & MASK_48;
                        int aSigned = (int) (s1 >>> 16);
                        long ws64 = ((long) aSigned << 32) + (long) bSigned;
                        if ((ws64 & MASK_48) == s48 && !found.contains(ws64)) {
                            found.add(ws64);
                        }
                    }
                }
            }
        }
        Collections.sort(found);
        return new ReversalOutcome(found, checked);
    }
}
