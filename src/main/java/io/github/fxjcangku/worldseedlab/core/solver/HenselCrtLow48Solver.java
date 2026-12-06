package io.github.fxjcangku.worldseedlab.core.solver;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * P46 Self Developed 2 adic Hensel Bit Lifting and Chinese Remainder Theorem
 * Anchor Region Affine Inverse Stride Low 48 Seed Solver
 */
public final class HenselCrtLow48Solver {

    public static final long MASK_48 = (1L << 48) - 1L;
    public static final long LCG_MULT = 0x5DEECE66DL;
    public static final long LCG_ADD = 0xBL;
    public static final long REGION_X_MULT = 341873128712L;
    public static final long REGION_Z_MULT = 132897987541L;

    public static final long PARASITIC_DELTA_BOUND24 = 0x1758_0000_0000L;

    private HenselCrtLow48Solver() {}

    public enum SplitRole {
        FIT,
        HOLDOUT
    }

    public enum Completion {
        EXACT_FULL48_COMPLETED,
        ZERO_REJECTION_UNSAT_REQUIRES_FULL_SMT_FALLBACK,
        RESULT_CAP_REACHED,
        TIME_BUDGET_EXCEEDED,
        CANCELLED
    }

    public record OffsetPair(int dx, int dz) {
        public OffsetPair {
            if (dx < 0 || dz < 0) {
                throw new IllegalArgumentException("Negative structure offset " + dx + " " + dz);
            }
        }
    }

    public record RegionConstraint(
            String structureId,
            int regionX,
            int regionZ,
            List<OffsetPair> allowedOffsets,
            SplitRole role
    ) {
        public RegionConstraint {
            Objects.requireNonNull(structureId, "structureId");
            Objects.requireNonNull(allowedOffsets, "allowedOffsets");
            Objects.requireNonNull(role, "role");
            if (structureId.isBlank() || allowedOffsets.isEmpty() || allowedOffsets.size() > 256) {
                throw new IllegalArgumentException("Invalid RegionConstraint parameters");
            }
            allowedOffsets = List.copyOf(allowedOffsets);
        }
    }

    public record Spec(String structureId, int spacing, int separation, int salt) {
        public Spec {
            Objects.requireNonNull(structureId, "structureId");
            if (spacing <= separation || separation < 0) {
                throw new IllegalArgumentException("Invalid spacing or separation");
            }
        }

        public int bound() {
            return spacing - separation;
        }
    }

    public record VerifiedCandidate(long seedLow48, int fitMatches, int holdoutMatches) {
        public String hex12() {
            return "%012x".formatted(seedLow48 & MASK_48);
        }
    }

    public record IdentifiabilityBound(double effectiveBits, int trappedLowBitCap, double expectedCollisions48) {}

    public record SolveReport(
            Completion completion,
            int lowBitDepth,
            int survivingLowPrefixes,
            String anchorStructure,
            int anchorOddModulus,
            long evaluatedStrides,
            long holdoutRejected,
            List<VerifiedCandidate> candidates
    ) {
        public SolveReport {
            candidates = List.copyOf(candidates);
        }
    }

    public static long regionMixer(int regionX, int regionZ, int salt) {
        return ((long) regionX * REGION_X_MULT + (long) regionZ * REGION_Z_MULT + (long) salt) & MASK_48;
    }

    public static OffsetPair exactOffset(long seed48, int regionX, int regionZ, Spec spec) {
        long mixed = ((seed48 & MASK_48) + regionMixer(regionX, regionZ, spec.salt())) & MASK_48;
        long state = (mixed ^ LCG_MULT) & MASK_48;
        int bound = spec.bound();
        int dx = nextInt(state, bound);
        state = advanceForNextInt(state, bound);
        int dz = nextInt(state, bound);
        return new OffsetPair(dx, dz);
    }

    private static int nextInt(long startState, int bound) {
        long s = startState;
        if ((bound & (bound - 1)) == 0) {
            s = (s * LCG_MULT + LCG_ADD) & MASK_48;
            int bits = (int) (s >>> 17);
            return (int) ((bound * (long) bits) >> 31);
        }
        int mask = bound - 1;
        while (true) {
            s = (s * LCG_MULT + LCG_ADD) & MASK_48;
            int bits = (int) (s >>> 17);
            int val = bits % bound;
            if (bits - val + mask >= 0) {
                return val;
            }
        }
    }

