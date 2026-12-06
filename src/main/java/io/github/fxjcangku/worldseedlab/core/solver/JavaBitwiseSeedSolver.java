package io.github.fxjcangku.worldseedlab.core.solver;

import io.github.fxjcangku.worldseedlab.core.compatibility.StructureObservation.ChunkBounds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * 零外部依赖的纯 Java 低 48 位结构种子代数位级剪枝求解器，及 Z3/Java 双引擎自动回退适配器。
 */
public final class JavaBitwiseSeedSolver {
    private static final long MASK48 = LegacyLcg48.MASK;
    private static final long MASK28 = (1L << 28) - 1;
    private static final long MASK20 = (1L << 20) - 1;
    private static final long MULT = LegacyLcg48.MULTIPLIER;
    private static final long ADD = LegacyLcg48.ADDEND;
    private static final long INV_MULT_28 = 0xBCB1365L;
    private static final long REGION_MULT_X = 341873128712L;
    private static final long REGION_MULT_Z = 132897987541L;
    private static final long DIRECT_SCAN_THRESHOLD = 4_000_000L;

    private JavaBitwiseSeedSolver() {}

    public static SeedRecoveryService.Low48Backend fallbackIfUnavailable(
            SeedRecoveryService.Low48Backend primary
    ) {
        Objects.requireNonNull(primary);
        return input -> {
            LocalSmtSeedSolver.Outcome first = primary.search(input);
            if (first.status() == LocalSmtSeedSolver.Status.BACKEND_UNAVAILABLE) {
                return search(input, () -> false);
            }
            return first;
        };
    }

    public static LocalSmtSeedSolver.Outcome search(SolverResearchInput input) {
        return search(input, () -> false);
    }

    public static LocalSmtSeedSolver.Outcome search(
            SolverResearchInput input,
            BooleanSupplier cancelled
    ) {
        Objects.requireNonNull(input);
        Objects.requireNonNull(cancelled);
        SymbolicRandomSpread.validateEvidence(input);

        Map<String, RandomSpreadSpec> models = input.models();
        List<BoundConstraint> fitList = new ArrayList<>();
        List<BoundConstraint> holdoutList = new ArrayList<>();
        for (StartPlacementConstraint c : input.constraints()) {
            RandomSpreadSpec spec = models.get(c.structureSetId());
            if (spec == null) {
                throw new IllegalArgumentException("missing structure model: " + c.structureSetId());
            }
            BoundConstraint item = BoundConstraint.compile(c, spec);
            if (c.split() == StartPlacementConstraint.Split.FIT) {
                fitList.add(item);
            } else {
                holdoutList.add(item);
            }
        }
        fitList.sort(Comparator
                .comparing((BoundConstraint b) -> !b.exactLinearAnchor)
                .thenComparing(Comparator.comparingInt((BoundConstraint b) -> b.spec.offsetBound()).reversed()));

        CandidateSeedSearch.SearchWindow window = input.searchWindow();
        long span = window.endExclusive() - window.startInclusive();
        if (span <= DIRECT_SCAN_THRESHOLD) {
            return directWindowScan(window, fitList, holdoutList, cancelled);
        }
        return algebraicBitwiseSearch(window, fitList, holdoutList, cancelled);
    }

