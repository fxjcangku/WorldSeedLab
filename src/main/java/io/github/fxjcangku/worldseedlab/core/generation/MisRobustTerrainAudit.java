package io.github.fxjcangku.worldseedlab.core.generation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * P46 Exact Branch-and-Bound Maximum Independent Set (MIS) Spatial Chunk Selector
 * + Canopy-Aware Asymmetric Quantile Surface Heightmap Audit.
 *
 * <p>Strictly enforces {@code !(generatorVerified || complete64Recovered)} in {@link Report}.
 */
public final class MisRobustTerrainAudit {

    public static final int MIN_SEPARATION_CHUNKS = 64;
    public static final int MAX_SAMPLE_CHUNKS = 64;
    private static final int MAX_CANOPY_ELEVATION = 18;
    private static final int MAX_BNB_NODES = 8192;

    private MisRobustTerrainAudit() {}

    public interface ForwardTerrainPredictor {
        String modelId();
        List<Integer> predictedWorldSurface(long candidateSeed, int chunkX, int chunkZ);
    }

    public enum Verdict {
        CONDITIONAL_EXACT_MATCH_UNVERIFIED,
        CONDITIONAL_CANOPY_PERTURBED_UNVERIFIED,
        REJECTED_BY_FIT,
        REJECTED_BY_HOLDOUT,
        INSUFFICIENT_INDEPENDENT_SAMPLES
    }

    public record ChunkObservation(int chunkX, int chunkZ, List<Integer> surfaceHeights) {
        public ChunkObservation {
            Objects.requireNonNull(surfaceHeights, "surfaceHeights");
            if (surfaceHeights.size() != 16) {
                throw new IllegalArgumentException("Expected 16 quart-center surface heights");
            }
            surfaceHeights = List.copyOf(surfaceHeights);
        }
    }

    public record CandidateResult(
            long seedBits,
            Verdict verdict,
            int exactMismatchCells,
            double lowerHalfTrimmedMae,
            int negativeDipCells
    ) {}

    public record Report(
            String assumedModel,
            int distinctIndependentChunks,
            List<CandidateResult> candidates,
            boolean generatorVerified,
            boolean complete64Recovered
    ) {
        public Report {
            Objects.requireNonNull(assumedModel, "assumedModel");
            Objects.requireNonNull(candidates, "candidates");
            if (generatorVerified || complete64Recovered) {
                throw new IllegalArgumentException("Terrain audit never certifies generator identity or full 64-bit recovery");
            }
            candidates = List.copyOf(candidates);
        }
    }

    public static List<ChunkObservation> selectMaximumIndependentChunks(List<ChunkObservation> observations) {
        Objects.requireNonNull(observations, "observations");
        if (observations.size() > MAX_SAMPLE_CHUNKS) {
            throw new IllegalArgumentException("observations exceeds MAX_SAMPLE_CHUNKS=64");
        }
        List<ChunkObservation> ordered = observations.stream()
                .sorted(Comparator.comparingInt(ChunkObservation::chunkX).thenComparingInt(ChunkObservation::chunkZ))
                .toList();
        int n = ordered.size();
        if (n <= 1) return ordered;

        long[] adj = new long[n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                int dx = Math.abs(ordered.get(i).chunkX() - ordered.get(j).chunkX());
                int dz = Math.abs(ordered.get(i).chunkZ() - ordered.get(j).chunkZ());
                if (Math.max(dx, dz) < MIN_SEPARATION_CHUNKS) {
                    adj[i] |= (1L << j);
                    adj[j] |= (1L << i);
                }
            }
        }

        long fullMask = n == 64 ? -1L : ((1L << n) - 1L);
        long greedyMask = 0L;
        long cur = fullMask;
        while (cur != 0L) {
            int bestV = -1;
            int bestDeg = n + 1;
            long m = cur;
            while (m != 0L) {
                int v = Long.numberOfTrailingZeros(m);
                int deg = Long.bitCount(adj[v] & cur);
                if (deg < bestDeg) {
                    bestDeg = deg;
                    bestV = v;
                }
                m &= (m - 1L);
            }
            greedyMask |= (1L << bestV);
            cur &= ~((1L << bestV) | adj[bestV]);
        }

        long[] state = new long[]{greedyMask, Long.bitCount(greedyMask), 0L};
        bnbMis(0L, 0, fullMask, adj, n, state);

