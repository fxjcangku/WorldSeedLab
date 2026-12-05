package io.github.fxjcangku.worldseedlab.core.solver;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * P50 Custom-Server Worldgen Intelligence & Partial-Key Exploitation Engine (MC 26.2 & 26.3 Only).
 *
 * <p>Extracts actionable intelligence even on heavily hardened or multi-seed BungeeCord/Velocity
 * servers where vanilla full-seed assumptions fail:
 * <ol>
 *   <li><b>CustomGeneratorFingerprinter</b>: Classifies server worldgen stack (Terralith / Tectonic /
 *       Incendium / Nullscape datapack vs Iris / Terra custom ChunkGenerator vs Flat/Anti-Cracker strata).</li>
 *   <li><b>CrossDimensionSeedLinker</b>: Detects whether Overworld, Nether, and The End share a
 *       common seed or run independent per-dimension / sub-server seeds, preventing poisoned joins.</li>
 *   <li><b>EffectiveKeyStructureRadar</b>: Uses cracked {@code K_T = (worldSeed48 + unknownSalt) mod 2^48}
 *       to predict exact {@code (chunkX, chunkZ)} coordinates of unexplored custom structures across
 *       the entire map WITHOUT needing to separate {@code unknownSalt} from {@code worldSeed48}!</li>
 * </ol>
 */
public final class ServerWorldgenIntelligenceEngine {

    public static final long MASK_48 = (1L << 48) - 1L;
    public static final long LCG_MULT = 0x5DEECE66DL;
    public static final long LCG_ADD = 0xBL;
    public static final long REGION_X_MULT = 341873128712L;
    public static final long REGION_Z_MULT = 132897987541L;

    private ServerWorldgenIntelligenceEngine() {}

    public enum GeneratorFamily {
        DATAPACK_NOISE_ROUTER_TERRALITH_LIKE,
        DATAPACK_EXTENDED_HEIGHT_TECTONIC_LIKE,
        DATAPACK_CUSTOM_NETHER_INCENDIUM_LIKE,
        DATAPACK_CUSTOM_END_NULLSCAPE_LIKE,
        PLUGIN_CUSTOM_CHUNK_GENERATOR_IRIS_TERRA,
        VANILLA_COMPATIBLE_NOISE
    }

    public enum BedrockRuleStatus {
        STANDARD_XOROSHIRO_GRADIENT,
        MODIFIED_FLAT_BEDROCK,
        ANTI_CRACKER_RANDOMIZED_OR_UNKNOWN
    }

    public record GeneratorFingerprint(
            String dimension,
            GeneratorFamily family,
            BedrockRuleStatus bedrockStatus,
            double customBiomeRatio,
            double surfaceRoughnessStd,
            String actionableStrategy
    ) {}

    public enum CrossDimRelation {
        SHARED_WORLD_SEED_CONFIRMED,
        INDEPENDENT_SUBSERVER_OR_MULTIVERSE_SEEDS,
        HASH_SPOOFED_REQUIRES_EFFECTIVE_KEY_CHECK
    }

    public record DimensionEvidenceSummary(
            String dimension,
            OptionalLong biomeZoomSeedHash,
            OptionalLong crackedLow48OrEffectiveKey,
            Long knownStructureSalt
    ) {}

    public record CrossDimensionAudit(
            CrossDimRelation relation,
            Map<String, Integer> isolatedBucketIds,
            String explanation
    ) {
        public CrossDimensionAudit {
            isolatedBucketIds = Map.copyOf(isolatedBucketIds);
        }
    }

    public record PredictedStructureTarget(
            int regionX,
            int regionZ,
            int chunkX,
            int chunkZ,
            int blockCenterX,
            int blockCenterZ,
            double distanceBlocksFromOrigin
    ) {}