    private static long advanceForNextInt(long startState, int bound) {
        long s = startState;
        if ((bound & (bound - 1)) == 0) {
            return (s * LCG_MULT + LCG_ADD) & MASK_48;
        }
        int mask = bound - 1;
        while (true) {
            s = (s * LCG_MULT + LCG_ADD) & MASK_48;
            int bits = (int) (s >>> 17);
            int val = bits % bound;
            if (bits - val + mask >= 0) {
                return s;
            }
        }
    }

    public static List<Long> enumerateBound24ParasiticTwins(long seed48) {
        Set<Long> set = new HashSet<>();
        for (int m = -8; m <= 8; m++) {
            set.add((seed48 + (long) m * PARASITIC_DELTA_BOUND24) & MASK_48);
        }
        return set.stream().sorted().toList();
    }

    public static IdentifiabilityBound computeEffectiveEntropy(Map<String, Spec> specs, List<RegionConstraint> fitObs) {
        int vMax = 0;
        double lowBits = 0.0;
        double upperBits = 0.0;
        for (RegionConstraint c : fitObs) {
            Spec sp = Objects.requireNonNull(specs.get(c.structureId()));
            int b = sp.bound();
            double loss = Math.log(Math.max(1, c.allowedOffsets().size())) / Math.log(2.0);
            if ((b & (b - 1)) == 0) {
                upperBits += Math.max(0.0, 2.0 * (Math.log(b) / Math.log(2.0)) - loss);
            } else {
                int v = Integer.numberOfTrailingZeros(b);
                int mOdd = b >>> v;
                vMax = Math.max(vMax, v);
                lowBits += 2.0 * v;
                upperBits += Math.max(0.0, 2.0 * (Math.log(mOdd) / Math.log(2.0)) - loss);
            }
        }
        int cap = vMax > 0 ? (17 + vMax) : 0;
        double total = Math.min((double) cap, lowBits) + upperBits;
        double collisions = Math.pow(2.0, Math.max(0.0, 48.0 - total));
        return new IdentifiabilityBound(total, cap, collisions);
    }

    public static long[] liftLowBits(Map<String, Spec> specs, List<RegionConstraint> fitConstraints) {
        int vMax = 0;
        for (RegionConstraint c : fitConstraints) {
            int b = Objects.requireNonNull(specs.get(c.structureId())).bound();
            if ((b & (b - 1)) != 0) {
                vMax = Math.max(vMax, Integer.numberOfTrailingZeros(b));
            }
        }
        long[] current = new long[1 << 17];
        for (int i = 0; i < current.length; i++) {
            current[i] = i;
        }
        if (vMax == 0) {
            return current;
        }
        for (int level = 1; level <= vMax; level++) {
            int bitPos = 16 + level;
            long bitMask = (1L << (bitPos + 1)) - 1L;
            int subMod = 1 << level;
            int subMask = subMod - 1;
            long highBit = 1L << bitPos;

            long[] expanded = new long[current.length * 2];
            System.arraycopy(current, 0, expanded, 0, current.length);
            for (int i = 0; i < current.length; i++) {
                expanded[current.length + i] = current[i] | highBit;
            }
            current = expanded;

            for (RegionConstraint c : fitConstraints) {
                if (current.length == 0) break;
                Spec sp = specs.get(c.structureId());
                int b = sp.bound();
                if ((b & (b - 1)) == 0) continue;
                int v = Integer.numberOfTrailingZeros(b);
                if (v < level) continue;

                boolean[] lut = new boolean[subMod * subMod];
                int distinct = 0;
                for (OffsetPair p : c.allowedOffsets()) {
                    int idx = (p.dx() & subMask) * subMod + (p.dz() & subMask);
                    if (!lut[idx]) {
                        lut[idx] = true;
                        distinct++;
                    }
                }
                if (distinct >= subMod * subMod) continue;

                long mix = regionMixer(c.regionX(), c.regionZ(), sp.salt()) & bitMask;
                long multMasked = LCG_MULT & bitMask;
                long[] filtered = new long[current.length];
                int write = 0;
                for (long cand : current) {
                    long s0 = ((cand + mix) ^ multMasked) & bitMask;
                    long s1 = (s0 * LCG_MULT + LCG_ADD) & bitMask;
                    long s2 = (s1 * LCG_MULT + LCG_ADD) & bitMask;
                    int rx = (int) ((s1 >>> 17) & subMask);
                    int rz = (int) ((s2 >>> 17) & subMask);
                    if (lut[rx * subMod + rz]) {
                        filtered[write++] = cand;
                    }
                }
                long[] trimmed = new long[write];
                System.arraycopy(filtered, 0, trimmed, 0, write);
                current = trimmed;
            }
        }
        return current;
    }

