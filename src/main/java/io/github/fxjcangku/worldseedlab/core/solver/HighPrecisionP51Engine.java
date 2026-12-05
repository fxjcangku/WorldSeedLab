package io.github.fxjcangku.worldseedlab.core.solver;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Random;
import java.util.Set;
import java.util.function.LongFunction;

/**
 * P51 High-Precision & Fault-Tolerant Seed Recovery Engine (MC 26.2 & 26.3 Only).
 *
 * <p>Eliminates real-world custom multiplayer server accuracy failure modes:
 * <ol>
 *   <li><b>Zero-Shear + Zero-Anchor Bayesian Mixture Grid Estimator</b>: Tolerates up to 25%
 *       player-built fake structures and same-region collisions while classifying {@code LINEAR}
 *       vs {@code TRIANGULAR} spread via exact discrete PMFs and {@code Cov(r, d) = 0} shear testing.</li>
 *   <li><b>RANSAC Sub-Constellation Fault-Tolerant 48-Bit Solver + Active Twin Radar</b>:
 *       Isolates player-built decoy structures, computes calibrated family & single-seed posteriors,
 *       and pinpoints unvisited structures into &le;2 chunks across parasitic twin families.</li>
 *   <li><b>Neyman-Pearson Soft-LLR Multi-Layer Strata Shortlister</b>: Survives 8%+ broken/modified
 *       bedrock blocks and extracts a compact Top-K shortlist to defeat Xoroshiro128++ 1-step near-twins.</li>
 *   <li><b>Voronoi-Interior De-Aliased + 12D Folded Trimmed Variance Climate Cracker</b>:
 *       Strips {@code BiomeZoomer} boundary jitter and cracks symmetric bimodal custom biomes
 *       (e.g., Terralith dual-weirdness ridges) with joint Strata+Climate log-posterior fusion.</li>
 * </ol>
 */
public final class HighPrecisionP51Engine {

    public static final long MASK_48 = (1L << 48) - 1L;
    private static final long SILVER_RATIO_64 = 0x6A09E667F3BCC909L;
    private static final long GOLDEN_RATIO_64 = 0x9E3779B97F4A7C15L;

    private HighPrecisionP51Engine() {}

    public enum SpreadMode {
        LINEAR,
        TRIANGULAR
    }

    public record RobustGridEstimate(
            int spacing,
            int separation,
            int bound,
            SpreadMode spreadMode,
            double logPosteriorScore,
            List<Integer> inlierIndices,
            List<Integer> outlierIndices
    ) {
        public RobustGridEstimate {
            inlierIndices = List.copyOf(inlierIndices);
            outlierIndices = List.copyOf(outlierIndices);
        }
    }

    public enum ConsensusVerdict {
        CONFIDENT_UNIQUE,
        PARASITIC_TWIN_FAMILY,
        ABSTAIN_UNSAT
    }

    public record FaultTolerantSolveResult(
            OptionalLong bestSeedLow48,
            List<Long> topCandidatesLow48,
            double calibratedFamilyPosterior,
            double singleSeedPosterior,
            int inlierCount,
            List<Integer> detectedOutlierIndices,
            ConsensusVerdict verdict
    ) {
        public FaultTolerantSolveResult {
            topCandidatesLow48 = List.copyOf(topCandidatesLow48);
            detectedOutlierIndices = List.copyOf(detectedOutlierIndices);
        }
    }

    public record PinpointChunkVote(int chunkX, int chunkZ, double probability) {}

    public record ActiveTwinRadarForecast(
            int regionX,
            int regionZ,
            List<PinpointChunkVote> pinpointChunks,
            double cumulativeTop2Coverage,
            double disambiguationEntropyBits
    ) {
        public ActiveTwinRadarForecast {
            pinpointChunks = List.copyOf(pinpointChunks);
        }
    }

    public record NeymanPearsonStrataResult(
            long bestWorldSeed64,
            List<Long> shortlistWorldSeeds64,
            Map<Long, Double> shortlistLogLikelihoods,
            double bestLlr,
            double secondBestLlr,
            double marginNats,
            double calibratedPosterior,
            int corruptedSampleCount,
            boolean confidentUnique
    ) {
        public NeymanPearsonStrataResult {
            shortlistWorldSeeds64 = List.copyOf(shortlistWorldSeeds64);
            shortlistLogLikelihoods = Map.copyOf(shortlistLogLikelihoods);
        }
    }

