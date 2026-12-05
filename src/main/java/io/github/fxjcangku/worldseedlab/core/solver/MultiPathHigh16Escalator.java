package io.github.fxjcangku.worldseedlab.core.solver;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;

/**
 * P47 Falsifiable Multi-Path 48-to-64 WorldSeed Escalator (Minecraft 26.2 & 26.3).
 *
 * <p>Executes 3 fail-closed tiers in ascending computational cost:
 * <ol>
 *   <li>Tier 1: O(1) 2D Lattice {@link NextLongLatticeReverser} (~11 checks/seed)</li>
 *   <li>Tier 2: Client-visible SHA-256 {@code biomeZoomSeed} filter with automatic
 *       Paper/Spigot seed-obfuscation spoof detection</li>
 *   <li>Tier 3: Spoof-resistant full High-16 biome fallback</li>
 * </ol>
 */
public final class MultiPathHigh16Escalator {

    public static final long LOW48_MASK = (1L << 48) - 1L;

    private MultiPathHigh16Escalator() {}

    public enum EscalationTier {
        TIER1_RANDOM_NEXT_LONG_LATTICE,
        TIER2_SHA256_BIOME_ZOOM_SEED,
        TIER3_SPOOF_RESISTANT_BIOME_FALLBACK,
        CANCELLED
    }

    public record EscalationOutcome(
            EscalationTier tierUsed,
            boolean hashedSeedSpoofDetected,
            long biomeEvaluations,
            long sha256Evaluations,
            int latticePointsChecked,
            List<Long> verifiedWorldSeeds64
    ) {
        public EscalationOutcome {
            verifiedWorldSeeds64 = List.copyOf(verifiedWorldSeeds64);
        }
    }

    public static long obfuscateSeedSha256(long worldSeed64) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] le = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(worldSeed64).array();
            byte[] digest = md.digest(le);
            return ByteBuffer.wrap(digest, 0, 8).order(ByteOrder.BIG_ENDIAN).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static EscalationOutcome escalate(
            List<Long> verifiedLow48,
            OptionalLong clientBiomeZoomSeed,
            LongPredicate fitBiomeVerifier,
            LongPredicate holdoutBiomeVerifier,
            BooleanSupplier cancelled
    ) {
        Objects.requireNonNull(verifiedLow48, "verifiedLow48");
        Objects.requireNonNull(clientBiomeZoomSeed, "clientBiomeZoomSeed");
        Objects.requireNonNull(fitBiomeVerifier, "fitBiomeVerifier");
        Objects.requireNonNull(holdoutBiomeVerifier, "holdoutBiomeVerifier");
        Objects.requireNonNull(cancelled, "cancelled");

        long biomeEvals = 0L;
        long shaEvals = 0L;
        int latticePts = 0;

        // Tier 1: O(1) 2D Lattice NextLong Reversal
        TreeSet<Long> tier1Hits = new TreeSet<>();
        for (long s48 : verifiedLow48) {
            if (cancelled.getAsBoolean()) {
                return new EscalationOutcome(EscalationTier.CANCELLED, false, biomeEvals, shaEvals, latticePts, List.of());
            }
            NextLongLatticeReverser.ReversalOutcome rev = NextLongLatticeReverser.reverseStructureSeed(s48);
            latticePts += rev.latticePointsChecked();
            for (long ws : rev.worldSeeds64()) {
                biomeEvals++;
                if (fitBiomeVerifier.test(ws) && holdoutBiomeVerifier.test(ws)) {
                    tier1Hits.add(ws);
                }
            }
        }
        if (!tier1Hits.isEmpty()) {
            boolean spoofed = clientBiomeZoomSeed.isPresent()
                    && tier1Hits.stream().anyMatch(ws -> obfuscateSeedSha256(ws) != clientBiomeZoomSeed.getAsLong());
            return new EscalationOutcome(
                    EscalationTier.TIER1_RANDOM_NEXT_LONG_LATTICE,
                    spoofed,
                    biomeEvals,
                    shaEvals,
                    latticePts,
                    new ArrayList<>(tier1Hits)
            );
        }

        // Tier 2: SHA-256 BiomeZoomSeed Pre-Gate (with Fail-Closed Spoof Fallback)
        boolean spoofDetected = false;
        if (clientBiomeZoomSeed.isPresent()) {
            long targetHash = clientBiomeZoomSeed.getAsLong();
            TreeSet<Long> tier2Hits = new TreeSet<>();
            for (long s48Raw : verifiedLow48) {
                long s48 = s48Raw & LOW48_MASK;
                for (long h16 = 0; h16 < (1L << 16); h16++) {
                    if ((h16 & 0xFFFL) == 0L && cancelled.getAsBoolean()) {
                        return new EscalationOutcome(EscalationTier.CANCELLED, false, biomeEvals, shaEvals, latticePts, List.of());
                    }
                    long ws = (h16 << 48) | s48;
                    shaEvals++;
                    if (obfuscateSeedSha256(ws) == targetHash) {
                        biomeEvals++;
                        if (fitBiomeVerifier.test(ws) && holdoutBiomeVerifier.test(ws)) {
                            tier2Hits.add(ws);
                        }
                    }
                }
            }
            if (!tier2Hits.isEmpty()) {
                return new EscalationOutcome(
                        EscalationTier.TIER2_SHA256_BIOME_ZOOM_SEED,
                        false,
                        biomeEvals,
                        shaEvals,
                        latticePts,
                        new ArrayList<>(tier2Hits)
                );
            }
            spoofDetected = true;
        }

        // Tier 3: Spoof-Resistant Full High-16 Biome Fallback
        TreeSet<Long> tier3Hits = new TreeSet<>();
        for (long s48Raw : verifiedLow48) {
            long s48 = s48Raw & LOW48_MASK;
            for (long h16 = 0; h16 < (1L << 16); h16++) {
                if ((h16 & 0xFFL) == 0L && cancelled.getAsBoolean()) {
                    return new EscalationOutcome(EscalationTier.CANCELLED, spoofDetected, biomeEvals, shaEvals, latticePts, List.of());
                }
                long ws = (h16 << 48) | s48;
                biomeEvals++;
                if (fitBiomeVerifier.test(ws) && holdoutBiomeVerifier.test(ws)) {
                    tier3Hits.add(ws);
                }
            }
        }
        return new EscalationOutcome(
                EscalationTier.TIER3_SPOOF_RESISTANT_BIOME_FALLBACK,
                spoofDetected,
                biomeEvals,
                shaEvals,
                latticePts,
                new ArrayList<>(tier3Hits)
        );
    }
}