    private static LocalSmtSeedSolver.Outcome directWindowScan(
            CandidateSeedSearch.SearchWindow window,
            List<BoundConstraint> fitList,
            List<BoundConstraint> holdoutList,
            BooleanSupplier cancelled
    ) {
        long deadline = System.nanoTime() + Math.max(1L, window.timeoutMillis()) * 1_000_000L;
        int maxResults = window.maximumResults();
        long maxEvals = window.maximumEvaluations();
        long evals = 0;
        long rejectedByHoldout = 0;
        List<LocalSmtSeedSolver.VerifiedLow48> verified = new ArrayList<>();

        for (long seed = window.startInclusive(); seed < window.endExclusive(); seed++) {
            if ((evals & 0x3FFL) == 0) {
                if (cancelled.getAsBoolean()) {
                    return new LocalSmtSeedSolver.Outcome(
                            LocalSmtSeedSolver.Status.CANCELLED, 1, rejectedByHoldout, 0,
                            List.copyOf(verified), "纯Java窗口求解已取消", false);
                }
                if (System.nanoTime() >= deadline || evals >= maxEvals) {
                    return new LocalSmtSeedSolver.Outcome(
                            LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, 1, rejectedByHoldout, 0,
                            List.copyOf(verified), "纯Java窗口求解达到预算上限", false);
                }
            }
            evals++;
            if (!matchesAll(seed, fitList)) continue;
            int holdoutPassed = countMatches(seed, holdoutList);
            if (holdoutPassed < holdoutList.size()) {
                rejectedByHoldout++;
                continue;
            }
            verified.add(new LocalSmtSeedSolver.VerifiedLow48(seed, fitList.size(), holdoutPassed));
            if (verified.size() >= maxResults) {
                return new LocalSmtSeedSolver.Outcome(
                        LocalSmtSeedSolver.Status.RESULT_CAP, 1, rejectedByHoldout, 0,
                        List.copyOf(verified), "纯Java窗口求解达到候选数量上限", false);
            }
        }
        return new LocalSmtSeedSolver.Outcome(
                LocalSmtSeedSolver.Status.BOUNDED_MODEL_EXHAUSTED, 1, rejectedByHoldout, 0,
                List.copyOf(verified), "纯Java窗口精确扫描已完成全部候选核验", false);
    }

