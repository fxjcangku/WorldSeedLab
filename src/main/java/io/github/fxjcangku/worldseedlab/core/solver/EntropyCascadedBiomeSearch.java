package io.github.fxjcangku.worldseedlab.core.solver;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

/**
 * P46 Information-Theoretic 6D Climate Hyperbox Prior Estimator, 3D Anisotropic Maximin
 * Quart Sample Selector, and Online Failure-Rate Adaptive Cascaded High-16 Evaluator.
 */
public final class EntropyCascadedBiomeSearch {

    public static final int HIGH16_SPACE = 1 << 16;
    public static final long LOW48_MASK = (1L << 48) - 1L;
    public static final int MIN_HORIZ_QUART_DIST = 256; // 1024 blocks

    private EntropyCascadedBiomeSearch() {}

    @FunctionalInterface
    public interface QuartBiomeSampler {
        String biomeAtQuart(int quartX, int quartY, int quartZ);
    }

    public record AxisInterval(double min, double max) {
        public AxisInterval {
            if (Double.isNaN(min) || Double.isNaN(max) || min > max) {
                throw new IllegalArgumentException("Invalid climate interval");
            }
        }
    }

    public record HyperboxEntry(String biomeId, List<AxisInterval> sixAxes, double offset) {
        public HyperboxEntry {
            Objects.requireNonNull(biomeId, "biomeId");
            Objects.requireNonNull(sixAxes, "sixAxes");
            if (sixAxes.size() != 6) {
                throw new IllegalArgumentException("Expected 6 MultiNoise climate axes");
            }
            sixAxes = List.copyOf(sixAxes);
        }
    }

    public record QuartObservation(int quartX, int quartY, int quartZ, String biomeId) {
        public QuartObservation {
            Objects.requireNonNull(biomeId, "biomeId");
        }
    }

    public record StratifiedQuarts(List<QuartObservation> fit, List<QuartObservation> holdout) {
        public StratifiedQuarts {
            fit = List.copyOf(fit);
            holdout = List.copyOf(holdout);
        }
    }

    public record CascadedOutcome(
            List<Long> matchedFull64Seeds,
            long totalBiomeQueries,
            double avgQueriesPerEvaluatedSeed,
            boolean cancelled
    ) {
        public CascadedOutcome {
            matchedFull64Seeds = List.copyOf(matchedFull64Seeds);
        }
    }

    public static Map<String, Double> estimateHyperboxPriors(List<HyperboxEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        Map<String, Double> raw = new HashMap<>();
        double total = 0.0;
        for (HyperboxEntry e : entries) {
            double vol = 1.0;
            for (AxisInterval ax : e.sixAxes()) {
                double lo = Math.clamp(ax.min(), -2.5, 2.5);
                double hi = Math.clamp(ax.max(), -2.5, 2.5);
                double span = Math.max(1e-3, hi - lo);
                double mid = 0.5 * (lo + hi);
                double gaussWeight = Math.exp(-0.5 * mid * mid);
                vol *= span * gaussWeight;
            }
            double w = vol * Math.exp(-1.5 * Math.max(0.0, e.offset()));
            raw.merge(e.biomeId(), w, Double::sum);
            total += w;
        }
        Map<String, Double> priors = new HashMap<>();
        if (total <= 0.0) {
            double uniform = 1.0 / Math.max(1, raw.size());
            raw.keySet().forEach(k -> priors.put(k, uniform));
            return Map.copyOf(priors);
        }
        for (Map.Entry<String, Double> kv : raw.entrySet()) {
            priors.put(kv.getKey(), Math.max(1e-15, kv.getValue() / total));
        }
        return Map.copyOf(priors);
    }

