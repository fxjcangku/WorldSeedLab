package io.github.fxjcangku.worldseedlab.core.solver;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * P53 条件岩层候选与离线刷怪笼研究 仅支持 MC 26.2 和 26.3
 *
 * <p>原版随机派生保留两次位置分叉 同分高位不得视为唯一结果
 * 只有明确验证的完整64位候选才可进入离线刷怪笼模型
 * <ol>
 *   <li><b>Multi-Gradient Orthogonal Xoroshiro Fusion ({@code bedrock_floor} + {@code deepslate})</b>:
 *       Automatically quarantines flat-bedrock anti-cracker plugins and cracks {@code high16} from
 *       {@code minecraft:deepslate} ({@code Y = 1..7}, anchor {@code 0..8})!</li>
 *   <li><b>4-Step {@code TRIANGULAR} LCG Inverse Solver</b>: Cracks End Cities ({@code bound=9}),
 *       Ocean Monuments ({@code bound=27}), Woodland Mansions ({@code bound=60}), and custom
 *       triangular placements via rarest-offset anchor decomposition + affine LCG inversion.</li>
 *   <li><b>Unsalted End 10-Pillar Fisher-Yates Extractor</b>: Recovers exact 16-bit {@code pillarSeed}
 *       from the 10 End Obsidian Pillar heights {@code [76..103]} (100% immune to {@code spigot.yml}).</li>
 *   <li><b>Offline Pure-Seed Multi-Spawner AFK Sphere Radar</b>: Computes {@code Xoroshiro128++}
 *       chunk decoration offline from a cracked 64-bit world seed to locate rare Double/Triple
 *       spawner convergence points within a single 15.5-block player activation sphere.</li>
 * </ol>
 */
public final class P53MasterSeedAndSpawnerEngine {

    public static final long MASK_48 = (1L << 48) - 1L;
    private static final long LCG_MULT = 0x5DEECE66DL;
    private static final long LCG_ADD = 0xBL;
    private static final long LCG_MULT_INV48 = 0xDFE05BCB1365L; // (0x5DEECE66D)^(-1) mod 2^48
    private static final long M2 = (LCG_MULT * LCG_MULT) & MASK_48;
    private static final long A2 = (LCG_ADD * (LCG_MULT + 1L)) & MASK_48;
    private static final long M3 = (M2 * LCG_MULT) & MASK_48;
    private static final long A3 = (A2 * LCG_MULT + LCG_ADD) & MASK_48;
    private static final long M4 = (M3 * LCG_MULT) & MASK_48;
    private static final long A4 = (A3 * LCG_MULT + LCG_ADD) & MASK_48;

    private static final long REGION_X_MULT = 341873128712L;
    private static final long REGION_Z_MULT = 132897987541L;
    private static final long SILVER_RATIO_64 = 0x6A09E667F3BCC909L;
    private static final long GOLDEN_RATIO_64 = 0x9E3779B97F4A7C15L;

    private P53MasterSeedAndSpawnerEngine() {}

    public record MultiGradientSample(
            String gradientId,
            int anchorFullY,
            int anchorZeroY,
            int x,
            int y,
            int z,
            boolean isGradientBlock
    ) {
        public MultiGradientSample {
            Objects.requireNonNull(gradientId, "gradientId");
        }
    }

    public record MultiGradientCrackResult(
            long bestWorldSeed64,
            double calibratedPosterior,
            double marginNats,
            boolean flatBedrockPluginDetected,
            List<String> activeChannelsUsed,
            boolean confidentUnique
    ) {
        public MultiGradientCrackResult {
            activeChannelsUsed = List.copyOf(activeChannelsUsed);
        }
    }

    public record SpawnerCoord(int x, int y, int z) {}

    public record MultiSpawnerHotspot(
            int clusterSize,
            double afkX,
            double afkY,
            double afkZ,
            double maxRadiusToSpawner,
            List<SpawnerCoord> spawnerPositions
    ) {
        public MultiSpawnerHotspot {
            spawnerPositions = List.copyOf(spawnerPositions);
        }
    }

    // ========================================================================
    // 1. Multi-Gradient Orthogonal Xoroshiro Fusion (Flat-Bedrock Bypass!)
    // ========================================================================