    /**
     * Classifies the target server's custom worldgen engine from client-observed biomes, height profile, and strata.
     */
    public static GeneratorFingerprint fingerprintDimension(
            String dimension,
            int minY,
            int maxYExclusive,
            Map<String, Long> biomeCounts,
            List<Integer> sampleSurfaceHeights,
            int bedrockTrueAtTransitionLayer,
            int bedrockTotalAtTransitionLayer
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(biomeCounts, "biomeCounts");
        Objects.requireNonNull(sampleSurfaceHeights, "sampleSurfaceHeights");

        long totalBiomes = 0L;
        long customBiomes = 0L;
        boolean hasTerralith = false, hasTectonic = false, hasIncendium = false, hasNullscape = false, hasIrisTerra = false;

        for (Map.Entry<String, Long> kv : biomeCounts.entrySet()) {
            String id = kv.getKey().toLowerCase();
            long cnt = Math.max(0L, kv.getValue());
            totalBiomes += cnt;
            if (!id.startsWith("minecraft:")) customBiomes += cnt;
            if (id.startsWith("terralith:")) hasTerralith = true;
            if (id.startsWith("tectonic:")) hasTectonic = true;
            if (id.startsWith("incendium:")) hasIncendium = true;
            if (id.startsWith("nullscape:")) hasNullscape = true;
            if (id.startsWith("iris:") || id.startsWith("terra:")) hasIrisTerra = true;
        }
        double customRatio = totalBiomes == 0 ? 0.0 : (customBiomes / (double) totalBiomes);

        double meanH = sampleSurfaceHeights.stream().mapToInt(Integer::intValue).average().orElse(64.0);
        double varH = sampleSurfaceHeights.stream()
                .mapToDouble(h -> (h - meanH) * (h - meanH)).average().orElse(0.0);
        double stdH = Math.sqrt(varH);

        BedrockRuleStatus bedrockStatus;
        if (bedrockTotalAtTransitionLayer < 20) {
            bedrockStatus = BedrockRuleStatus.ANTI_CRACKER_RANDOMIZED_OR_UNKNOWN;
        } else {
            double p = bedrockTrueAtTransitionLayer / (double) bedrockTotalAtTransitionLayer;
            if (bedrockTrueAtTransitionLayer == 0 || bedrockTrueAtTransitionLayer == bedrockTotalAtTransitionLayer) {
                bedrockStatus = BedrockRuleStatus.MODIFIED_FLAT_BEDROCK;
            } else if (p >= 0.08 && p <= 0.38) {
                bedrockStatus = BedrockRuleStatus.STANDARD_XOROSHIRO_GRADIENT;
            } else {
                bedrockStatus = BedrockRuleStatus.ANTI_CRACKER_RANDOMIZED_OR_UNKNOWN;
            }
        }

        GeneratorFamily family;
        String strategy;
        if (hasIrisTerra) {
            family = GeneratorFamily.PLUGIN_CUSTOM_CHUNK_GENERATOR_IRIS_TERRA;
            strategy = "检测到 Iris/Terra 插件接管生成器 原版 6D NoiseRouter 已替换 应专注提取有效遗迹键 K_T 预测同类建筑或尝试基岩层检验 ";
        } else if (hasTectonic || minY < -64 || maxYExclusive > 384) {
            family = GeneratorFamily.DATAPACK_EXTENDED_HEIGHT_TECTONIC_LIKE;
            strategy = "检测到扩展建筑高度数据包 如 Tectonic 使用动态 minY 4 基岩针 无 JSON 6D 气候超盒压缩联合破译 ";
        } else if (hasIncendium || ("minecraft:the_nether".equals(dimension) && customRatio > 0.15)) {
            family = GeneratorFamily.DATAPACK_CUSTOM_NETHER_INCENDIUM_LIKE;
            strategy = "检测到自定义下界数据包 如 Incendium 优先采集 Y 123 顶板基岩梯度 盲推下界自定义建筑格网 ";
        } else if (hasNullscape || ("minecraft:the_end".equals(dimension) && customRatio > 0.15)) {
            family = GeneratorFamily.DATAPACK_CUSTOM_END_NULLSCAPE_LIKE;
            strategy = "检测到自定义末地数据包 如 Nullscape 启用 TRIANGULAR bound 9 末地城逆步长 中心虚空环排除约束 ";
        } else if (hasTerralith || customRatio > 0.05) {
            family = GeneratorFamily.DATAPACK_NOISE_ROUTER_TERRALITH_LIKE;
            strategy = "检测到 MultiNoise 自定义主世界数据包 如 Terralith 启用未知 Salt 亨泽尔盲解 零 JSON 6D 气候对数体积压缩 ";
        } else {
            family = GeneratorFamily.VANILLA_COMPATIBLE_NOISE;
            strategy = "群系命名空间与高度边界兼容原版 可直接运行全链路 P47/P48 快速通道 ";
        }

        return new GeneratorFingerprint(dimension, family, bedrockStatus, customRatio, stdH, strategy);
    }

