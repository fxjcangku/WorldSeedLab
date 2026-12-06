package io.github.fxjcangku.worldseedlab.core.solver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongFunction;

/**
 * P48 Multi-Dimension Custom-Worldgen Seed & Parameter Co-Inversion Engine (MC 26.2 / 26.3 Only).
 *
 * <p>Designed specifically for multiplayer servers running custom terrain across Overworld,
 * Nether, and The End (e.g., Terralith, Tectonic, Incendium, Nullscape, custom datapacks):
 * <ul>
 *   <li><b>Blind Grid & Salt Deconvolution</b>: Infers unknown datapack {@code (spacing, separation)}
 *       and solves {@code effectiveSeed48 = (worldSeed48 + customSalt) mod 2^48}.</li>
 *   <li><b>Zero-JSON Unsupervised Custom-Biome High-16 Cracker</b>: Recovers {@code high16}
 *       without server JSON files via 6D Hyperbox Log-Volume MDL Compression.</li>
 *   <li><b>Clean-Room Xoroshiro128++ Positional Gradient Solver</b>: Verifies Overworld {@code y=-60}
 *       / Deepslate and Nether {@code y=4, 123} bedrock strata with flat-bedrock spoof falsification.</li>
 *   <li><b>Triangular Spread End City Model</b>: Supports {@code RandomSpreadType.TRIANGULAR} for The End.</li>
 * </ul>
 */
public final class CustomWorldgenSeedCracker {

    public static final List<String> SUPPORTED_VERSIONS = List.of("26.2", "26.3");
    public static final long MASK_48 = (1L << 48) - 1L;
    public static final long LCG_MULT = 0x5DEECE66DL;
    public static final long LCG_ADD = 0xBL;
    public static final long REGION_X_MULT = 341873128712L;
    public static final long REGION_Z_MULT = 132897987541L;

    private static final long SILVER_RATIO_64 = 0x6A09E667F3BCC909L;
    private static final long GOLDEN_RATIO_64 = 0x9E3779B97F4A7C15L;

    private CustomWorldgenSeedCracker() {}

    public record GridEstimate(int spacing, int separation, int bound, double logLikelihoodScore) {}

    public record BlindBiomeQuart(int quartX, int quartY, int quartZ, String customBiomeId) {
        public BlindBiomeQuart {
            Objects.requireNonNull(customBiomeId, "customBiomeId");
        }
    }

    public record BlindClimateCrackOutcome(
            long bestFull64Seed,
            double bestCompressionScore,
            double secondBestScore,
            double zScoreSeparation,
            boolean confidentIdentification
    ) {}

    public record StrataSample(int x, int y, int z, boolean isGradientBlock, boolean holdout) {}

    public enum StrataVerdict {
        MATCHED_CONSISTENT,
        CUSTOM_FLAT_OR_MODIFIED_STRATA
    }

    public record StrataFilterOutcome(StrataVerdict verdict, List<Long> matchingWorldSeeds64) {
        public StrataFilterOutcome {
            matchingWorldSeeds64 = List.copyOf(matchingWorldSeeds64);
        }
    }

    /**
     * Infers unknown custom datapack {@code (spacing, separation)} from observed structure chunks.
     */
    public static List<GridEstimate> inferUnknownGridSpacing(List<int[]> chunkCoords) {
        Objects.requireNonNull(chunkCoords, "chunkCoords");
        if (chunkCoords.size() < 4) {
            throw new IllegalArgumentException("At least 4 structure chunks required for blind spacing inference");
        }
        List<GridEstimate> estimates = new ArrayList<>();
        int n = chunkCoords.size();

        for (int s = 12; s <= 64; s++) {
            Set<Long> seenCells = new HashSet<>();
            boolean collision = false;
            int maxDx = 0, maxDz = 0;
            int minRx = Integer.MAX_VALUE, maxRx = Integer.MIN_VALUE;
            int minRz = Integer.MAX_VALUE, maxRz = Integer.MIN_VALUE;

            for (int[] pt : chunkCoords) {
                int rx = Math.floorDiv(pt[0], s);
                int rz = Math.floorDiv(pt[1], s);
                int dx = Math.floorMod(pt[0], s);
                int dz = Math.floorMod(pt[1], s);
                long cellKey = (((long) rx) << 32) | (rz & 0xFFFF_FFFFL);
                if (!seenCells.add(cellKey)) {
                    collision = true;
                    break;
                }
                maxDx = Math.max(maxDx, dx);
                maxDz = Math.max(maxDz, dz);
                minRx = Math.min(minRx, rx); maxRx = Math.max(maxRx, rx);
                minRz = Math.min(minRz, rz); maxRz = Math.max(maxRz, rz);
            }
            if (collision) continue;

            int estBound = Math.max(maxDx, maxDz) + 1;
            int estSep = s - estBound;
            if (estSep < 2) continue;

            long spanCells = Math.max(1L, (long) (maxRx - minRx + 1) * (maxRz - minRz + 1));
            double occupancy = Math.min(1.0, n / (double) spanCells);
            double gapSurprise = -2.0 * n * Math.log(estBound / (double) s);
            double score = gapSurprise + 18.0 * Math.log(Math.max(1e-6, occupancy));
            estimates.add(new GridEstimate(s, estSep, estBound, score));
        }

        estimates.sort(Comparator.comparingDouble(GridEstimate::logLikelihoodScore).reversed());
        return List.copyOf(estimates.subList(0, Math.min(5, estimates.size())));
    }