    public static MultiGradientCrackResult crackHigh16MultiGradientOrthogonal(
            long verifiedLow48,
            List<MultiGradientSample> samples,
            double corruptionRate
    ) {
        Objects.requireNonNull(samples, "samples");
        Map<String, List<MultiGradientSample>> byChan = new LinkedHashMap<>();
        for (MultiGradientSample s : samples) {
            byChan.computeIfAbsent(s.gradientId(), ignored -> new ArrayList<>()).add(s);
        }

        boolean flatDetected = false;
        List<String> activeChans = new ArrayList<>();
        Map<String, long[]> md5ByChan = new HashMap<>();
        int totalUsable = 0;

        for (Map.Entry<String, List<MultiGradientSample>> kv : byChan.entrySet()) {
            String cid = kv.getKey();
            List<MultiGradientSample> grp = kv.getValue();
            if ((cid.equals("minecraft:bedrock_floor") || cid.equals("minecraft:bedrock_roof")) && grp.size() >= 20) {
                long trueCnt = grp.stream().filter(MultiGradientSample::isGradientBlock).count();
                if (trueCnt == 0L || trueCnt == grp.size()) {
                    flatDetected = true;
                    continue; // Quarantine flat-bedrock plugin channel automatically!
                }
            }
            activeChans.add(cid);
            md5ByChan.put(cid, md5LoHi(cid));
            totalUsable += grp.size();
        }

        long low48 = verifiedLow48 & MASK_48;
        if (totalUsable == 0) {
            return new MultiGradientCrackResult(low48, 0.0, 0.0, flatDetected, List.of(), false);
        }

        double eps = Math.clamp(corruptionRate, 1e-4, 0.20);
        double logMatch = Math.log(1.0 - eps);
        double logFlip = Math.log(eps);

        int bestFlips = totalUsable + 1;
        int secondFlips = totalUsable + 1;
        long bestWs = low48;
        int bestTies = 0;
        Map<Integer, Integer> flipHist = new HashMap<>();

        for (int h16 = 0; h16 < (1 << 16); h16++) {
            long ws = (((long) h16) << 48) | low48;
            long unmixedLo = ws ^ SILVER_RATIO_64;
            long unmixedHi = unmixedLo + GOLDEN_RATIO_64;
            long[] root = forkPositionalPair(staffordMix13(unmixedLo), staffordMix13(unmixedHi));
            long baseLo = root[0];
            long baseHi = root[1];

            int cutoff = bestFlips + 20;
            int flips = 0;
            boolean aborted = false;

            for (String cid : activeChans) {
                long[] md5 = md5ByChan.get(cid);
                long[] factory = forkPositionalPair(baseLo ^ md5[0], baseHi ^ md5[1]);
                long facLo = factory[0];
                long facHi = factory[1];
                for (MultiGradientSample s : byChan.get(cid)) {
                    if (expectedGradientPresent(facLo, facHi, s.x(), s.y(), s.z(), s.anchorFullY(), s.anchorZeroY())
                            != s.isGradientBlock()) {
                        flips++;
                        if (flips > cutoff) {
                            aborted = true;
                            break;
                        }
                    }
                }
                if (aborted) break;
            }
            if (aborted) continue;

            flipHist.merge(flips, 1, Integer::sum);
            if (flips < bestFlips) {
                secondFlips = bestFlips;
                bestFlips = flips;
                bestWs = ws;
                bestTies = 1;
            } else {
                if (flips == bestFlips) bestTies++;
                if (flips < secondFlips) secondFlips = flips;
            }
        }

        double bestLl = (totalUsable - bestFlips) * logMatch + bestFlips * logFlip;
        double secondLl = (totalUsable - secondFlips) * logMatch + secondFlips * logFlip;
        double sumExp = 0.0;
        for (Map.Entry<Integer, Integer> kv : flipHist.entrySet()) {
            double ll = (totalUsable - kv.getKey()) * logMatch + kv.getKey() * logFlip;
            if (ll - bestLl > -50.0) {
                sumExp += kv.getValue() * Math.exp(ll - bestLl);
            }
        }
        double post = 1.0 / Math.max(1.0, sumExp);
        double margin = bestLl - secondLl;
        return new MultiGradientCrackResult(bestWs, post, margin, flatDetected, activeChans,
                bestTies == 1 && post >= 0.995 && margin >= 6.0);
    }

    // ========================================================================
    // 2. 4-Draw TRIANGULAR RandomSpread Inverse Solver (End Cities / Monuments)
    // ========================================================================