    private static LocalSmtSeedSolver.Outcome algebraicBitwiseSearch(
            CandidateSeedSearch.SearchWindow window,
            List<BoundConstraint> fitList,
            List<BoundConstraint> holdoutList,
            BooleanSupplier cancelled
    ) {
        long deadline = System.nanoTime() + Math.max(1L, window.timeoutMillis()) * 1_000_000L;
        int maxResults = window.maximumResults();

        List<BoundConstraint> low20Filters = new ArrayList<>();
        boolean nonPowerOfTwoPrune = false;
        for (BoundConstraint bc : fitList) {
            if (bc.low20BitCount > 0) {
                low20Filters.add(bc);
                int b = bc.spec.offsetBound();
                if ((b & -b) != b) {
                    nonPowerOfTwoPrune = true;
                }
            }
        }

        int[] survivingLow20 = new int[1 << 16];
        int survivingCount = 0;
        for (int low20 = 0; low20 < (1 << 20); low20++) {
            if ((low20 & 0x3FFF) == 0 && cancelled.getAsBoolean()) {
                return new LocalSmtSeedSolver.Outcome(
                        LocalSmtSeedSolver.Status.CANCELLED, 1, 0, 0,
                        List.of(), "纯Java低20位剪枝阶段已取消", nonPowerOfTwoPrune);
            }
            boolean ok = true;
            for (int i = 0; i < low20Filters.size(); i++) {
                if (!low20Filters.get(i).matchesLow20(low20)) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                if (survivingCount == survivingLow20.length) {
                    int[] grown = new int[survivingLow20.length * 2];
                    System.arraycopy(survivingLow20, 0, grown, 0, survivingCount);
                    survivingLow20 = grown;
                }
                survivingLow20[survivingCount++] = low20;
            }
        }

        BoundConstraint anchor = fitList.getFirst();
        boolean useAnchorStride = anchor.exactLinearAnchor && anchor.oddStride > 1;
        if (useAnchorStride && ((anchor.spec.offsetBound() & -anchor.spec.offsetBound()) != anchor.spec.offsetBound())) {
            nonPowerOfTwoPrune = true;
        }

        List<LocalSmtSeedSolver.VerifiedLow48> verified = new ArrayList<>();
        long rejectedByHoldout = 0;
        long rejectedByExact = 0;
        long multHi28 = (MULT >>> 20) & MASK28;

        for (int idx = 0; idx < survivingCount; idx++) {
            long low20 = survivingLow20[idx] & MASK20;
            if (useAnchorStride) {
                long mixer0 = anchor.singleRegionMixer;
                long uLowSum = low20 + (mixer0 & MASK20);
                long carry0 = uLowSum >>> 20;
                long start0Low20 = (uLowSum & MASK20) ^ (MULT & MASK20);
                long base1 = (start0Low20 * MULT + ADD) & MASK48;
                long mixerHi28 = (mixer0 >>> 20) & MASK28;

                long wSplit = base1 == 0 ? (1L << 28) : (((1L << 48) - base1 + MASK20) >>> 20);
                long segMid = Math.min(wSplit, 1L << 28);
                int odd = anchor.oddStride;
                int inv8 = anchor.inv8ModOdd;
                int targetOx = anchor.exactOffsetX;

                for (int seg = 0; seg < 2; seg++) {
                    long segStart = seg == 0 ? 0L : segMid;
                    long segEnd = seg == 0 ? segMid : (1L << 28);
                    if (segStart >= segEnd) continue;
                    long wrapSub = seg == 0 ? 0L : (1L << 48);
                    long constShift = (base1 - wrapSub) >> 17;
                    int rem = Math.floorMod(Math.floorMod((long) targetOx - constShift, odd) * inv8, odd);
                    long firstW = segStart + Math.floorMod(rem - Math.floorMod(segStart, odd), odd);

                    long checkTick = 0;
                    for (long w = firstW; w < segEnd; w += odd) {
                        if ((++checkTick & 0x3FFFL) == 0) {
                            if (cancelled.getAsBoolean()) {
                                return new LocalSmtSeedSolver.Outcome(
                                        LocalSmtSeedSolver.Status.CANCELLED, 1, rejectedByHoldout, rejectedByExact,
                                        List.copyOf(verified), "纯Java高28位同余求解已取消", nonPowerOfTwoPrune);
                            }
                            if (System.nanoTime() >= deadline) {
                                return new LocalSmtSeedSolver.Outcome(
                                        LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, 1, rejectedByHoldout, rejectedByExact,
                                        List.copyOf(verified),
                                        "纯Java位级剪枝达到时间预算（已完成低20位候选 " + idx + "/" + survivingCount + "）",
                                        nonPowerOfTwoPrune);
                            }
                        }
                        long k = (w * INV_MULT_28) & MASK28;
                        long h = ((k ^ multHi28) - mixerHi28 - carry0) & MASK28;
                        long seed48 = (h << 20) | low20;
                        if (seed48 < window.startInclusive() || seed48 >= window.endExclusive()) continue;
                        if (!matchesAll(seed48, fitList)) {
                            rejectedByExact++;
                            continue;
                        }
                        int holdoutPassed = countMatches(seed48, holdoutList);
                        if (holdoutPassed < holdoutList.size()) {
                            rejectedByHoldout++;
                            continue;
                        }
                        verified.add(new LocalSmtSeedSolver.VerifiedLow48(seed48, fitList.size(), holdoutPassed));
                        if (verified.size() >= maxResults) {
                            return new LocalSmtSeedSolver.Outcome(
                                    LocalSmtSeedSolver.Status.RESULT_CAP, 1, rejectedByHoldout, rejectedByExact,
                                    List.copyOf(verified), "纯Java位级剪枝达到候选上限", nonPowerOfTwoPrune);
                        }
                    }
                }
            } else {
                long hMin = window.startInclusive() >>> 20;
                long hMax = ((window.endExclusive() - 1) >>> 20);
                for (long h = hMin; h <= hMax; h++) {
                    if ((h & 0x3FFFL) == 0) {
                        if (cancelled.getAsBoolean()) {
                            return new LocalSmtSeedSolver.Outcome(
                                    LocalSmtSeedSolver.Status.CANCELLED, 1, rejectedByHoldout, rejectedByExact,
                                    List.copyOf(verified), "纯Java位级扫描已取消", nonPowerOfTwoPrune);
                        }
                        if (System.nanoTime() >= deadline) {
                            return new LocalSmtSeedSolver.Outcome(
                                    LocalSmtSeedSolver.Status.TIMEOUT_OR_UNKNOWN, 1, rejectedByHoldout, rejectedByExact,
                                    List.copyOf(verified), "纯Java位级扫描达到时间预算", nonPowerOfTwoPrune);
                        }
                    }
                    long seed48 = (h << 20) | low20;
                    if (seed48 < window.startInclusive() || seed48 >= window.endExclusive()) continue;
                    if (!matchesAll(seed48, fitList)) continue;
                    int holdoutPassed = countMatches(seed48, holdoutList);
                    if (holdoutPassed < holdoutList.size()) {
                        rejectedByHoldout++;
                        continue;
                    }
                    verified.add(new LocalSmtSeedSolver.VerifiedLow48(seed48, fitList.size(), holdoutPassed));
                    if (verified.size() >= maxResults) {
                        return new LocalSmtSeedSolver.Outcome(
                                LocalSmtSeedSolver.Status.RESULT_CAP, 1, rejectedByHoldout, rejectedByExact,
                                List.copyOf(verified), "纯Java位级扫描达到候选上限", nonPowerOfTwoPrune);
                    }
                }
            }
        }

        return new LocalSmtSeedSolver.Outcome(
                LocalSmtSeedSolver.Status.BOUNDED_MODEL_EXHAUSTED,
                1, rejectedByHoldout, rejectedByExact, List.copyOf(verified),
                "纯Java位级剪枝已完成搜索窗口核验（存活低20位残差=" + survivingCount + "）",
                nonPowerOfTwoPrune
        );
    }

