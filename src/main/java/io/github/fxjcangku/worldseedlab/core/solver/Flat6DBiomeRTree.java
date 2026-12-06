package io.github.fxjcangku.worldseedlab.core.solver;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P47 Clean-Room Flat Primitive 6D Branch-and-Bound R-Tree + Single-Axis Octave Tail Gate.
 *
 * <p>Inspired by Cubitect/cubiomes {@code climateToBiome} & {@code setClimateParaSeed}:
 * packs 6D quantized climate intervals into cache-contiguous {@code long[]} arrays, seeds
 * branch-and-bound pruning with {@code lastLeafHint}, and exposes zero-false-negative
 * coarse-octave envelope rejection.
 */
public final class Flat6DBiomeRTree {

    private static final int AXES = 6;
    private final int leafCount;
    private final int groupCount;
    private final int branchFactor;
    private final String[] leafBiomes;
    private final long[] leafLo;
    private final long[] leafHi;
    private final long[] leafOffSq;
    private final long[] groupLo;
    private final long[] groupHi;
    private final long[] groupMinOffSq;
    private final Map<String, long[]> biomeEnvelopeLo = new HashMap<>();
    private final Map<String, long[]> biomeEnvelopeHi = new HashMap<>();

    public record QuantizedBox(String biomeId, long[] lo6, long[] hi6, long offsetSq) {
        public QuantizedBox {
            Objects.requireNonNull(biomeId, "biomeId");
            if (lo6 == null || hi6 == null || lo6.length != AXES || hi6.length != AXES) {
                throw new IllegalArgumentException("Expected 6 quantized bounds");
            }
            lo6 = lo6.clone();
            hi6 = hi6.clone();
        }
    }

    public record LookupHit(String biomeId, int leafIndex, int distanceEvaluations) {}

    public Flat6DBiomeRTree(List<QuantizedBox> boxes, int branchFactor) {
        Objects.requireNonNull(boxes, "boxes");
        if (boxes.isEmpty() || branchFactor < 2 || branchFactor > 32) {
            throw new IllegalArgumentException("Invalid R-Tree parameters");
        }
        this.branchFactor = branchFactor;
        List<QuantizedBox> sorted = new ArrayList<>(boxes);
        sorted.sort(Comparator.comparingLong(b -> (b.lo6()[0] + b.hi6()[0]) >> 1));

        this.leafCount = sorted.size();
        this.leafBiomes = new String[leafCount];
        this.leafLo = new long[leafCount * AXES];
        this.leafHi = new long[leafCount * AXES];
        this.leafOffSq = new long[leafCount];

        for (int i = 0; i < leafCount; i++) {
            QuantizedBox b = sorted.get(i);
            leafBiomes[i] = b.biomeId();
            leafOffSq[i] = b.offsetSq();
            System.arraycopy(b.lo6(), 0, leafLo, i * AXES, AXES);
            System.arraycopy(b.hi6(), 0, leafHi, i * AXES, AXES);

            long[] envLo = biomeEnvelopeLo.get(b.biomeId());
            long[] envHi = biomeEnvelopeHi.get(b.biomeId());
            if (envLo == null) {
                biomeEnvelopeLo.put(b.biomeId(), b.lo6());
                biomeEnvelopeHi.put(b.biomeId(), b.hi6());
            } else {
                for (int a = 0; a < AXES; a++) {
                    envLo[a] = Math.min(envLo[a], b.lo6()[a]);
                    envHi[a] = Math.max(envHi[a], b.hi6()[a]);
                }
            }
        }

        this.groupCount = (leafCount + branchFactor - 1) / branchFactor;
        this.groupLo = new long[groupCount * AXES];
        this.groupHi = new long[groupCount * AXES];
        this.groupMinOffSq = new long[groupCount];

        for (int g = 0; g < groupCount; g++) {
            int start = g * branchFactor;
            int end = Math.min(leafCount, start + branchFactor);
            long minOff = Long.MAX_VALUE;
            for (int a = 0; a < AXES; a++) {
                groupLo[g * AXES + a] = Long.MAX_VALUE;
                groupHi[g * AXES + a] = Long.MIN_VALUE;
            }
            for (int i = start; i < end; i++) {
                minOff = Math.min(minOff, leafOffSq[i]);
                for (int a = 0; a < AXES; a++) {
                    groupLo[g * AXES + a] = Math.min(groupLo[g * AXES + a], leafLo[i * AXES + a]);
                    groupHi[g * AXES + a] = Math.max(groupHi[g * AXES + a], leafHi[i * AXES + a]);
                }
            }
            groupMinOffSq[g] = minOff;
        }
    }

    public LookupHit lookupWithHint(long[] point6, int lastLeafHint) {
        int bestIdx = Math.clamp(lastLeafHint, 0, leafCount - 1);
        long bestD2 = boxDistSq(point6, leafLo, leafHi, bestIdx * AXES, leafOffSq[bestIdx]);
        int evals = 1;
        if (bestD2 == 0L) {
            return new LookupHit(leafBiomes[bestIdx], bestIdx, evals);
        }

        for (int g = 0; g < groupCount; g++) {
            evals++;
            if (boxDistSq(point6, groupLo, groupHi, g * AXES, groupMinOffSq[g]) >= bestD2) {
                continue;
            }
            int start = g * branchFactor;
            int end = Math.min(leafCount, start + branchFactor);
            for (int i = start; i < end; i++) {
                if (i == bestIdx) continue;
                evals++;
                long d2 = boxDistSq(point6, leafLo, leafHi, i * AXES, leafOffSq[i]);
                if (d2 < bestD2) {
                    bestD2 = d2;
                    bestIdx = i;
                    if (bestD2 == 0L) {
                        return new LookupHit(leafBiomes[bestIdx], bestIdx, evals);
                    }
                }
            }
        }
        return new LookupHit(leafBiomes[bestIdx], bestIdx, evals);
    }

    public boolean passesCoarseOctaveGate(
            String targetBiome,
            int axisIndex,
            long coarseQuantizedVal,
            long tailBoundQuantized,
            long voronoiMargin
    ) {
        long[] lo = biomeEnvelopeLo.get(targetBiome);
        long[] hi = biomeEnvelopeHi.get(targetBiome);
        if (lo == null || hi == null) return false;
        long minAllowed = lo[axisIndex] - tailBoundQuantized - voronoiMargin;
        long maxAllowed = hi[axisIndex] + tailBoundQuantized + voronoiMargin;
        return coarseQuantizedVal >= minAllowed && coarseQuantizedVal <= maxAllowed;
    }

    private static long boxDistSq(long[] pt, long[] loArr, long[] hiArr, int base, long initD2) {
        long d2 = initD2;
        for (int a = 0; a < AXES; a++) {
            long v = pt[a];
            long lo = loArr[base + a];
            long hi = hiArr[base + a];
            if (v < lo) {
                long diff = lo - v;
                d2 += diff * diff;
            } else if (v > hi) {
                long diff = v - hi;
                d2 += diff * diff;
            }
        }
        return d2;
    }
}