    public static List<Long> solveTriangularEffectiveKey48(
            int spacing,
            int separation,
            List<int[]> observedChunks,
            Integer optionalLow17Filter
    ) {
        if (spacing <= separation || observedChunks.size() < 5) {
            throw new IllegalArgumentException("Invalid triangular solver parameters");
        }
        int bound = spacing - separation;
        record TriReg(int u1Span, int rx, int rz, int dx, int dz, long mixConst, int u1Lo, int u1Hi) {}
        List<TriReg> regs = new ArrayList<>();
        for (int[] ch : observedChunks) {
            int rx = Math.floorDiv(ch[0], spacing);
            int rz = Math.floorDiv(ch[1], spacing);
            int dx = Math.floorMod(ch[0], spacing);
            int dz = Math.floorMod(ch[1], spacing);
            long mc = ((long) rx * REGION_X_MULT + (long) rz * REGION_Z_MULT) & MASK_48;
            int u1Lo = Math.max(0, 2 * dx - (bound - 1));
            int u1Hi = Math.min(bound - 1, 2 * dx + 1);
            regs.add(new TriReg(u1Hi - u1Lo + 1, rx, rz, dx, dz, mc, u1Lo, u1Hi));
        }

        regs.sort(Comparator.comparingInt(TriReg::u1Span));
        TriReg anchor = regs.getFirst();
        List<TriReg> others = regs.subList(1, regs.size());
        long low17Mask = (1L << 17) - 1L;

        int lowStart = (optionalLow17Filter != null) ? (optionalLow17Filter & 0x1FFFF) : 0;
        int lowEnd = (optionalLow17Filter != null) ? (lowStart + 1) : (1 << 17);
        Set<Long> hits = new LinkedHashSet<>();

        for (int lowK = lowStart; lowK < lowEnd; lowK++) {
            long s0Low = (((long) lowK + anchor.mixConst()) ^ LCG_MULT) & low17Mask;
            long s1Low17 = (s0Low * LCG_MULT + LCG_ADD) & low17Mask;

            for (int u1 = anchor.u1Lo(); u1 <= anchor.u1Hi(); u1++) {
                long maxQ = ((1L << 31) - 1L - u1) / bound;
                for (long q = 0; q <= maxQ; q++) {
                    long s1 = (((long) u1 + q * bound) << 17) | s1Low17;
                    long s2 = (s1 * LCG_MULT + LCG_ADD) & MASK_48;
                    int u2 = (int) ((s2 >>> 17) % bound);
                    if (((u1 + u2) >>> 1) != anchor.dx()) continue;

                    long s3 = (s1 * M2 + A2) & MASK_48;
                    long s4 = (s3 * LCG_MULT + LCG_ADD) & MASK_48;
                    int u3 = (int) ((s3 >>> 17) % bound);
                    int u4 = (int) ((s4 >>> 17) % bound);
                    if (((u3 + u4) >>> 1) != anchor.dz()) continue;

                    long s0 = ((s1 - LCG_ADD) * LCG_MULT_INV48) & MASK_48;
                    long seed48 = ((s0 ^ LCG_MULT) - anchor.mixConst()) & MASK_48;

                    boolean allMatch = true;
                    for (TriReg r : others) {
                        long st0 = ((seed48 + r.mixConst()) ^ LCG_MULT) & MASK_48;
                        long st1 = (st0 * LCG_MULT + LCG_ADD) & MASK_48;
                        long st2 = (st0 * M2 + A2) & MASK_48;
                        int ux = (int) ((((st1 >>> 17) % bound) + ((st2 >>> 17) % bound)) >>> 1);
                        if (ux != r.dx()) {
                            allMatch = false;
                            break;
                        }
                        long st3 = (st0 * M3 + A3) & MASK_48;
                        long st4 = (st0 * M4 + A4) & MASK_48;
                        int uz = (int) ((((st3 >>> 17) % bound) + ((st4 >>> 17) % bound)) >>> 1);
                        if (uz != r.dz()) {
                            allMatch = false;
                            break;
                        }
                    }
                    if (!allMatch) continue;

                    // Exact rejection-sampling verification
                    boolean exactOk = true;
                    for (TriReg r : regs) {
                        var exp = CustomWorldgenSeedCracker.exactTriangularOffset(seed48, r.rx(), r.rz(), 0, bound);
                        if (exp.dx() != r.dx() || exp.dz() != r.dz()) {
                            exactOk = false;
                            break;
                        }
                    }
                    if (exactOk) hits.add(seed48);
                }
            }
        }
        return List.copyOf(hits);
    }

