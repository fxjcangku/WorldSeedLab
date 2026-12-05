package io.github.fxjcangku.worldseedlab.client.probe;

import io.github.fxjcangku.worldseedlab.core.solver.CustomWorldgenSeedCracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Multi-channel cave-guarded strata and End pillar probe for Minecraft 26.2 and 26.3
 */
public final class ClientStrataGradientProbe {

    public static final int MAX_SAMPLES = 320;

    public record ChannelSpec(
            String dimension,
            String gradientId,
            int anchorFullY,
            int anchorZeroY
    ) {
        public ChannelSpec {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(gradientId, "gradientId");
        }
    }

    private static final Set<Block> NATIVE_HOST_ROCKS = Set.of(
            Blocks.DEEPSLATE,
            Blocks.STONE,
            Blocks.TUFF,
            Blocks.GRANITE,
            Blocks.DIORITE,
            Blocks.ANDESITE,
            Blocks.NETHERRACK,
            Blocks.BLACKSTONE,
            Blocks.BASALT,
            Blocks.SOUL_SAND,
            Blocks.SOUL_SOIL
    );

    private static final Set<Block> UPPER_STONE_HOST = Set.of(
            Blocks.STONE,
            Blocks.GRANITE,
            Blocks.DIORITE,
            Blocks.ANDESITE
    );

    private final Map<ChannelSpec, CopyOnWriteArrayList<CustomWorldgenSeedCracker.StrataSample>> channels =
            new ConcurrentHashMap<>();
    private volatile ChannelSpec lastActiveChannel =
            new ChannelSpec("minecraft:overworld", "minecraft:bedrock_floor", -64, -59);