    /**
     * Cracks High-16 on custom MultiNoise servers WITHOUT needing the server's custom biome JSON,
     * using 6D Axis-Wise Log-Variance MDL Compression across repeated custom biome IDs.
     */
    public static BlindClimateCrackOutcome crackHigh16BlindWithoutJson(
            long verifiedLow48,
            List<BlindBiomeQuart> observations,
            LongFunction<SixAxisSampler> climateRouterFactory
    ) {
        Objects.requireNonNull(observations, "observations");
        Objects.requireNonNull(climateRouterFactory, "climateRouterFactory");
        long low48 = verifiedLow48 & MASK_48;

        double bestScore = Double.NEGATIVE_INFINITY;
        double secondBest = Double.NEGATIVE_INFINITY;
        long bestSeed = low48;
        double sum = 0.0;
        double sumSq = 0.0;

        for (int h16 = 0; h16 < (1 << 16); h16++) {
            long ws = (((long) h16) << 48) | low48;
            double sc = computeHyperboxCompressionScore(observations, climateRouterFactory.apply(ws));
            if (sc > bestScore) {
                secondBest = bestScore;
                bestScore = sc;
                bestSeed = ws;
            } else if (sc > secondBest) {
                secondBest = sc;
            }
            sum += sc;
            sumSq += sc * sc;
        }

        double mean = (sum - bestScore) / 65535.0;
        double var = Math.max(1e-9, (sumSq - bestScore * bestScore) / 65535.0 - mean * mean);
        double zSep = (bestScore - mean) / Math.sqrt(var);
        boolean confident = zSep >= 6.0 && bestScore >= 1.8 * secondBest;
        return new BlindClimateCrackOutcome(bestSeed, bestScore, secondBest, zSep, confident);
    }

    @FunctionalInterface
    public interface SixAxisSampler {
        double[] sample6D(int quartX, int quartY, int quartZ);
    }

    private static double computeHyperboxCompressionScore(List<BlindBiomeQuart> obs, SixAxisSampler sampler) {
        int n = obs.size();
        double[][] all = new double[n][6];
        Map<String, List<double[]>> groups = new HashMap<>();
        for (int i = 0; i < n; i++) {
            BlindBiomeQuart q = obs.get(i);
            double[] v = sampler.sample6D(q.quartX(), q.quartY(), q.quartZ());
            all[i] = v;
            groups.computeIfAbsent(q.customBiomeId(), ignored -> new ArrayList<>()).add(v);
        }

        double[] globalVar = axisVariance(List.of(all));
        double infoGain = 0.0;
        int validGroups = 0;
        for (List<double[]> gPts : groups.values()) {
            if (gPts.size() < 2) continue;
            validGroups++;
            double[] wVar = axisVariance(gPts);
            double gain = 0.0;
            for (int a = 0; a < 6; a++) {
                gain += Math.max(0.0, Math.log((globalVar[a] + 1e-3) / (wVar[a] + 1e-3)));
            }
            infoGain += gPts.size() * gain;
        }
        if (validGroups < 2) {
            throw new IllegalArgumentException("Requires >=2 custom biome groups with >=2 spatially distinct samples");
        }
        return Math.exp(Math.min(40.0, infoGain / Math.max(1, n)));
    }

    private static double[] axisVariance(List<double[]> pts) {
        double[] mean = new double[6];
        for (double[] p : pts) {
            for (int a = 0; a < 6; a++) mean[a] += p[a];
        }
        for (int a = 0; a < 6; a++) mean[a] /= pts.size();
        double[] var = new double[6];
        for (double[] p : pts) {
            for (int a = 0; a < 6; a++) {
                double d = p[a] - mean[a];
                var[a] += d * d;
            }
        }
        for (int a = 0; a < 6; a++) var[a] /= pts.size();
        return var;
    }