    /**
     * Audits whether multiple dimensions on a server share the same world seed or are isolated sub-servers.
     */
    public static CrossDimensionAudit auditCrossDimensionLinkage(List<DimensionEvidenceSummary> dims) {
        Objects.requireNonNull(dims, "dims");
        Map<String, Integer> buckets = new HashMap<>();
        if (dims.size() <= 1) {
            dims.forEach(d -> buckets.put(d.dimension(), 0));
            return new CrossDimensionAudit(
                    CrossDimRelation.HASH_SPOOFED_REQUIRES_EFFECTIVE_KEY_CHECK,
                    buckets,
                    "当前仅采集单个维度证据 暂按单桶处理"
            );
        }

        // 1. Compare resolved low48 world seeds if structure salts are known across >= 2 dimensions
        Long refLow48 = null;
        boolean low48Mismatch = false;
        boolean low48Matched = false;
        for (DimensionEvidenceSummary d : dims) {
            if (d.crackedLow48OrEffectiveKey().isPresent() && d.knownStructureSalt() != null) {
                long impliedLow48 = (d.crackedLow48OrEffectiveKey().getAsLong() - d.knownStructureSalt()) & MASK_48;
                if (refLow48 == null) {
                    refLow48 = impliedLow48;
                } else if (refLow48 != impliedLow48) {
                    low48Mismatch = true;
                } else {
                    low48Matched = true;
                }
            }
        }

        if (low48Mismatch) {
            for (int i = 0; i < dims.size(); i++) buckets.put(dims.get(i).dimension(), i);
            return new CrossDimensionAudit(
                    CrossDimRelation.INDEPENDENT_SUBSERVER_OR_MULTIVERSE_SEEDS,
                    buckets,
                    "跨维度低 48 位结构种子不一致 确认服务器对不同维度使用了独立种子 如跨服子端或 Multiverse 已自动按维度隔离分桶 "
            );
        }
        if (low48Matched) {
            dims.forEach(d -> buckets.put(d.dimension(), 0));
            return new CrossDimensionAudit(
                    CrossDimRelation.SHARED_WORLD_SEED_CONFIRMED,
                    buckets,
                    "跨维度结构低 48 位完全吻合 确认主世界/下界/末地共享同一底层种子 可安全联立全维度证据加速破译 "
            );
        }

        // 2. Fallback: inspect client-received biomeZoomSeed hashes across dimensions
        Long firstHash = null;
        boolean hashDiff = false;
        for (DimensionEvidenceSummary d : dims) {
            if (d.biomeZoomSeedHash().isPresent()) {
                long h = d.biomeZoomSeedHash().getAsLong();
                if (firstHash == null) firstHash = h;
                else if (firstHash != h) hashDiff = true;
            }
        }
        if (hashDiff) {
            for (int i = 0; i < dims.size(); i++) buckets.put(dims.get(i).dimension(), i);
            return new CrossDimensionAudit(
                    CrossDimRelation.INDEPENDENT_SUBSERVER_OR_MULTIVERSE_SEEDS,
                    buckets,
                    "不同维度下发的 biomeZoomSeed 哈希不同 各维度极可能拥有独立种子或按维度加盐 已自动分桶隔离防止交叉污染 "
            );
        }

        dims.forEach(d -> buckets.put(d.dimension(), 0));
        return new CrossDimensionAudit(
                CrossDimRelation.HASH_SPOOFED_REQUIRES_EFFECTIVE_KEY_CHECK,
                buckets,
                "各维度 biomeZoomSeed 相同 同源种子或全局统一混淆值 待双维度有效键收敛后自动终审 "
        );
    }

    /**
     * ZERO-SALT-KNOWLEDGE RADAR EXPLOIT:
     * Given a cracked {@code effectiveKey48 = (worldSeed48 + secretCustomSalt) mod 2^48} and
     * inferred {@code (spacing, separation)}, predicts exact structure coordinates in unvisited
     * regions around {@code (originBlockX, originBlockZ)} WITHOUT knowing {@code secretCustomSalt}!
     */
    public static List<PredictedStructureTarget> predictUnexploredStructuresFromEffectiveKey(
            long effectiveKey48,
            int spacing,
            int separation,
            boolean triangularSpread,
            int originBlockX,
            int originBlockZ,
            int regionRadius
    ) {
        if (spacing <= separation || separation < 0 || regionRadius < 1 || regionRadius > 32) {
            throw new IllegalArgumentException("Invalid radar prediction parameters");
        }
        int bound = spacing - separation;
        int centerRx = Math.floorDiv(originBlockX >> 4, spacing);
        int centerRz = Math.floorDiv(originBlockZ >> 4, spacing);
        List<PredictedStructureTarget> targets = new ArrayList<>();

        for (int rx = centerRx - regionRadius; rx <= centerRx + regionRadius; rx++) {
            for (int rz = centerRz - regionRadius; rz <= centerRz + regionRadius; rz++) {
                HenselCrtLow48Solver.OffsetPair off;
                if (triangularSpread) {
                    off = CustomWorldgenSeedCracker.exactTriangularOffset(effectiveKey48, rx, rz, 0, bound);
                } else {
                    HenselCrtLow48Solver.Spec zeroSaltSpec = new HenselCrtLow48Solver.Spec("radar:target", spacing, separation, 0);
                    off = HenselCrtLow48Solver.exactOffset(effectiveKey48, rx, rz, zeroSaltSpec);
                }
                int cx = rx * spacing + off.dx();
                int cz = rz * spacing + off.dz();
                int bx = cx * 16 + 8;
                int bz = cz * 16 + 8;
                double dist = Math.hypot((double) bx - originBlockX, (double) bz - originBlockZ);
                targets.add(new PredictedStructureTarget(rx, rz, cx, cz, bx, bz, Math.round(dist * 10.0) / 10.0));
            }
        }
        targets.sort(Comparator.comparingDouble(PredictedStructureTarget::distanceBlocksFromOrigin));
        return List.copyOf(targets);
    }
}
