package io.github.fxjcangku.worldseedlab.core.solver;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;

/**
 * P47 Unified Structure Hensel + End Pillar Inverse-LCG Fusion Solver (MC 26.2 / 26.3).
 *
 * <p>Surpasses SeedcrackerX's TimeMachine (which scans 2^32 states per pillarSeed) by
 * intersecting 20-bit Hensel structure prefixes with the 16-bit End Pillar seed across
 * the 4-bit overlap [16..19] of LCG state S2, leaving only 65,536 states per surviving pair.
 */
public final class UnifiedHenselPillarSolver {

    public static final long MASK_48 = (1L << 48) - 1L;
    public static final long LCG_MULT = 0x5DEECE66DL;
    public static final long LCG_ADD = 0xBL;
    public static final long LCG_MULT2 = (LCG_MULT * LCG_MULT) & MASK_48;
    public static final long LCG_ADD2 = ((LCG_MULT + 1L) * LCG_ADD) & MASK_48;
    public static final long LCG_INV_MULT = 0xDFE0_5BCB_1365L;
    public static final long LCG_INV_ADD = (-LCG_ADD * LCG_INV_MULT) & MASK_48;
    public static final long LCG_INV2_MULT = (LCG_INV_MULT * LCG_INV_MULT) & MASK_48;
    public static final long LCG_INV2_ADD = ((LCG_INV_MULT + 1L) * LCG_INV_ADD) & MASK_48;

    private UnifiedHenselPillarSolver() {}

    public record FusedOutcome(
            List<Integer> matchedPillarSeeds,
            int overlapConsistentPairs,
            long evaluatedCandidates,
            boolean cancelled,
            List<Long> verifiedLow48Seeds
    ) {
        public FusedOutcome {
            matchedPillarSeeds = List.copyOf(matchedPillarSeeds);
            verifiedLow48Seeds = List.copyOf(verifiedLow48Seeds);
        }
    }

    public static int[] expectedPillarHeights(int pillarSeed16) {
        long state = ((pillarSeed16 & 0xFFFFL) ^ LCG_MULT) & MASK_48;
        int[] idx = new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        for (int i = 10; i > 1; i--) {
            int j;
            if ((i & (i - 1)) == 0) {
                state = (state * LCG_MULT + LCG_ADD) & MASK_48;
                j = (int) ((i * (state >>> 17)) >> 31);
            } else {
                while (true) {
                    state = (state * LCG_MULT + LCG_ADD) & MASK_48;
                    int bits = (int) (state >>> 17);
                    j = bits % i;
                    if (bits - j + (i - 1) >= 0) break;
                }
            }
            int tmp = idx[i - 1];
            idx[i - 1] = idx[j];
            idx[j] = tmp;
        }
        int[] heights = new int[10];
        for (int k = 0; k < 10; k++) {
            heights[k] = 76 + idx[k] * 3;
        }
        return heights;
    }

    public static List<Integer> recoverPillarSeeds(List<Integer> observedTenHeights) {
        Objects.requireNonNull(observedTenHeights, "observedTenHeights");
        if (observedTenHeights.size() != 10) {
            throw new IllegalArgumentException("Expected exactly 10 End Pillar heights");
        }
        List<Integer> matches = new ArrayList<>(2);
        for (int ps = 0; ps < (1 << 16); ps++) {
            int[] pred = expectedPillarHeights(ps);
            boolean ok = true;
            for (int k = 0; k < 10; k++) {
                if (pred[k] != observedTenHeights.get(k)) {
                    ok = false;
                    break;
                }
            }
            if (ok) matches.add(ps);
        }
        return List.copyOf(matches);
    }

    public static FusedOutcome solveFusedLow48(
            List<Integer> observedTenHeights,
            long[] henselLow20Prefixes,
            LongPredicate exactStructureVerifier,
            BooleanSupplier cancelled
    ) {
        Objects.requireNonNull(henselLow20Prefixes, "henselLow20Prefixes");
        Objects.requireNonNull(exactStructureVerifier, "exactStructureVerifier");
        Objects.requireNonNull(cancelled, "cancelled");

        List<Integer> pillarSeeds = recoverPillarSeeds(observedTenHeights);
        long low20Mask = (1L << 20) - 1L;
        List<Long> validS2Low32 = new ArrayList<>();

        for (long low20 : henselLow20Prefixes) {
            long s0Low20 = (low20 ^ LCG_MULT) & low20Mask;
            long s2Low20 = (LCG_MULT2 * s0Low20 + LCG_ADD2) & low20Mask;
            int overlap4 = (int) ((s2Low20 >>> 16) & 0xFL);
            for (int ps : pillarSeeds) {
                if ((ps & 0xF) == overlap4) {
                    validS2Low32.add((((long) ps) << 16) | (s2Low20 & 0xFFFFL));
                }
            }
        }

        TreeSet<Long> verified = new TreeSet<>();
        long evals = 0L;
        boolean wasCancelled = false;

        outer:
        for (long s2Low32 : validS2Low32) {
            for (long h16 = 0; h16 < (1L << 16); h16++) {
                if ((evals++ & 0x3FFFL) == 0L && cancelled.getAsBoolean()) {
                    wasCancelled = true;
                    break outer;
                }
                long s2 = (h16 << 32) | s2Low32;
                long s0 = (s2 * LCG_INV2_MULT + LCG_INV2_ADD) & MASK_48;
                long seed48 = (s0 ^ LCG_MULT) & MASK_48;
                if (exactStructureVerifier.test(seed48)) {
                    verified.add(seed48);
                }
            }
        }
        return new FusedOutcome(pillarSeeds, validS2Low32.size(), evals, wasCancelled, List.copyOf(verified));
    }
}