        List<ChunkObservation> selected = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (((state[0] >>> i) & 1L) != 0L) {
                selected.add(ordered.get(i));
            }
        }
        return List.copyOf(selected);
    }

    private static void bnbMis(long chosen, int chosenCnt, long avail, long[] adj, int n, long[] state) {
        if (state[2] >= MAX_BNB_NODES) return;
        state[2]++;
        int availCnt = Long.bitCount(avail);
        if (chosenCnt + availCnt <= state[1]) return;
        if (avail == 0L) {
            state[0] = chosen;
            state[1] = chosenCnt;
            return;
        }
        int bestU = -1;
        int bestDeg = n + 1;
        long m = avail;
        while (m != 0L) {
            int u = Long.numberOfTrailingZeros(m);
            int deg = Long.bitCount(adj[u] & avail);
            if (deg < bestDeg) {
                bestDeg = deg;
                bestU = u;
                if (deg == 0) break;
            }
            m &= (m - 1L);
        }
        long bitU = 1L << bestU;
        if (bestDeg == 0) {
            bnbMis(chosen | bitU, chosenCnt + 1, avail & ~bitU, adj, n, state);
            return;
        }
        bnbMis(chosen | bitU, chosenCnt + 1, avail & ~(bitU | adj[bestU]), adj, n, state);
        bnbMis(chosen, chosenCnt, avail & ~bitU, adj, n, state);
    }

    public static Report compare(
            List<ChunkObservation> observations,
            List<Long> candidateSeeds,
            ForwardTerrainPredictor predictor
    ) {
        Objects.requireNonNull(observations, "observations");
        Objects.requireNonNull(candidateSeeds, "candidateSeeds");
        Objects.requireNonNull(predictor, "predictor");
        String modelId = Objects.requireNonNull(predictor.modelId(), "modelId");
        if (modelId.isBlank() || observations.size() < 3 || observations.size() > MAX_SAMPLE_CHUNKS) {
            throw new IllegalArgumentException("Invalid terrain audit input bounds");
        }

        List<ChunkObservation> selected = selectMaximumIndependentChunks(observations);
        if (selected.size() < 3) {
            return new Report(
                    modelId,
                    selected.size(),
                    candidateSeeds.stream()
                            .map(s -> new CandidateResult(s, Verdict.INSUFFICIENT_INDEPENDENT_SAMPLES, 0, 0.0, 0))
                            .toList(),
                    false,
                    false
            );
        }

        List<CandidateResult> results = new ArrayList<>(candidateSeeds.size());
        for (long seed : candidateSeeds) {
            int totalExactBad = 0;
            int totalNegDips = 0;
            double sumLowerMae = 0.0;
            boolean fitOk = true;
            boolean holdoutOk = true;

            for (int idx = 0; idx < selected.size(); idx++) {
                ChunkObservation ch = selected.get(idx);
                List<Integer> pred = predictor.predictedWorldSurface(seed, ch.chunkX(), ch.chunkZ());
                if (pred == null || pred.size() != 16) {
                    throw new IllegalStateException("Predictor must return 16 quart surface heights");
                }
                int exactBad = 0;
                int negDips = 0;
                int excessivePos = 0;
                int zeroMatches = 0;
                int[] absDiffs = new int[16];

                for (int k = 0; k < 16; k++) {
                    int d = ch.surfaceHeights().get(k) - pred.get(k);
                    absDiffs[k] = Math.abs(d);
                    if (d != 0) exactBad++;
                    else zeroMatches++;
                    if (d < 0) negDips++;
                    if (d > MAX_CANOPY_ELEVATION) excessivePos++;
                }
                Arrays.sort(absDiffs);
                int lowerSum = 0;
                for (int k = 0; k < 8; k++) lowerSum += absDiffs[k];
                double lowerMae = lowerSum / 8.0;
                boolean canopyCompatible = (negDips == 0) && (excessivePos == 0) && (zeroMatches >= 6) && (lowerMae <= 0.5);

                totalExactBad += exactBad;
                totalNegDips += negDips;
                sumLowerMae += lowerMae;
                if (exactBad > 0 && !canopyCompatible) {
                    if (idx < 2) fitOk = false;
                    else holdoutOk = false;
                }
            }

            double avgMae = sumLowerMae / selected.size();
            Verdict v;
            if (!fitOk) v = Verdict.REJECTED_BY_FIT;
            else if (!holdoutOk) v = Verdict.REJECTED_BY_HOLDOUT;
            else if (totalExactBad == 0) v = Verdict.CONDITIONAL_EXACT_MATCH_UNVERIFIED;
            else v = Verdict.CONDITIONAL_CANOPY_PERTURBED_UNVERIFIED;

            results.add(new CandidateResult(seed, v, totalExactBad, avgMae, totalNegDips));
        }

        return new Report(modelId, selected.size(), results, false, false);
    }
}