    public String smartSampleAroundPlayer(Minecraft client, WorldProbeController.MapAccess access) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            return "当前未进入世界 无法采集岩层样本";
        }
        String dim = access.dimension();
        if ("minecraft:the_end".equals(dim)) {
            Optional<int[]> pillars = scanEndPillarsIfLoaded(client, access);
            if (pillars.isPresent()) {
                return "末地无基岩渐变层 已在主岛识别 10 根黑曜石柱高度 请点击记末地柱";
            }
            return "末地无基岩渐变层 请靠近主岛中心扫黑曜石柱或在远岛记末地城";
        }

        List<String> reports = new ArrayList<>();
        if ("minecraft:the_nether".equals(dim)) {
            reports.add(sampleBedrockChannel(level, client.player.getBlockX(), client.player.getBlockZ(),
                    new ChannelSpec(dim, "minecraft:bedrock_floor", access.minY(), access.minY() + 5),
                    new int[]{access.minY() + 1, access.minY() + 2, access.minY() + 3, access.minY() + 4}));
            if (access.maxYExclusive() >= 64) {
                int top = access.maxYExclusive();
                reports.add(sampleBedrockChannel(level, client.player.getBlockX(), client.player.getBlockZ(),
                        new ChannelSpec(dim, "minecraft:bedrock_roof", top - 1, top - 6),
                        new int[]{top - 2, top - 3, top - 4, top - 5}));
            }
        } else {
            reports.add(sampleBedrockChannel(level, client.player.getBlockX(), client.player.getBlockZ(),
                    new ChannelSpec(dim, "minecraft:bedrock_floor", access.minY(), access.minY() + 5),
                    new int[]{access.minY() + 1, access.minY() + 2, access.minY() + 3, access.minY() + 4}));
            if ("minecraft:overworld".equals(dim) && access.minY() <= 0 && access.maxYExclusive() > 8) {
                reports.add(sampleDeepslateChannel(level, client.player.getBlockX(), client.player.getBlockZ(), dim));
            }
        }
        return String.join(" ", reports);
    }

    public void autoTickSample(Minecraft client, WorldProbeController.MapAccess access) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) return;
        String dim = access.dimension();
        if ("minecraft:the_end".equals(dim)) return;

        int bx = client.player.getBlockX();
        int bz = client.player.getBlockZ();
        if ("minecraft:the_nether".equals(dim)) {
            sampleBedrockChannel(level, bx, bz,
                    new ChannelSpec(dim, "minecraft:bedrock_floor", access.minY(), access.minY() + 5),
                    new int[]{access.minY() + 1, access.minY() + 2, access.minY() + 3, access.minY() + 4});
            if (access.maxYExclusive() >= 64) {
                int top = access.maxYExclusive();
                sampleBedrockChannel(level, bx, bz,
                        new ChannelSpec(dim, "minecraft:bedrock_roof", top - 1, top - 6),
                        new int[]{top - 2, top - 3, top - 4, top - 5});
            }
        } else {
            sampleBedrockChannel(level, bx, bz,
                    new ChannelSpec(dim, "minecraft:bedrock_floor", access.minY(), access.minY() + 5),
                    new int[]{access.minY() + 1, access.minY() + 2, access.minY() + 3, access.minY() + 4});
            if ("minecraft:overworld".equals(dim) && access.minY() <= 0 && access.maxYExclusive() > 8) {
                sampleDeepslateChannel(level, bx, bz, dim);
            }
        }
    }

    public String sampleAroundPlayer(Minecraft client, WorldProbeController.MapAccess access) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            return "当前未进入世界 无法采集基岩梯度位";
        }
        String dim = access.dimension();
        if ("minecraft:the_end".equals(dim)) {
            return "末地维度无基岩渐变层 请使用记末地柱或记末地城";
        }

        ChannelSpec spec;
        int[] layerYs;
        if ("minecraft:the_nether".equals(dim) && client.player.getBlockY() > (access.minY() + access.maxYExclusive()) / 2) {
            int top = access.maxYExclusive();
            spec = new ChannelSpec(dim, "minecraft:bedrock_roof", top - 1, top - 6);
            layerYs = new int[]{top - 2, top - 3, top - 4, top - 5};
        } else {
            spec = new ChannelSpec(dim, "minecraft:bedrock_floor", access.minY(), access.minY() + 5);
            layerYs = new int[]{access.minY() + 1, access.minY() + 2, access.minY() + 3, access.minY() + 4};
        }
        return sampleBedrockChannel(level, client.player.getBlockX(), client.player.getBlockZ(), spec, layerYs);
    }

    public String sampleDeepslateAroundPlayer(Minecraft client, WorldProbeController.MapAccess access) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            return "当前未进入世界 无法采集深板岩渐变位";
        }
        String dim = access.dimension();
        if (!"minecraft:overworld".equals(dim)) {
            return "深板岩渐变通道仅适用于主世界维度";
        }
        return sampleDeepslateChannel(level, client.player.getBlockX(), client.player.getBlockZ(), dim);
    }

    private String sampleBedrockChannel(ClientLevel level, int baseX, int baseZ, ChannelSpec spec, int[] layerYs) {
        this.lastActiveChannel = spec;
        var bucket = channels.computeIfAbsent(spec, ignored -> new CopyOnWriteArrayList<>());
        if (bucket.size() >= MAX_SAMPLES) {
            return "基岩通道已满 " + bucket.size();
        }
        int added = 0, skippedCavities = 0;

        outer:
        for (int dx = -24; dx <= 24; dx += 6) {
            for (int dz = -24; dz <= 24; dz += 6) {
                int x = baseX + dx, z = baseZ + dz;
                if (level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) == null) continue;
                for (int sampleY : layerYs) {
                    if (bucket.size() >= MAX_SAMPLES) break outer;
                    if (containsCoord(bucket, x, sampleY, z)) continue;

                    BlockState st = level.getBlockState(new BlockPos(x, sampleY, z));
                    boolean isBedrock = st.is(Blocks.BEDROCK);
                    if (!isBedrock && !NATIVE_HOST_ROCKS.contains(st.getBlock())) {
                        skippedCavities++;
                        continue;
                    }
                    boolean holdout = (bucket.size() % 4 == 3);
                    bucket.add(new CustomWorldgenSeedCracker.StrataSample(x, sampleY, z, isBedrock, holdout));
                    added++;
                }
            }
        }

        long totalTrue = bucket.stream().filter(CustomWorldgenSeedCracker.StrataSample::isGradientBlock).count();
        boolean flatSuspected = bucket.size() >= 24 && (totalTrue == 0 || totalTrue == bucket.size());
        String flatWarn = flatSuspected ? " 检测到平坦基岩已自动启用深板岩后门" : "";
        return "基岩新增 " + added + " 累计 " + bucket.size() + " 过滤空腔 " + skippedCavities + flatWarn;
    }

    private String sampleDeepslateChannel(ClientLevel level, int baseX, int baseZ, String dim) {
        ChannelSpec spec = new ChannelSpec(dim, "minecraft:deepslate", 0, 8);
        this.lastActiveChannel = spec;
        var bucket = channels.computeIfAbsent(spec, ignored -> new CopyOnWriteArrayList<>());
        if (bucket.size() >= MAX_SAMPLES) {
            return "深板岩通道已满 " + bucket.size();
        }
        int[] layerYs = new int[]{1, 2, 3, 4, 5, 6, 7};
        int addedExposed = 0, addedBuried = 0;

        outerExposed:
        for (int dx = -32; dx <= 32; dx += 4) {
            for (int dz = -32; dz <= 32; dz += 4) {
                int x = baseX + dx, z = baseZ + dz;
                if (level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) == null) continue;
                for (int sampleY : layerYs) {
                    if (bucket.size() >= MAX_SAMPLES) break outerExposed;
                    if (containsCoord(bucket, x, sampleY, z)) continue;
                    BlockPos pos = new BlockPos(x, sampleY, z);
                    if (!isCaveExposed(level, pos)) continue;

                    BlockState st = level.getBlockState(pos);
                    boolean isDeepslate = st.is(Blocks.DEEPSLATE);
                    if (!isDeepslate && !UPPER_STONE_HOST.contains(st.getBlock())) {
                        continue;
                    }
                    boolean holdout = (bucket.size() % 4 == 3);
                    bucket.add(new CustomWorldgenSeedCracker.StrataSample(x, sampleY, z, isDeepslate, holdout));
                    addedExposed++;
                }
            }
        }

        if (bucket.size() < 96) {
            outerBuried:
            for (int dx = -24; dx <= 24; dx += 8) {
                for (int dz = -24; dz <= 24; dz += 8) {
                    int x = baseX + dx, z = baseZ + dz;
                    if (level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) == null) continue;
                    for (int sampleY : layerYs) {
                        if (bucket.size() >= 160) break outerBuried;
                        if (containsCoord(bucket, x, sampleY, z)) continue;

                        BlockState st = level.getBlockState(new BlockPos(x, sampleY, z));
                        boolean isDeepslate = st.is(Blocks.DEEPSLATE);
                        if (!isDeepslate && !UPPER_STONE_HOST.contains(st.getBlock())) {
                            continue;
                        }
                        boolean holdout = (bucket.size() % 4 == 3);
                        bucket.add(new CustomWorldgenSeedCracker.StrataSample(x, sampleY, z, isDeepslate, holdout));
                        addedBuried++;
                    }
                }
            }
        }

        return "深板岩新增裸露 " + addedExposed + " 岩芯 " + addedBuried + " 累计 " + bucket.size();
    }

    private static boolean isCaveExposed(ClientLevel level, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            BlockState adj = level.getBlockState(pos.relative(dir));
            if (adj.isAir() || !adj.getFluidState().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public Optional<int[]> scanEndPillarsIfLoaded(Minecraft client, WorldProbeController.MapAccess access) {
        ClientLevel level = client.level;
        if (level == null || !"minecraft:the_end".equals(access.dimension())) {
            return Optional.empty();
        }
        int[] heights = new int[10];
        for (int i = 0; i < 10; i++) {
            double angle = 2.0D * (-Math.PI + (Math.PI / 10.0D) * (double) i);
            int cx = Mth.floor(42.0D * Math.cos(angle));
            int cz = Mth.floor(42.0D * Math.sin(angle));
            if (level.getChunk(cx >> 4, cz >> 4, ChunkStatus.FULL, false) == null) {
                return Optional.empty();
            }
            int topObsidianY = -1;
            for (int y = 110; y >= 65; y--) {
                if (level.getBlockState(new BlockPos(cx, y, cz)).is(Blocks.OBSIDIAN)) {
                    topObsidianY = y;
                    break;
                }
            }
            if (topObsidianY < 70) {
                return Optional.empty();
            }
            int rawH = topObsidianY + 1;
            int snapped = Math.clamp(76 + Math.round((rawH - 76) / 3.0f) * 3, 76, 103);
            heights[i] = snapped;
        }
        return Optional.of(heights);
    }

    private static boolean containsCoord(List<CustomWorldgenSeedCracker.StrataSample> list, int x, int y, int z) {
        for (CustomWorldgenSeedCracker.StrataSample prev : list) {
            if (prev.x() == x && prev.y() == y && prev.z() == z) return true;
        }
        return false;
    }

    public void clear() {
        this.channels.clear();
    }

    public int totalSamplesCount() {
        int sum = 0;
        for (var list : channels.values()) {
            sum += list.size();
        }
        return sum;
    }

    public Map<ChannelSpec, List<CustomWorldgenSeedCracker.StrataSample>> allChannelSnapshots() {
        Map<ChannelSpec, List<CustomWorldgenSeedCracker.StrataSample>> out = new LinkedHashMap<>();
        for (var entry : channels.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                out.put(entry.getKey(), List.copyOf(new ArrayList<>(entry.getValue())));
            }
        }
        return Map.copyOf(out);
    }

    public List<CustomWorldgenSeedCracker.StrataSample> snapshot() {
        var list = channels.get(lastActiveChannel);
        if (list != null && !list.isEmpty()) {
            return List.copyOf(new ArrayList<>(list));
        }
        for (var v : channels.values()) {
            if (!v.isEmpty()) return List.copyOf(new ArrayList<>(v));
        }
        return List.of();
    }

    public String activeGradientId() { return lastActiveChannel.gradientId(); }
    public int anchorFullY() { return lastActiveChannel.anchorFullY(); }
    public int anchorZeroY() { return lastActiveChannel.anchorZeroY(); }
    public String dimensionId() { return lastActiveChannel.dimension(); }
}