    public record FoldedClimateCrackResult(
            long bestWorldSeed64,
            double bestScore,
            double secondBestScore,
            double zScoreSeparation,
            int retainedInteriorQuarts,
            boolean confidentUnique
    ) {}

    // ========================================================================
    // 1. Zero-Shear + Zero-Anchor Bayesian Mixture Blind Grid Estimator
    // ========================================================================

    public static List<RobustGridEstimate> inferGridOutlierResilient(
            List<int[]> chunkCoords,
            double outlierPrior,
            double regionSpawnProb
    ) {
        Objects.requireNonNull(chunkCoords, "chunkCoords");
        if (chunkCoords.size() < 5) {
            throw new IllegalArgumentException("At least 5 structure candidates required");
        }
        double eps = Math.clamp(outlierPrior, 0.01, 0.35);
        double pSpawn = Math.clamp(regionSpawnProb, 0.30, 0.98);
        double logVacant = Math.log(1.0 - pSpawn);
        double logOccupied = Math.log(pSpawn);

        List<RobustGridEstimate> results = new ArrayList<>();

        for (int s = 12; s <= 48; s++) {
            Map<Long, List<int[]>> byRegion = new LinkedHashMap<>();
            for (int idx = 0; idx < chunkCoords.size(); idx++) {
                int cx = chunkCoords.get(idx)[0];
                int cz = chunkCoords.get(idx)[1];
                int rx = Math.floorDiv(cx, s);
                int rz = Math.floorDiv(cz, s);
                int dx = Math.floorMod(cx, s);
                int dz = Math.floorMod(cz, s);
                long key = (((long) rx) << 32) | (rz & 0xFFFF_FFFFL);
                byRegion.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new int[]{idx, rx, rz, dx, dz});
            }

            double logOut = Math.log(eps / ((double) s * s));
            RobustGridEstimate bestForS = null;

            for (int b = 4; b <= s - 2; b++) {
                double[] triPmf = exactTriangularPmf(b);
                double linLogP = Math.log((1.0 - eps) / ((double) b * b));

                for (SpreadMode mode : SpreadMode.values()) {
                    List<Integer> inliers = new ArrayList<>();
                    List<Integer> outliers = new ArrayList<>();
                    List<int[]> inRegs = new ArrayList<>();
                    List<int[]> inOffs = new ArrayList<>();
                    double ll = 0.0;

                    for (List<int[]> pts : byRegion.values()) {
                        int[] bestPt = null;
                        double bestPtLl = -1e18;
                        for (int[] p : pts) {
                            if (p[3] < b && p[4] < b) {
                                double ptLl = (mode == SpreadMode.LINEAR)
                                        ? linLogP
                                        : Math.log(1.0 - eps) + Math.log(triPmf[p[3]]) + Math.log(triPmf[p[4]]);
                                if (ptLl > bestPtLl) {
                                    bestPtLl = ptLl;
                                    bestPt = p;
                                }
                            }
                        }
                        if (bestPt != null && bestPtLl >= logOut) {
                            inliers.add(bestPt[0]);
                            inRegs.add(new int[]{bestPt[1], bestPt[2]});
                            inOffs.add(new int[]{bestPt[3], bestPt[4]});
                            ll += bestPtLl;
                            for (int[] p : pts) {
                                if (p[0] != bestPt[0]) {
                                    outliers.add(p[0]);
                                    ll += logOut;
                                }
                            }
                        } else {
                            for (int[] p : pts) {
                                outliers.add(p[0]);
                                ll += logOut;
                            }
                        }
                    }

                    int mIn = inliers.size();
                    if (mIn < Math.max(4, (int) (0.65 * chunkCoords.size()))) continue;

                    int minRx = Integer.MAX_VALUE, maxRx = Integer.MIN_VALUE;
                    int minRz = Integer.MAX_VALUE, maxRz = Integer.MIN_VALUE;
                    double sumRx = 0, sumRz = 0, sumDx = 0, sumDz = 0;
                    int minDx = Integer.MAX_VALUE, minDz = Integer.MAX_VALUE;

                    for (int i = 0; i < mIn; i++) {
                        int rx = inRegs.get(i)[0], rz = inRegs.get(i)[1];
                        int dx = inOffs.get(i)[0], dz = inOffs.get(i)[1];
                        minRx = Math.min(minRx, rx); maxRx = Math.max(maxRx, rx);
                        minRz = Math.min(minRz, rz); maxRz = Math.max(maxRz, rz);
                        minDx = Math.min(minDx, dx); minDz = Math.min(minDz, dz);
                        sumRx += rx; sumRz += rz; sumDx += dx; sumDz += dz;
                    }

                    long spanCells = Math.max(mIn, (long) (maxRx - minRx + 1) * (maxRz - minRz + 1));
                    long vacantCells = spanCells - mIn;
                    double occLl = mIn * logOccupied + vacantCells * logVacant;

                    double meanRx = sumRx / mIn, meanRz = sumRz / mIn;
                    double meanDx = sumDx / mIn, meanDz = sumDz / mIn;
                    double varRx = 0, varRz = 0, covX = 0, covZ = 0;
                    for (int i = 0; i < mIn; i++) {
                        double drx = inRegs.get(i)[0] - meanRx;
                        double drz = inRegs.get(i)[1] - meanRz;
                        varRx += drx * drx;
                        varRz += drz * drz;
                        covX += drx * (inOffs.get(i)[0] - meanDx);
                        covZ += drz * (inOffs.get(i)[1] - meanDz);
                    }
                    double theoVarD = (b * b - 1.0) / (mode == SpreadMode.TRIANGULAR ? 24.0 : 12.0) + 0.25;
                    double chi2Shear = (varRx > 1e-6 ? (covX * covX) / (theoVarD * varRx) : 0.0)
                            + (varRz > 1e-6 ? (covZ * covZ) / (theoVarD * varRz) : 0.0);

                    double zeroAnchorLl = 0.0;
                    if (mode == SpreadMode.LINEAR && (minDx > 0 || minDz > 0)) {
                        zeroAnchorLl = mIn * (Math.log(Math.max(1e-6, (b - minDx) / (double) b))
                                + Math.log(Math.max(1e-6, (b - minDz) / (double) b)));
                    }

                    double totalScore = ll + occLl - 1.25 * chi2Shear + 0.5 * zeroAnchorLl;
                    inliers.sort(Integer::compareTo);
                    outliers.sort(Integer::compareTo);
                    RobustGridEstimate cand = new RobustGridEstimate(
                            s, s - b, b, mode, totalScore, inliers, outliers
                    );
                    if (bestForS == null || cand.logPosteriorScore() > bestForS.logPosteriorScore()) {
                        bestForS = cand;
                    }
                }
            }
            if (bestForS != null) results.add(bestForS);
        }