    public static StratifiedQuarts selectEntropyMaximinQuarts(
            List<QuartObservation> pool,
            Map<String, Double> priors,
            int targetCount
    ) {
        Objects.requireNonNull(pool, "pool");
        Objects.requireNonNull(priors, "priors");
        if (targetCount < 4 || targetCount > 64) {
            throw new IllegalArgumentException("targetCount must be in 4..64");
        }
        long minDistSq = (long) MIN_HORIZ_QUART_DIST * MIN_HORIZ_QUART_DIST;
        record ScoredObs(double infoBits, QuartObservation obs) {}
        Map<Long, ScoredObs> buckets = new HashMap<>();

        for (QuartObservation pt : pool) {
            double p = priors.getOrDefault(pt.biomeId(), 0.05);
            double info = -Math.log(Math.clamp(p, 1e-15, 0.999999)) / Math.log(2.0);
            long bKey = (((long) Math.floorDiv(pt.quartX(), 128)) << 32)
                    ^ (((long) Math.floorDiv(pt.quartZ(), 128) & 0xFFFF_FFFFL) << 8)
                    ^ (Math.floorDiv(pt.quartY(), 16) & 0xFFL);
            ScoredObs prev = buckets.get(bKey);
            if (prev == null || info > prev.infoBits()) {
                buckets.put(bKey, new ScoredObs(info, pt));
            }
        }

        List<QuartObservation> cands = buckets.values().stream()
                .sorted(Comparator.comparingDouble(ScoredObs::infoBits).reversed()
                        .thenComparingInt(s -> s.obs().quartX())
                        .thenComparingInt(s -> s.obs().quartZ()))
                .map(ScoredObs::obs)
                .toList();
        if (cands.isEmpty()) {
            return new StratifiedQuarts(List.of(), List.of());
        }

        List<QuartObservation> selected = new ArrayList<>();
        Set<String> seenBiomes = new HashSet<>();
        selected.add(cands.getFirst());
        seenBiomes.add(cands.getFirst().biomeId());

        while (selected.size() < targetCount) {
            QuartObservation best = null;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (QuartObservation pt : cands) {
                long minD2 = Long.MAX_VALUE;
                int minDy = Integer.MAX_VALUE;
                for (QuartObservation s : selected) {
                    long dx = (long) pt.quartX() - s.quartX();
                    long dz = (long) pt.quartZ() - s.quartZ();
                    minD2 = Math.min(minD2, dx * dx + dz * dz);
                    minDy = Math.min(minDy, Math.abs(pt.quartY() - s.quartY()));
                }
                if (minD2 < minDistSq) continue;
                double p = priors.getOrDefault(pt.biomeId(), 0.05);
                double info = -Math.log(Math.clamp(p, 1e-15, 0.999999)) / Math.log(2.0);
                double novelty = seenBiomes.contains(pt.biomeId()) ? 0.0 : 2.0;
                double disp = 0.5 * (Math.log(1.0 + (double) minD2 / minDistSq) / Math.log(2.0));
                double vert = 0.35 * (Math.log(1.0 + minDy / 8.0) / Math.log(2.0));
                double score = info + novelty + disp + vert;
                if (score > bestScore) {
                    bestScore = score;
                    best = pt;
                }
            }
            if (best == null) break;
            selected.add(best);
            seenBiomes.add(best.biomeId());
        }

        int fitCount = Math.max(2, (selected.size() * 3) / 5);
        return new StratifiedQuarts(
                selected.subList(0, Math.min(fitCount, selected.size())),
                selected.subList(Math.min(fitCount, selected.size()), selected.size())
        );
    }

    public static CascadedOutcome searchHigh16Cascaded(
            List<Long> verifiedLow48,
            StratifiedQuarts quarts,
            Map<String, Double> priors,
            LongFunction<QuartBiomeSampler> samplerFactory,
            BooleanSupplier cancelled
    ) {
        Objects.requireNonNull(verifiedLow48, "verifiedLow48");
        Objects.requireNonNull(quarts, "quarts");
        Objects.requireNonNull(priors, "priors");
        Objects.requireNonNull(samplerFactory, "samplerFactory");
        Objects.requireNonNull(cancelled, "cancelled");

        List<QuartObservation> fit = quarts.fit();
        List<QuartObservation> holdout = quarts.holdout();
        if (fit.size() < 2 || holdout.isEmpty()) {
            throw new IllegalArgumentException("Requires >=2 FIT and >=1 HOLDOUT independent quart samples");
        }

        int m = fit.size();
        Integer[] order = new Integer[m];
        long[] trials = new long[m];
        double[] rejects = new double[m];
        for (int i = 0; i < m; i++) {
            order[i] = i;
            trials[i] = 1L;
            rejects[i] = 1.0 - priors.getOrDefault(fit.get(i).biomeId(), 0.5);
        }
        java.util.Arrays.sort(order, Comparator.comparingDouble(i -> priors.getOrDefault(fit.get(i).biomeId(), 0.5)));

        List<Long> matches = new ArrayList<>();
        long totalQueries = 0L;
        long evaluatedSeeds = 0L;
        boolean wasCancelled = false;

        outer:
        for (long low48Raw : verifiedLow48) {
            long low48 = low48Raw & LOW48_MASK;
            for (int high16 = 0; high16 < HIGH16_SPACE; high16++) {
                if ((evaluatedSeeds & 0xFFL) == 0L && cancelled.getAsBoolean()) {
                    wasCancelled = true;
                    break outer;
                }
                evaluatedSeeds++;
                if ((evaluatedSeeds & 0xFFL) == 0L && m > 1) {
                    java.util.Arrays.sort(order, Comparator.comparingDouble((Integer idx) -> rejects[idx] / trials[idx]).reversed());
                }

                long full64 = ((long) high16 << 48) | low48;
                QuartBiomeSampler sampler = samplerFactory.apply(full64);

                boolean fitOk = true;
                for (int idx : order) {
                    QuartObservation s = fit.get(idx);
                    trials[idx]++;
                    totalQueries++;
                    if (!s.biomeId().equals(sampler.biomeAtQuart(s.quartX(), s.quartY(), s.quartZ()))) {
                        rejects[idx] += 1.0;
                        fitOk = false;
                        break;
                    }
                }
                if (!fitOk) continue;

                boolean holdoutOk = true;
                for (QuartObservation h : holdout) {
                    totalQueries++;
                    if (!h.biomeId().equals(sampler.biomeAtQuart(h.quartX(), h.quartY(), h.quartZ()))) {
                        holdoutOk = false;
                        break;
                    }
                }
                if (holdoutOk) {
                    matches.add(full64);
                }
            }
        }

        double avg = evaluatedSeeds == 0 ? 0.0 : (double) totalQueries / evaluatedSeeds;
        return new CascadedOutcome(matches, totalQueries, avg, wasCancelled);
    }
}