    // ========================================================================
    // 3. Unsalted End 10-Pillar Fisher-Yates Seed Extractor
    // ========================================================================

    public static int[] expectedEndPillarHeightsFrom16Bit(int pillarSeed16) {
        int[] arr = new int[10];
        for (int i = 0; i < 10; i++) arr[i] = 76 + i * 3;
        long[] st = new long[]{((pillarSeed16 & 0xFFFFL) ^ LCG_MULT) & MASK_48};
        for (int i = 10; i > 1; i--) {
            int j = lcgNextInt(st, i);
            int tmp = arr[i - 1];
            arr[i - 1] = arr[j];
            arr[j] = tmp;
        }
        return arr;
    }

    public static List<Integer> recoverMatchingPillarSeeds16(int[] observedHeights10) {
        if (observedHeights10 == null || observedHeights10.length != 10) {
            throw new IllegalArgumentException("Exactly 10 End Pillar heights [76..103] required");
        }
        List<Integer> matches = new ArrayList<>();
        for (int ps = 0; ps < (1 << 16); ps++) {
            if (java.util.Arrays.equals(expectedEndPillarHeightsFrom16Bit(ps), observedHeights10)) {
                matches.add(ps);
            }
        }
        return List.copyOf(matches);
    }

    private static int lcgNextInt(long[] st, int bound) {
        if ((bound & (bound - 1)) == 0) {
            st[0] = (st[0] * LCG_MULT + LCG_ADD) & MASK_48;
            return (int) (((long) bound * (st[0] >>> 17)) >>> 31);
        }
        int mask = bound - 1;
        while (true) {
            st[0] = (st[0] * LCG_MULT + LCG_ADD) & MASK_48;
            int bits = (int) (st[0] >>> 17);
            int val = bits % bound;
            if (bits - val + mask >= 0) return val;
        }
    }

    // ========================================================================
    // 4. Offline Multi-Spawner (Double/Triple Spawner <=15.5m AFK Sphere) Radar
    // ========================================================================

    public static List<MultiSpawnerHotspot> findMultiSpawnerAfkHotspotsOffline(
            long crackedWorldSeed64,
            int centerBlockX,
            int centerBlockZ,
            int chunkRadius,
            double maxActivationRadius
    ) {
        int cCx = centerBlockX >> 4;
        int cCz = centerBlockZ >> 4;
        Map<Long, List<SpawnerCoord>> byChunk = new LinkedHashMap<>();

        for (int cx = cCx - chunkRadius; cx <= cCx + chunkRadius; cx++) {
            for (int cz = cCz - chunkRadius; cz <= cCz + chunkRadius; cz++) {
                List<SpawnerCoord> pts = candidateDungeonAttemptsInChunk(crackedWorldSeed64, cx, cz);
                if (!pts.isEmpty()) {
                    byChunk.put((((long) cx) << 32) | (cz & 0xFFFF_FFFFL), pts);
                }
            }
        }

        double maxPairDist = 2.0 * maxActivationRadius;
        List<MultiSpawnerHotspot> hotspots = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (Map.Entry<Long, List<SpawnerCoord>> kv : byChunk.entrySet()) {
            int cx = (int) (kv.getKey() >> 32);
            int cz = (int) kv.getKey().longValue();
            List<SpawnerCoord> local = new ArrayList<>();
            for (int ncx = cx - 1; ncx <= cx + 1; ncx++) {
                for (int ncz = cz - 1; ncz <= cz + 1; ncz++) {
                    long nk = (((long) ncx) << 32) | (ncz & 0xFFFF_FFFFL);
                    List<SpawnerCoord> sub = byChunk.get(nk);
                    if (sub != null) local.addAll(sub);
                }
            }
            if (local.size() < 2) continue;

            for (int i = 0; i < local.size(); i++) {
                List<SpawnerCoord> cluster = new ArrayList<>();
                cluster.add(local.get(i));
                for (int j = 0; j < local.size(); j++) {
                    if (i == j) continue;
                    SpawnerCoord cand = local.get(j);
                    boolean closeAll = true;
                    for (SpawnerCoord p : cluster) {
                        if (dist3D(cand.x(), cand.y(), cand.z(), p.x(), p.y(), p.z()) > maxPairDist) {
                            closeAll = false;
                            break;
                        }
                    }
                    if (closeAll) cluster.add(cand);
                }
                if (cluster.size() >= 2) {
                    cluster.sort(Comparator.comparingInt(SpawnerCoord::x)
                            .thenComparingInt(SpawnerCoord::y)
                            .thenComparingInt(SpawnerCoord::z));
                    String sig = cluster.toString();
                    if (!seen.add(sig)) continue;

                    double mx = 0, my = 0, mz = 0;
                    for (SpawnerCoord p : cluster) {
                        mx += p.x(); my += p.y(); mz += p.z();
                    }
                    mx /= cluster.size(); my /= cluster.size(); mz /= cluster.size();
                    double maxR = 0.0;
                    for (SpawnerCoord p : cluster) {
                        maxR = Math.max(maxR, dist3D(mx, my, mz, p.x(), p.y(), p.z()));
                    }
                    if (maxR <= maxActivationRadius) {
                        hotspots.add(new MultiSpawnerHotspot(
                                cluster.size(),
                                Math.round(mx * 10.0) / 10.0,
                                Math.round(my * 10.0) / 10.0,
                                Math.round(mz * 10.0) / 10.0,
                                Math.round(maxR * 100.0) / 100.0,
                                cluster
                        ));
                    }
                }
            }
        }

        hotspots.sort(Comparator.comparingInt(MultiSpawnerHotspot::clusterSize).reversed()
                .thenComparingDouble(MultiSpawnerHotspot::maxRadiusToSpawner));
        return List.copyOf(hotspots.subList(0, Math.min(10, hotspots.size())));
    }