    public static SolveReport solveFull48(
            Map<String, Spec> specs,
            List<RegionConstraint> observations,
            int maxResults,
            long timeoutMillis,
            BooleanSupplier cancelled
    ) {
        Objects.requireNonNull(specs, "specs");
        Objects.requireNonNull(observations, "observations");
        Objects.requireNonNull(cancelled, "cancelled");
        if (maxResults < 1 || maxResults > 65536) {
            throw new IllegalArgumentException("maxResults out of bounds");
        }
        long startNanos = System.nanoTime();
        List<RegionConstraint> fitObs = observations.stream().filter(c -> c.role() == SplitRole.FIT).toList();
        List<RegionConstraint> holdoutObs = observations.stream().filter(c -> c.role() == SplitRole.HOLDOUT).toList();
        if (fitObs.size() < 2) {
            throw new IllegalArgumentException("At least 2 FIT constraints required");
        }

        int vMax = 0;
        for (RegionConstraint c : fitObs) {
            int b = Objects.requireNonNull(specs.get(c.structureId())).bound();
            if ((b & (b - 1)) != 0) {
                vMax = Math.max(vMax, Integer.numberOfTrailingZeros(b));
            }
        }
        int kBits = 17 + vMax;
        long[] lowPrefixes = liftLowBits(specs, fitObs);

        int upperBits = 48 - kBits;
        long upperSpace = 1L << upperBits;
        long upperMask = upperSpace - 1L;
        long lowMask = (1L << kBits) - 1L;

        int bestAnchorIdx = 0;
        double bestScore = -1.0;
        for (int i = 0; i < fitObs.size(); i++) {
            RegionConstraint c = fitObs.get(i);
            int b = specs.get(c.structureId()).bound();
            if ((b & (b - 1)) == 0) continue;
            int mOdd = b >>> Integer.numberOfTrailingZeros(b);
            double score = ((double) mOdd * mOdd) / Math.max(1, c.allowedOffsets().size());
            if (score > bestScore) {
                bestScore = score;
                bestAnchorIdx = i;
            }
        }

        RegionConstraint anchor = fitObs.get(bestAnchorIdx);
        Spec anchorSpec = specs.get(anchor.structureId());
        int anchorBound = anchorSpec.bound();
        boolean anchorPow2 = (anchorBound & (anchorBound - 1)) == 0;
        int v0 = anchorPow2 ? 0 : Integer.numberOfTrailingZeros(anchorBound);
        int v0Mask = (1 << v0) - 1;
        int m0 = anchorPow2 ? 1 : (anchorBound >>> v0);
        long anchorMix = regionMixer(anchor.regionX(), anchor.regionZ(), anchorSpec.salt());

        List<RegionConstraint> otherFit = new ArrayList<>();
        for (int i = 0; i < fitObs.size(); i++) {
            if (i != bestAnchorIdx) otherFit.add(fitObs.get(i));
        }
        otherFit.sort(Comparator.comparingDouble(c -> {
            int b = specs.get(c.structureId()).bound();
            return (double) c.allowedOffsets().size() / ((double) b * b);
        }));

        int otherCount = otherFit.size();
        long[] otherMix = new long[otherCount];
        int[] otherBound = new int[otherCount];
        boolean[] otherPow2 = new boolean[otherCount];
        int[] otherSingleDx = new int[otherCount];
        int[] otherSingleDz = new int[otherCount];
        OffsetPair[][] otherAllowed = new OffsetPair[otherCount][];
        for (int i = 0; i < otherCount; i++) {
            RegionConstraint c = otherFit.get(i);
            Spec sp = specs.get(c.structureId());
            int bnd = sp.bound();
            otherMix[i] = regionMixer(c.regionX(), c.regionZ(), sp.salt());
            otherBound[i] = bnd;
            otherPow2[i] = (bnd & (bnd - 1)) == 0;
            List<OffsetPair> allowed = c.allowedOffsets();
            if (allowed.size() == 1) {
                OffsetPair only = allowed.getFirst();
                otherSingleDx[i] = only.dx();
                otherSingleDz[i] = only.dz();
                otherAllowed[i] = null;
            } else {
                otherSingleDx[i] = -1;
                otherSingleDz[i] = -1;
                otherAllowed[i] = allowed.toArray(OffsetPair[]::new);
            }
        }

        long aInvUpper = BigInteger.valueOf(LCG_MULT)
                .modInverse(BigInteger.ONE.shiftLeft(upperBits))
                .longValue() & upperMask;
        int shiftBits = kBits - 17;
        int shiftFactor = 1 << shiftBits;
        int shiftInvModM0 = m0 > 1
                ? BigInteger.valueOf(shiftFactor).modInverse(BigInteger.valueOf(m0)).intValue()
                : 1;
        long aHigh = (LCG_MULT >>> kBits) & upperMask;
        long aLow = LCG_MULT & lowMask;
        long stepY2 = (LCG_MULT * m0) & upperMask;

        Map<Long, VerifiedCandidate> verified = new LinkedHashMap<>();
        long evaluatedStrides = 0L;
        long holdoutRejected = 0L;
        Completion stopReason = null;

        outer:
        for (long lowVal : lowPrefixes) {
            long lowSum0 = lowVal + (anchorMix & lowMask);
            long xLow = lowSum0 & lowMask;
            long carry0 = lowSum0 >>> kBits;
            long m0HighPlusCarry = ((anchorMix >>> kBits) + carry0) & upperMask;

            long s0Low = xLow ^ aLow;
            long base1 = (LCG_MULT * s0Low + LCG_ADD) & MASK_48;
            long b1Base = (base1 >>> kBits) & upperMask;
            int r1 = (int) ((base1 >>> 17) & (shiftFactor - 1));

            long base2 = (LCG_MULT * (base1 & lowMask) + LCG_ADD) & MASK_48;
            long b2Base = (base2 >>> kBits) & upperMask;
            int r2 = (int) ((base2 >>> 17) & (shiftFactor - 1));

            for (OffsetPair target0 : anchor.allowedOffsets()) {
                int targetDx = target0.dx();
                int targetDz = target0.dz();
                if (!anchorPow2 && (((r1 ^ targetDx) & v0Mask) != 0 || ((r2 ^ targetDz) & v0Mask) != 0)) {
                    continue;
                }
                int y1Rem = m0 > 1 ? Math.floorMod((targetDx - r1) * shiftInvModM0, m0) : 0;
                int y2Rem = m0 > 1 ? Math.floorMod((targetDz - r2) * shiftInvModM0, m0) : 0;
                long y2 = (b2Base + LCG_MULT * y1Rem) & upperMask;

                for (long y1 = y1Rem; y1 < upperSpace; y1 += m0, y2 = (y2 + stepY2) & upperMask) {
                    if ((evaluatedStrides++ & 0xFFFF) == 0) {
                        if (cancelled.getAsBoolean()) {
                            stopReason = Completion.CANCELLED;
                            break outer;
                        }
                        if (timeoutMillis > 0 && (System.nanoTime() - startNanos) / 1_000_000L > timeoutMillis) {
                            stopReason = Completion.TIME_BUDGET_EXCEEDED;
                            break outer;
                        }
                    }

                    if (m0 > 1 && (((int) y2) % m0) != y2Rem) {
                        continue;
                    }
                    int bits1 = (int) ((y1 << shiftBits) | r1);
                    int bits2 = (int) ((y2 << shiftBits) | r2);
                    int dx0 = anchorPow2
                            ? (int) (((long) anchorBound * bits1) >> 31)
                            : (bits1 % anchorBound);
                    if (dx0 != targetDx) continue;
                    int dz0 = anchorPow2
                            ? (int) (((long) anchorBound * bits2) >> 31)
                            : (bits2 % anchorBound);
                    if (dz0 != targetDz) continue;

                    long w = ((y1 - b1Base) * aInvUpper) & upperMask;
                    long uXor = w ^ aHigh;
                    long u = (uXor - m0HighPlusCarry) & upperMask;
                    long seed48 = lowVal | (u << kBits);

                    if (!matchesAllFastPrecompiled(
                            seed48, otherCount, otherMix, otherBound, otherPow2,
                            otherSingleDx, otherSingleDz, otherAllowed)) {
                        continue;
                    }
                    if (verified.containsKey(seed48)) {
                        continue;
                    }
                    if (!matchesAllExact(seed48, fitObs, specs)) {
                        continue;
                    }
                    if (!matchesAllExact(seed48, holdoutObs, specs)) {
                        holdoutRejected++;
                        continue;
                    }
                    verified.put(seed48, new VerifiedCandidate(seed48, fitObs.size(), holdoutObs.size()));
                    if (verified.size() >= maxResults) {
                        stopReason = Completion.RESULT_CAP_REACHED;
                        break outer;
                    }
                }
            }
        }

        List<VerifiedCandidate> sorted = verified.values().stream()
                .sorted(Comparator.comparingLong(VerifiedCandidate::seedLow48))
                .toList();
        Completion finalStatus = stopReason != null
                ? stopReason
                : (sorted.isEmpty()
                        ? Completion.ZERO_REJECTION_UNSAT_REQUIRES_FULL_SMT_FALLBACK
                        : Completion.EXACT_FULL48_COMPLETED);

        return new SolveReport(
                finalStatus,
                kBits,
                lowPrefixes.length,
                anchor.structureId(),
                m0,
                evaluatedStrides,
                holdoutRejected,
                sorted
        );
    }