    private static boolean matchesAll(long seed48, List<BoundConstraint> list) {
        for (int i = 0; i < list.size(); i++) {
            BoundConstraint bc = list.get(i);
            if (!bc.constraint.matchesPlacement(seed48, bc.spec)) return false;
        }
        return true;
    }

    private static int countMatches(long seed48, List<BoundConstraint> list) {
        int count = 0;
        for (int i = 0; i < list.size(); i++) {
            BoundConstraint bc = list.get(i);
            if (bc.constraint.matchesPlacement(seed48, bc.spec)) count++;
        }
        return count;
    }

    private static final class BoundConstraint {
        final StartPlacementConstraint constraint;
        final RandomSpreadSpec spec;
        final int low20BitCount;
        final int low20ModMask;
        final long[] regionMixersLow20;
        final long[] regionAllowedPairMasks;
        final boolean exactLinearAnchor;
        final long singleRegionMixer;
        final int exactOffsetX;
        final int oddStride;
        final int inv8ModOdd;

        private BoundConstraint(
                StartPlacementConstraint constraint, RandomSpreadSpec spec,
                int low20BitCount, int low20ModMask,
                long[] regionMixersLow20, long[] regionAllowedPairMasks,
                boolean exactLinearAnchor, long singleRegionMixer,
                int exactOffsetX, int oddStride, int inv8ModOdd
        ) {
            this.constraint = constraint;
            this.spec = spec;
            this.low20BitCount = low20BitCount;
            this.low20ModMask = low20ModMask;
            this.regionMixersLow20 = regionMixersLow20;
            this.regionAllowedPairMasks = regionAllowedPairMasks;
            this.exactLinearAnchor = exactLinearAnchor;
            this.singleRegionMixer = singleRegionMixer;
            this.exactOffsetX = exactOffsetX;
            this.oddStride = oddStride;
            this.inv8ModOdd = inv8ModOdd;
        }

