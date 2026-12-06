package io.github.fxjcangku.worldseedlab.core.recognition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * P46 Coverage-Adaptive Multinomial Log-Likelihood Ratio (LLR) Structure Signature Detector.
 *
 * <p>Replaces fixed block-count thresholds with sample-size-aware likelihood scoring and
 * rare-ornament co-occurrence gating. Strictly excludes ores, chests, entities, and NBT.
 */
public final class BayesianStructureDetector {

    private static final double PRIOR_ODDS = 0.01;

    private record FeatureGroup(String groupName, Set<String> blockIds, double pStruct, double pBackground) {}

    private record StructureProfile(String structureId, List<FeatureGroup> groups) {}

    private static final List<StructureProfile> PROFILES = List.of(
            new StructureProfile("minecraft:desert_pyramid", List.of(
                    new FeatureGroup("sandstone_shell", Set.of(
                            "minecraft:sandstone", "minecraft:cut_sandstone", "minecraft:smooth_sandstone",
                            "minecraft:sandstone_stairs", "minecraft:sandstone_slab"), 0.22, 0.035),
                    new FeatureGroup("terracotta_glyph", Set.of(
                            "minecraft:orange_terracotta", "minecraft:blue_terracotta"), 0.028, 0.00015),
                    new FeatureGroup("carved_ornament", Set.of(
                            "minecraft:chiseled_sandstone"), 0.018, 0.00010)
            )),
            new StructureProfile("minecraft:monument", List.of(
                    new FeatureGroup("prismarine_hull", Set.of(
                            "minecraft:prismarine", "minecraft:prismarine_bricks"), 0.24, 0.0005),
                    new FeatureGroup("dark_core", Set.of("minecraft:dark_prismarine"), 0.035, 0.00010),
                    new FeatureGroup("sea_lanterns", Set.of("minecraft:sea_lantern"), 0.015, 0.00008)
            )),
            new StructureProfile("minecraft:trial_chambers", List.of(
                    new FeatureGroup("tuff_masonry", Set.of(
                            "minecraft:tuff_bricks", "minecraft:polished_tuff",
                            "minecraft:chiseled_tuff", "minecraft:chiseled_tuff_bricks"), 0.20, 0.00030),
                    new FeatureGroup("waxed_copper", Set.of(
                            "minecraft:waxed_copper_block", "minecraft:waxed_cut_copper",
                            "minecraft:waxed_oxidized_cut_copper", "minecraft:waxed_copper_grate",
                            "minecraft:waxed_copper_bulb"), 0.065, 0.00008)
            )),
            new StructureProfile("minecraft:ancient_city", List.of(
                    new FeatureGroup("deepslate_masonry", Set.of(
                            "minecraft:deepslate_bricks", "minecraft:deepslate_tiles",
                            "minecraft:cracked_deepslate_bricks", "minecraft:chiseled_deepslate"), 0.19, 0.0015),
                    new FeatureGroup("sculk_soul_accents", Set.of(
                            "minecraft:sculk_shrieker", "minecraft:sculk_catalyst",
                            "minecraft:soul_lantern", "minecraft:reinforced_deepslate"), 0.025, 0.00008)
            ))
    );

    private BayesianStructureDetector() {}

    public enum Tier {
        STRONG_SIGNATURE,
        MODERATE_SIGNATURE,
        WEAK_HINT
    }

    public record DetectionHit(
            String structureId,
            double llrNats,
            double posteriorProbability,
            int matchedGroups,
            Tier tier
    ) {}

    public static List<DetectionHit> classify(Map<String, Integer> blocks, int scannedCells) {
        Objects.requireNonNull(blocks, "blocks");
        if (scannedCells < 32 || scannedCells > 8192) {
            throw new IllegalArgumentException("scannedCells must be in [32, 8192]: " + scannedCells);
        }

        List<DetectionHit> hits = new ArrayList<>();
        for (StructureProfile prof : PROFILES) {
            double llr = 0.0;
            int matchedGroups = 0;
            int rareCount = 0;
            int sumCounts = 0;
            double sumP1 = 0.0;
            double sumP0 = 0.0;

            for (FeatureGroup fg : prof.groups()) {
                int cnt = 0;
                for (String b : fg.blockIds()) {
                    cnt += Math.max(0, blocks.getOrDefault(b, 0));
                }
                if (cnt > 0) {
                    matchedGroups++;
                    llr += cnt * Math.log(fg.pStruct() / fg.pBackground());
                }
                if (fg.pBackground() < 0.001) {
                    rareCount += cnt;
                }
                sumCounts += cnt;
                sumP1 += fg.pStruct();
                sumP0 += fg.pBackground();
            }

            int rem = Math.max(0, scannedCells - sumCounts);
            llr += rem * Math.log(Math.max(1e-6, 1.0 - sumP1) / Math.max(1e-6, 1.0 - sumP0));
            if (llr <= 4.0 || matchedGroups == 0) {
                continue;
            }

            double logPostOdds = Math.clamp(Math.log(PRIOR_ODDS) + llr, -50.0, 50.0);
            double postProb = 1.0 / (1.0 + Math.exp(-logPostOdds));
            int reqGroups = prof.groups().size() <= 2 ? prof.groups().size() : prof.groups().size() - 1;

            Tier tier;
            if (matchedGroups >= prof.groups().size() && rareCount >= 3 && llr >= 18.0) {
                tier = Tier.STRONG_SIGNATURE;
            } else if (matchedGroups >= reqGroups && rareCount >= 2 && llr >= 11.0) {
                tier = Tier.MODERATE_SIGNATURE;
            } else {
                tier = Tier.WEAK_HINT;
            }
            hits.add(new DetectionHit(prof.structureId(), llr, postProb, matchedGroups, tier));
        }

        hits.sort(Comparator.comparingDouble(DetectionHit::llrNats).reversed());
        return List.copyOf(hits);
    }
}