    private static boolean matchesAllFastPrecompiled(
            long seed48,
            int count,
            long[] mixArr,
            int[] boundArr,
            boolean[] pow2Arr,
            int[] singleDxArr,
            int[] singleDzArr,
            OffsetPair[][] allowedArr
    ) {
        for (int i = 0; i < count; i++) {
            long s0 = ((seed48 + mixArr[i]) ^ LCG_MULT) & MASK_48;
            long s1 = (s0 * LCG_MULT + LCG_ADD) & MASK_48;
            int b1 = (int) (s1 >>> 17);
            int bnd = boundArr[i];
            boolean pow2 = pow2Arr[i];
            int dx = pow2 ? (int) (((long) bnd * b1) >> 31) : (b1 % bnd);
            int singleDx = singleDxArr[i];
            if (singleDx >= 0) {
                if (dx != singleDx) return false;
                long s2 = (s1 * LCG_MULT + LCG_ADD) & MASK_48;
                int b2 = (int) (s2 >>> 17);
                int dz = pow2 ? (int) (((long) bnd * b2) >> 31) : (b2 % bnd);
                if (dz != singleDzArr[i]) return false;
            } else {
                long s2 = (s1 * LCG_MULT + LCG_ADD) & MASK_48;
                int b2 = (int) (s2 >>> 17);
                int dz = pow2 ? (int) (((long) bnd * b2) >> 31) : (b2 % bnd);
                boolean hit = false;
                for (OffsetPair p : allowedArr[i]) {
                    if (p.dx() == dx && p.dz() == dz) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) return false;
            }
        }
        return true;
    }

    private static boolean matchesAllExact(long seed48, List<RegionConstraint> list, Map<String, Spec> specs) {
        for (RegionConstraint c : list) {
            OffsetPair actual = exactOffset(seed48, c.regionX(), c.regionZ(), specs.get(c.structureId()));
            if (!c.allowedOffsets().contains(actual)) {
                return false;
            }
        }
        return true;
    }
}