        static BoundConstraint compile(StartPlacementConstraint c, RandomSpreadSpec spec) {
            int bound = spec.offsetBound();
            int ctz = Integer.numberOfTrailingZeros(bound);
            int k = spec.distribution() == RandomSpreadSpec.Distribution.LINEAR ? Math.min(3, ctz) : 0;
            int modMask = (1 << k) - 1;

            List<Long> mixers = new ArrayList<>();
            List<Long> masks = new ArrayList<>();
            if (k > 0) {
                for (ChunkBounds b : c.alternativeStartChunks()) {
                    int rxFrom = Math.floorDiv(b.minX(), spec.spacing());
                    int rxTo = Math.floorDiv(b.maxX(), spec.spacing());
                    int rzFrom = Math.floorDiv(b.minZ(), spec.spacing());
                    int rzTo = Math.floorDiv(b.maxZ(), spec.spacing());
                    for (int rx = rxFrom; rx <= rxTo; rx++) {
                        for (int rz = rzFrom; rz <= rzTo; rz++) {
                            int baseChunkX = rx * spec.spacing();
                            int baseChunkZ = rz * spec.spacing();
                            int oxMin = Math.max(0, b.minX() - baseChunkX);
                            int oxMax = Math.min(bound - 1, b.maxX() - baseChunkX);
                            int ozMin = Math.max(0, b.minZ() - baseChunkZ);
                            int ozMax = Math.min(bound - 1, b.maxZ() - baseChunkZ);
                            if (oxMin > oxMax || ozMin > ozMax) continue;

                            long pairMask = 0L;
                            for (int ox = oxMin; ox <= oxMax; ox++) {
                                for (int oz = ozMin; oz <= ozMax; oz++) {
                                    int bitIdx = ((ox & modMask) << 3) | (oz & modMask);
                                    pairMask |= (1L << bitIdx);
                                }
                            }
                            long mixer = (rx * REGION_MULT_X + rz * REGION_MULT_Z + spec.salt()) & MASK48;
                            mixers.add(mixer & MASK20);
                            masks.add(pairMask);
                        }
                    }
                }
            }

            boolean exactAnchor = false;
            long singleMixer = 0L;
            int exactOx = 0;
            int odd = bound >>> ctz;
            int inv8 = odd > 1 ? modInverse(8 % odd, odd) : 1;

            if (spec.distribution() == RandomSpreadSpec.Distribution.LINEAR
                    && c.alternativeStartChunks().size() == 1
                    && c.alternativeStartChunks().getFirst().isExact()) {
                ChunkBounds exact = c.alternativeStartChunks().getFirst();
                int rx = Math.floorDiv(exact.minX(), spec.spacing());
                int rz = Math.floorDiv(exact.minZ(), spec.spacing());
                int ox = exact.minX() - rx * spec.spacing();
                int oz = exact.minZ() - rz * spec.spacing();
                if (ox >= 0 && ox < bound && oz >= 0 && oz < bound) {
                    exactAnchor = true;
                    singleMixer = (rx * REGION_MULT_X + rz * REGION_MULT_Z + spec.salt()) & MASK48;
                    exactOx = ox;
                }
            }

            long[] mArr = new long[mixers.size()];
            long[] pArr = new long[masks.size()];
            for (int i = 0; i < mixers.size(); i++) {
                mArr[i] = mixers.get(i);
                pArr[i] = masks.get(i);
            }
            return new BoundConstraint(
                    c, spec, mixers.isEmpty() ? 0 : k, modMask, mArr, pArr,
                    exactAnchor, singleMixer, exactOx, odd, inv8);
        }

        boolean matchesLow20(int low20) {
            for (int i = 0; i < regionMixersLow20.length; i++) {
                long startLow20 = ((low20 + regionMixersLow20[i]) ^ MULT) & MASK20;
                long s1Low20 = (startLow20 * MULT + ADD) & MASK20;
                int oxMod = (int) ((s1Low20 >>> 17) & low20ModMask);
                long s2Low20 = (s1Low20 * MULT + ADD) & MASK20;
                int ozMod = (int) ((s2Low20 >>> 17) & low20ModMask);
                int bitIdx = (oxMod << 3) | ozMod;
                if (((regionAllowedPairMasks[i] >>> bitIdx) & 1L) != 0L) return true;
            }
            return false;
        }

        private static int modInverse(int a, int m) {
            int t = 0, newT = 1;
            int r = m, newR = Math.floorMod(a, m);
            while (newR != 0) {
                int q = r / newR;
                int tmpT = t - q * newT; t = newT; newT = tmpT;
                int tmpR = r - q * newR; r = newR; newR = tmpR;
            }
            if (r > 1) return 1;
            return t < 0 ? t + m : t;
        }
    }
}