    private static List<SpawnerCoord> candidateDungeonAttemptsInChunk(long worldSeed64, int chunkX, int chunkZ) {
        long[] base = initXoroshiro(worldSeed64);
        long mulA = xoroNextLong(base) | 1L;
        long mulB = xoroNextLong(base) | 1L;
        long bx = (long) chunkX * 16L;
        long bz = (long) chunkZ * 16L;
        long popSeed = ((bx * mulA) + (bz * mulB)) ^ worldSeed64;

        List<SpawnerCoord> out = new ArrayList<>();
        long[] rngDeep = initXoroshiro(popSeed + 30000L);
        for (int i = 0; i < 4; i++) {
            int dx = xoroNextInt(rngDeep, 16);
            int dz = xoroNextInt(rngDeep, 16);
            int y = -64 + xoroNextInt(rngDeep, 65);
            if ((xoroNextLong(rngDeep) & 7L) == 0L) {
                out.add(new SpawnerCoord((int) bx + dx, y, (int) bz + dz));
            }
        }

        long[] rngStd = initXoroshiro(popSeed + 30001L);
        for (int i = 0; i < 8; i++) {
            int dx = xoroNextInt(rngStd, 16);
            int dz = xoroNextInt(rngStd, 16);
            int y = xoroNextInt(rngStd, 128);
            if ((xoroNextLong(rngStd) & 7L) == 0L) {
                out.add(new SpawnerCoord((int) bx + dx, y, (int) bz + dz));
            }
        }
        return out;
    }

    private static long[] initXoroshiro(long seed64) {
        long unmixedLo = seed64 ^ SILVER_RATIO_64;
        long unmixedHi = unmixedLo + GOLDEN_RATIO_64;
        long s0 = staffordMix13(unmixedLo);
        long s1 = staffordMix13(unmixedHi);
        if ((s0 | s1) == 0L) {
            s0 = GOLDEN_RATIO_64;
            s1 = SILVER_RATIO_64;
        }
        return new long[]{s0, s1};
    }

    private static long xoroNextLong(long[] st) {
        long s0 = st[0], s1 = st[1];
        long res = Long.rotateLeft(s0 + s1, 17) + s0;
        s1 ^= s0;
        st[0] = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21);
        st[1] = Long.rotateLeft(s1, 28);
        return res;
    }

    private static int xoroNextInt(long[] st, int bound) {
        long r = xoroNextLong(st) & 0xFFFF_FFFFL;
        long m = r * bound;
        long low = m & 0xFFFF_FFFFL;
        if (low < bound) {
            long thresh = Integer.toUnsignedLong(-bound) % bound;
            while (low < thresh) {
                r = xoroNextLong(st) & 0xFFFF_FFFFL;
                m = r * bound;
                low = m & 0xFFFF_FFFFL;
            }
        }
        return (int) (m >>> 32);
    }

    private static double dist3D(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2, dy = y1 - y2, dz = z1 - z2;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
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
}