    /**
     * Filters High-16 candidates via Xoroshiro128++ PositionalRandomFactory vertical_gradient
     * (Overworld y=-60 floor, Deepslate y=1..7, Nether y=4 floor & y=123 roof).
     */
    public static StrataFilterOutcome filterHigh16ByXoroshiroStrata(
            long verifiedLow48,
            String gradientResourceId,
            int anchorFullY,
            int anchorZeroY,
            List<StrataSample> samples
    ) {
        Objects.requireNonNull(gradientResourceId, "gradientResourceId");
        Objects.requireNonNull(samples, "samples");
        long[] md5 = md5LoHi(gradientResourceId);
        long low48 = verifiedLow48 & MASK_48;
        List<Long> survivors = new ArrayList<>();

        for (int h16 = 0; h16 < (1 << 16); h16++) {
            long ws = (((long) h16) << 48) | low48;
            long unmixedLo = ws ^ SILVER_RATIO_64;
            long unmixedHi = unmixedLo + GOLDEN_RATIO_64;
            long[] root = forkPositionalPair(staffordMix13(unmixedLo), staffordMix13(unmixedHi));
            long[] factory = forkPositionalPair(root[0] ^ md5[0], root[1] ^ md5[1]);
            long facLo = factory[0];
            long facHi = factory[1];

            boolean ok = true;
            for (StrataSample s : samples) {
                if (expectedGradientPresent(facLo, facHi, s.x(), s.y(), s.z(), anchorFullY, anchorZeroY) != s.isGradientBlock()) {
                    ok = false;
                    break;
                }
            }
            if (ok) survivors.add(ws);
        }

        return new StrataFilterOutcome(
                survivors.isEmpty() ? StrataVerdict.CUSTOM_FLAT_OR_MODIFIED_STRATA : StrataVerdict.MATCHED_CONSISTENT,
                survivors
        );
    }

    private static boolean expectedGradientPresent(
            long facLo, long facHi, int x, int y, int z, int anchorFullY, int anchorZeroY
    ) {
        double prob;
        if (anchorFullY < anchorZeroY) {
            if (y <= anchorFullY) return true;
            if (y >= anchorZeroY) return false;
            prob = (anchorZeroY - y) / (double) (anchorZeroY - anchorFullY);
        } else {
            if (y >= anchorFullY) return true;
            if (y <= anchorZeroY) return false;
            prob = (y - anchorZeroY) / (double) (anchorFullY - anchorZeroY);
        }
        long l = (long) (x * 3129871) ^ ((long) z * 116129781L) ^ (long) y;
        l = l * l * 42317861L + l * 11L;
        long posHash = l >> 16;
        long s0 = posHash ^ facLo;
        long s1 = facHi;
        if ((s0 | s1) == 0L) {
            s0 = GOLDEN_RATIO_64;
            s1 = SILVER_RATIO_64;
        }
        long raw64 = Long.rotateLeft(s0 + s1, 17) + s0;
        float nextFloat = (raw64 >>> 40) * (1.0f / (1 << 24));
        return nextFloat < prob;
    }

    private static long[] forkPositionalPair(long low, long high) {
        if ((low | high) == 0L) {
            low = GOLDEN_RATIO_64;
            high = SILVER_RATIO_64;
        }
        long first = Long.rotateLeft(low + high, 17) + low;
        long mixed = high ^ low;
        long nextLow = Long.rotateLeft(low, 49) ^ mixed ^ (mixed << 21);
        long nextHigh = Long.rotateLeft(mixed, 28);
        long second = Long.rotateLeft(nextLow + nextHigh, 17) + nextLow;
        return new long[] {first, second};
    }

    private static long staffordMix13(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static long[] md5LoHi(String id) {
        try {
            byte[] dig = MessageDigest.getInstance("MD5").digest(id.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buf = ByteBuffer.wrap(dig);
            return new long[]{buf.getLong(), buf.getLong()};
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }

    /**
     * Exact Triangular RandomSpread placement used by End Cities (bound=9) in vanilla & Nullscape.
     */
    public static HenselCrtLow48Solver.OffsetPair exactTriangularOffset(
            long seed48, int regionX, int regionZ, int salt, int bound
    ) {
        long mix = ((seed48 & MASK_48) + (long) regionX * REGION_X_MULT + (long) regionZ * REGION_Z_MULT + salt) & MASK_48;
        long[] st = new long[]{(mix ^ LCG_MULT) & MASK_48};
        int dx = (drawBounded(st, bound) + drawBounded(st, bound)) / 2;
        int dz = (drawBounded(st, bound) + drawBounded(st, bound)) / 2;
        return new HenselCrtLow48Solver.OffsetPair(dx, dz);
    }

    private static int drawBounded(long[] st, int bound) {
        int mask = bound - 1;
        while (true) {
            st[0] = (st[0] * LCG_MULT + LCG_ADD) & MASK_48;
            int bits = (int) (st[0] >>> 17);
            int val = bits % bound;
            if (bits - val + mask >= 0) return val;
        }
    }
}