        results.sort(Comparator.comparingDouble(RobustGridEstimate::logPosteriorScore).reversed());
        return List.copyOf(results.subList(0, Math.min(5, results.size())));
    }

    private static double[] exactTriangularPmf(int bound) {
        double[] pmf = new double[bound];
        for (int u1 = 0; u1 < bound; u1++) {
            for (int u2 = 0; u2 < bound; u2++) {
                pmf[(u1 + u2) / 2] += 1.0;
            }
        }
        double denom = (double) bound * bound;
        for (int i = 0; i < bound; i++) {
            pmf[i] = Math.max(1e-9, pmf[i] / denom);
        }
        return pmf;
    }

    // ========================================================================
    // 2. RANSAC Sub-Constellation Fault-Tolerant 48-Bit Solver + Active Radar
    // ========================================================================

    public static FaultTolerantSolveResult solveLow48FaultTolerant(
            HenselCrtLow48Solver.Spec spec,
            List<int[]> observedChunks,
            int maxOutliers,
            int anchorSubsetSize,
            int maxSubsets
    ) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(observedChunks, "observedChunks");
        int n = observedChunks.size();
        if (n < 6) {
            throw new IllegalArgumentException("At least 6 structure observations required");
        }

        int bound = spec.bound();
        Map<Long, HenselCrtLow48Solver.RegionConstraint> uniqueRegionMap = new LinkedHashMap<>();
        for (int[] ch : observedChunks) {
            int rx = Math.floorDiv(ch[0], spec.spacing());
            int rz = Math.floorDiv(ch[1], spec.spacing());
            int dx = Math.floorMod(ch[0], spec.spacing());
            int dz = Math.floorMod(ch[1], spec.spacing());
            if (dx < bound && dz < bound) {
                long rKey = (((long) rx) << 32) | (rz & 0xFFFF_FFFFL);
                uniqueRegionMap.putIfAbsent(rKey, new HenselCrtLow48Solver.RegionConstraint(
                        spec.structureId(), rx, rz,
                        List.of(new HenselCrtLow48Solver.OffsetPair(dx, dz)),
                        HenselCrtLow48Solver.SplitRole.FIT
                ));
            }
        }

        List<HenselCrtLow48Solver.RegionConstraint> reps = new ArrayList<>(uniqueRegionMap.values());
        int kSub = Math.min(anchorSubsetSize, Math.max(5, reps.size() - maxOutliers));
        Random rng = new Random(0x5151_2623L);
        Set<Long> candidatePool = new LinkedHashSet<>();
        Map<String, HenselCrtLow48Solver.Spec> specMap = Map.of(spec.structureId(), spec);

        int subsetsTried = 0;
        while (subsetsTried < maxSubsets && reps.size() >= kSub) {
            List<HenselCrtLow48Solver.RegionConstraint> shuffled = new ArrayList<>(reps);
            java.util.Collections.shuffle(shuffled, rng);
            List<HenselCrtLow48Solver.RegionConstraint> sub = shuffled.subList(0, kSub);
            HenselCrtLow48Solver.SolveReport rep = HenselCrtLow48Solver.solveFull48(
                    specMap, sub, 64, 5_000L, () -> false
            );
            for (HenselCrtLow48Solver.VerifiedCandidate vc : rep.candidates()) {
                candidatePool.add(vc.seedLow48());
            }
            subsetsTried++;

            int bestMatchesNow = 0;
            for (long cand : candidatePool) {
                int m = countExactMatches(cand, spec, observedChunks);
                if (m > bestMatchesNow) bestMatchesNow = m;
            }
            if (bestMatchesNow >= n - maxOutliers && !candidatePool.isEmpty()) {
                break;
            }
        }

        if (candidatePool.isEmpty()) {
            List<Integer> allIdx = new ArrayList<>();
            for (int i = 0; i < n; i++) allIdx.add(i);
            return new FaultTolerantSolveResult(OptionalLong.empty(), List.of(), 0.0, 0.0, 0, allIdx, ConsensusVerdict.ABSTAIN_UNSAT);
        }

        double eps = Math.clamp(maxOutliers / (double) n, 0.02, 0.25);
        double logIn = Math.log(1.0 - eps);
        double logOut = Math.log(eps / ((double) spec.spacing() * spec.spacing()));

        record ScoredSeed(double logLik, long seed, List<Integer> outliers) {}
        List<ScoredSeed> scored = new ArrayList<>();

        for (long cand : candidatePool) {
            List<Integer> outIdx = new ArrayList<>();
            int matches = 0;
            for (int i = 0; i < n; i++) {
                int cx = observedChunks.get(i)[0], cz = observedChunks.get(i)[1];
                int rx = Math.floorDiv(cx, spec.spacing()), rz = Math.floorDiv(cz, spec.spacing());
                HenselCrtLow48Solver.OffsetPair exp = HenselCrtLow48Solver.exactOffset(cand, rx, rz, spec);
                if (rx * spec.spacing() + exp.dx() == cx && rz * spec.spacing() + exp.dz() == cz) {
                    matches++;
                } else {
                    outIdx.add(i);
                }
            }
            if (outIdx.size() <= maxOutliers) {
                double ll = matches * logIn + outIdx.size() * logOut - 48.0 * Math.log(2.0);
                scored.add(new ScoredSeed(ll, cand, outIdx));
            }
        }

        if (scored.isEmpty()) {
            List<Integer> allIdx = new ArrayList<>();
            for (int i = 0; i < n; i++) allIdx.add(i);
            return new FaultTolerantSolveResult(OptionalLong.empty(), List.of(), 0.0, 0.0, 0, allIdx, ConsensusVerdict.ABSTAIN_UNSAT);
        }

        scored.sort(Comparator.comparingDouble(ScoredSeed::logLik).reversed());
        ScoredSeed top = scored.getFirst();
        double pRand = (1.0 - eps) / ((double) bound * bound) + eps / ((double) spec.spacing() * spec.spacing());
        double nullLl = n * Math.log(pRand);
        double maxLl = Math.max(top.logLik(), nullLl);

        double denom = Math.exp(nullLl - maxLl);
        List<Long> tiedTop = new ArrayList<>();
        for (ScoredSeed sc : scored) {
            denom += Math.exp(sc.logLik() - maxLl);
            if (top.logLik() - sc.logLik() < 1e-6) {
                tiedTop.add(sc.seed());
            }
        }

        double singlePost = Math.exp(top.logLik() - maxLl) / denom;
        double familyPost = Math.min(1.0, singlePost * tiedTop.size());
        ConsensusVerdict verdict;
        if (singlePost >= 0.995 && tiedTop.size() == 1) {
            verdict = ConsensusVerdict.CONFIDENT_UNIQUE;
        } else if (familyPost >= 0.995 && tiedTop.size() > 1) {
            verdict = ConsensusVerdict.PARASITIC_TWIN_FAMILY;
        } else {
            verdict = ConsensusVerdict.ABSTAIN_UNSAT;
        }

        return new FaultTolerantSolveResult(
                OptionalLong.of(top.seed()),
                tiedTop,
                familyPost,
                singlePost,
                n - top.outliers().size(),
                top.outliers(),
                verdict
        );
    }

    private static int countExactMatches(long seed48, HenselCrtLow48Solver.Spec spec, List<int[]> chunks) {
        int m = 0;
        for (int[] ch : chunks) {
            int rx = Math.floorDiv(ch[0], spec.spacing()), rz = Math.floorDiv(ch[1], spec.spacing());
            HenselCrtLow48Solver.OffsetPair exp = HenselCrtLow48Solver.exactOffset(seed48, rx, rz, spec);
            if (rx * spec.spacing() + exp.dx() == ch[0] && rz * spec.spacing() + exp.dz() == ch[1]) {
                m++;
            }
        }
        return m;
    }

    public static ActiveTwinRadarForecast forecastActiveTwinRadar(
            List<Long> candidateKeys48,
            int spacing,
            int separation,
            int targetRegionX,
            int targetRegionZ
    ) {
        if (candidateKeys48.isEmpty()) {
            throw new IllegalArgumentException("candidateKeys48 must not be empty");
        }
        HenselCrtLow48Solver.Spec zeroSaltSpec = new HenselCrtLow48Solver.Spec("radar:ensemble", spacing, separation, 0);
        Map<Long, Integer> votes = new HashMap<>();
        for (long k : candidateKeys48) {
            HenselCrtLow48Solver.OffsetPair off = HenselCrtLow48Solver.exactOffset(k, targetRegionX, targetRegionZ, zeroSaltSpec);
            int cx = targetRegionX * spacing + off.dx();
            int cz = targetRegionZ * spacing + off.dz();
            long packed = (((long) cx) << 32) | (cz & 0xFFFF_FFFFL);
            votes.merge(packed, 1, Integer::sum);
        }

        double total = candidateKeys48.size();
        List<Map.Entry<Long, Integer>> sorted = new ArrayList<>(votes.entrySet());
        sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        List<PinpointChunkVote> pinpoints = new ArrayList<>();
        double top2Sum = 0.0;
        double entropy = 0.0;
        for (int i = 0; i < sorted.size(); i++) {
            long pk = sorted.get(i).getKey();
            int cnt = sorted.get(i).getValue();
            double p = cnt / total;
            if (i < 3) {
                pinpoints.add(new PinpointChunkVote((int) (pk >> 32), (int) pk, p));
            }
            if (i < 2) top2Sum += p;
            if (p > 0) entropy -= p * (Math.log(p) / Math.log(2.0));
        }
        return new ActiveTwinRadarForecast(targetRegionX, targetRegionZ, pinpoints, top2Sum, entropy);
    }

    // ========================================================================
    // 3. Neyman-Pearson Soft LLR Multi-Layer Strata Shortlister
    // ========================================================================

    public static NeymanPearsonStrataResult rankHigh16ByNeymanPearsonStrata(
            long verifiedLow48,
            String gradientResourceId,
            int anchorFullY,
            int anchorZeroY,
            List<CustomWorldgenSeedCracker.StrataSample> samples,
            double corruptionRate,
            int shortlistSize
    ) {
        Objects.requireNonNull(gradientResourceId, "gradientResourceId");
        Objects.requireNonNull(samples, "samples");
        if (samples.isEmpty()) {
            throw new IllegalArgumentException("Strata samples required");
        }
        long[] md5 = md5LoHi(gradientResourceId);
        long low48 = verifiedLow48 & MASK_48;
        double eps = Math.clamp(corruptionRate, 1e-4, 0.20);
        double logMatch = Math.log(1.0 - eps);
        double logFlip = Math.log(eps);

        double nullLl = 0.0;
        for (CustomWorldgenSeedCracker.StrataSample s : samples) {
            double p = exactStrataProb(s.y(), anchorFullY, anchorZeroY);
            double pEff = p * (1.0 - eps) + (1.0 - p) * eps;
            double pObs = s.isGradientBlock() ? pEff : (1.0 - pEff);
            nullLl += Math.log(Math.max(1e-9, pObs));
        }

        int nTotal = samples.size();
        int bestFlips = nTotal + 1;
        record FlipEntry(int flips, long ws) {}
        List<FlipEntry> kept = new ArrayList<>();
        Map<Integer, Integer> flipHist = new HashMap<>();

        for (int h16 = 0; h16 < (1 << 16); h16++) {
            long ws = (((long) h16) << 48) | low48;
            long unmixedLo = ws ^ SILVER_RATIO_64;
            long unmixedHi = unmixedLo + GOLDEN_RATIO_64;
            long facLo = staffordMix13(unmixedLo) ^ md5[0];
            long facHi = staffordMix13(unmixedHi) ^ md5[1];

            int cutoff = bestFlips + 22;
            int flips = 0;
            boolean aborted = false;
            for (CustomWorldgenSeedCracker.StrataSample s : samples) {
                if (expectedGradientPresent(facLo, facHi, s.x(), s.y(), s.z(), anchorFullY, anchorZeroY) != s.isGradientBlock()) {
                    flips++;
                    if (flips > cutoff) {
                        aborted = true;
                        break;
                    }
                }
            }
            if (aborted) continue;

            flipHist.merge(flips, 1, Integer::sum);
            kept.add(new FlipEntry(flips, ws));
            if (flips < bestFlips) bestFlips = flips;
        }

        kept.sort(Comparator.comparingInt(FlipEntry::flips));
        long topWs = kept.getFirst().ws();
        int secondFlips = kept.size() > 1 ? kept.get(1).flips() : nTotal;
        int cap = Math.min(Math.max(1, shortlistSize), kept.size());
        List<Long> shortlist = new ArrayList<>(cap);
        Map<Long, Double> shortlistLl = new LinkedHashMap<>();
        for (int i = 0; i < cap; i++) {
            FlipEntry e = kept.get(i);
            shortlist.add(e.ws());
            shortlistLl.put(e.ws(), (nTotal - e.flips()) * logMatch + e.flips() * logFlip);
        }

        double bestLl = (nTotal - bestFlips) * logMatch + bestFlips * logFlip;
        double secondLl = (nTotal - secondFlips) * logMatch + secondFlips * logFlip;

        double sumExp = 0.0;
        for (Map.Entry<Integer, Integer> kv : flipHist.entrySet()) {
            double llF = (nTotal - kv.getKey()) * logMatch + kv.getKey() * logFlip;
            if (llF - bestLl > -50.0) {
                sumExp += kv.getValue() * Math.exp(llF - bestLl);
            }
        }
        double posterior = 1.0 / Math.max(1.0, sumExp);
        double bestLlr = bestLl - nullLl;
        double secondLlr = secondLl - nullLl;
        double margin = bestLl - secondLl;

        return new NeymanPearsonStrataResult(
                topWs, shortlist, shortlistLl, bestLlr, secondLlr, margin,
                posterior, bestFlips, posterior >= 0.995 && margin >= 6.0
        );
    }

    // ========================================================================
    // 4. Voronoi-Interior De-Aliased + 12D Folded Trimmed Variance Cracker
    // ========================================================================

    public static List<CustomWorldgenSeedCracker.BlindBiomeQuart> filterVoronoiSafeInteriorQuarts(
            List<CustomWorldgenSeedCracker.BlindBiomeQuart> observations,
            int neighborRadiusQuarts
    ) {
        Objects.requireNonNull(observations, "observations");
        List<CustomWorldgenSeedCracker.BlindBiomeQuart> clean = new ArrayList<>();
        int n = observations.size();
        for (int i = 0; i < n; i++) {
            var q = observations.get(i);
            int sameNear = 0, diffNear = 0;
            for (int j = 0; j < n; j++) {
                if (i == j) continue;
                var o = observations.get(j);
                int dist = Math.max(Math.abs(q.quartX() - o.quartX()), Math.abs(q.quartZ() - o.quartZ()));
                if (dist <= neighborRadiusQuarts && Math.abs(q.quartY() - o.quartY()) <= 2) {
                    if (q.customBiomeId().equals(o.customBiomeId())) sameNear++;
                    else diffNear++;
                }
            }
            if (diffNear == 0 && (sameNear >= 1 || n < 24)) {
                clean.add(q);
            }
        }
        return clean.size() >= 12 ? List.copyOf(clean) : List.copyOf(observations);
    }

    public static FoldedClimateCrackResult crackHigh16VoronoiClean12DFolded(
            long verifiedLow48,
            List<CustomWorldgenSeedCracker.BlindBiomeQuart> observations,
            LongFunction<CustomWorldgenSeedCracker.SixAxisSampler> climateRouterFactory,
            List<Integer> candidateHigh16Shortlist,
            Map<Long, Double> priorLogLikelihoods
    ) {
        List<CustomWorldgenSeedCracker.BlindBiomeQuart> clean = filterVoronoiSafeInteriorQuarts(observations, 2);
        long low48 = verifiedLow48 & MASK_48;
        int nClean = Math.max(1, clean.size());

        int totalCands = (candidateHigh16Shortlist == null) ? (1 << 16) : candidateHigh16Shortlist.size();
        double bestS = -1e18, secondS = -1e18;
        long bestWs = low48;
        double[] scores = new double[totalCands];

        for (int idx = 0; idx < totalCands; idx++) {
            int h16 = (candidateHigh16Shortlist == null) ? idx : (candidateHigh16Shortlist.get(idx) & 0xFFFF);
            long ws = (((long) h16) << 48) | low48;
            double infoNats = compute12DFoldedTrimmedInfoNats(clean, climateRouterFactory.apply(ws));
            double sc = (priorLogLikelihoods != null)
                    ? priorLogLikelihoods.getOrDefault(ws, -1e9) + infoNats
                    : Math.exp(Math.min(40.0, 2.0 * infoNats / nClean));
            scores[idx] = sc;
            if (sc > bestS) {
                secondS = bestS;
                bestS = sc;
                bestWs = ws;
            } else if (sc > secondS) {
                secondS = sc;
            }
        }

        double sum = 0.0, sumSq = 0.0;
        int cnt = 0;
        for (double s : scores) {
            if (s != bestS) {
                sum += s;
                sumSq += s * s;
                cnt++;
            }
        }
        double mean = cnt == 0 ? 0.0 : sum / cnt;
        double std = cnt == 0 ? 1.0 : Math.sqrt(Math.max(1e-9, sumSq / cnt - mean * mean));
        double zSep = (bestS - mean) / std;
        boolean conf = (priorLogLikelihoods != null)
                ? (bestS - secondS >= 10.0)
                : (zSep >= 6.0 && bestS >= 1.5 * secondS);

        return new FoldedClimateCrackResult(bestWs, bestS, secondS, zSep, clean.size(), conf);
    }

    private static double compute12DFoldedTrimmedInfoNats(
            List<CustomWorldgenSeedCracker.BlindBiomeQuart> obs,
            CustomWorldgenSeedCracker.SixAxisSampler sampler
    ) {
        int n = obs.size();
        if (n < 8) return 0.0;
        double[][] rawAll = new double[n][6];
        Map<String, List<double[]>> groups = new HashMap<>();
        double[] gMeans = new double[6];

        for (int i = 0; i < n; i++) {
            var q = obs.get(i);
            double[] v = sampler.sample6D(q.quartX(), q.quartY(), q.quartZ());
            rawAll[i] = v;
            for (int a = 0; a < 6; a++) gMeans[a] += v[a];
            groups.computeIfAbsent(q.customBiomeId(), ignored -> new ArrayList<>()).add(v);
        }
        for (int a = 0; a < 6; a++) gMeans[a] /= n;

        double[] gRawVar = new double[6];
        double[] gFoldVar = new double[6];
        for (int a = 0; a < 6; a++) {
            double[] colRaw = new double[n];
            double[] colFold = new double[n];
            for (int i = 0; i < n; i++) {
                colRaw[i] = rawAll[i][a];
                colFold[i] = Math.abs(rawAll[i][a] - gMeans[a]);
            }
            gRawVar[a] = trimmedVariance1D(colRaw, 0.05) + 1e-4;
            gFoldVar[a] = trimmedVariance1D(colFold, 0.05) + 1e-4;
        }

        double infoGain = 0.0;
        for (List<double[]> pts : groups.values()) {
            int m = pts.size();
            if (m < 4) continue;
            double axisGain = 0.0;
            for (int a = 0; a < 6; a++) {
                double[] cRaw = new double[m];
                double[] cFold = new double[m];
                for (int i = 0; i < m; i++) {
                    cRaw[i] = pts.get(i)[a];
                    cFold[i] = Math.abs(pts.get(i)[a] - gMeans[a]);
                }
                double wRaw = trimmedVariance1D(cRaw, 0.10) + 1e-4;
                double wFold = trimmedVariance1D(cFold, 0.10) + 1e-4;
                axisGain += Math.max(0.0, Math.max(Math.log(gRawVar[a] / wRaw), Math.log(gFoldVar[a] / wFold)));
            }
            infoGain += 0.5 * m * axisGain;
        }
        return infoGain;
    }

    private static double trimmedVariance1D(double[] arr, double trimFrac) {
        int m = arr.length;
        if (m < 2) return 1.0;
        double[] copy = Arrays.copyOf(arr, m);
        Arrays.sort(copy);
        int k = (int) (m * trimFrac);
        int lo = (m - 2 * k >= 2) ? k : 0;
        int hi = (m - 2 * k >= 2) ? (m - k) : m;
        int len = hi - lo;
        double sum = 0.0;
        for (int i = lo; i < hi; i++) sum += copy[i];
        double mean = sum / len;
        double var = 0.0;
        for (int i = lo; i < hi; i++) {
            double d = copy[i] - mean;
            var += d * d;
        }
        return var / len;
    }

    private static double exactStrataProb(int y, int anchorFullY, int anchorZeroY) {
        if (anchorFullY < anchorZeroY) {
            if (y <= anchorFullY) return 1.0;
            if (y >= anchorZeroY) return 0.0;
            return (anchorZeroY - y) / (double) (anchorZeroY - anchorFullY);
        } else {
            if (y >= anchorFullY) return 1.0;
            if (y <= anchorZeroY) return 0.0;
            return (y - anchorZeroY) / (double) (anchorFullY - anchorZeroY);
        }
    }

    private static boolean expectedGradientPresent(
            long facLo, long facHi, int x, int y, int z, int anchorFullY, int anchorZeroY
    ) {
        double prob = exactStrataProb(y, anchorFullY, anchorZeroY);
        if (prob <= 0.0) return false;
        if (prob >= 1.0) return true;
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
