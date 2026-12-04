package io.github.fxjcangku.worldseedlab.core.recognition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P2.6 / P4.6 稀疏方块指纹与人工设施防误报分类器。
 *
 * <p>严格只读统计客户端已加载方块计数，不读取村民、箱子、NBT、矿物分布或服务端元数据。
 * “材料组合相符”只表示应当近距离继续观察，不等于 Minecraft 结构起点已确定。
 */
public final class StructureSignatureDetector {
    private StructureSignatureDetector() {}

    public static List<StructureCandidate> classify(Map<String, Integer> blocks,
                                                    int scannedCells) {
        return classifyWithGeometry(blocks, scannedCells, 8, 4);
    }

    public static List<StructureCandidate> classifyWithGeometry(
            Map<String, Integer> blocks,
            int scannedCells,
            int verticalSpanBlocks,
            int occupiedQuadrants
    ) {
        Objects.requireNonNull(blocks);
        if (scannedCells < 32 || scannedCells > 8192) {
            throw new IllegalArgumentException("scan cell count outside supported range");
        }
        for (var e : blocks.entrySet()) {
            if (e.getValue() == null || e.getValue() < 0) {
                throw new IllegalArgumentException("negative signature count");
            }
        }

        boolean artificialContaminated = hasArtificialFacilityMarkers(blocks);
        boolean flatOrPointDecoration = verticalSpanBlocks < 3 || occupiedQuadrants < 2;
        boolean downgradeStrongGrade = artificialContaminated || flatOrPointDecoration;
        String guardNote = artificialContaminated
                ? "；检测到漏斗/信标/混凝土等人工设施方块，已降级防误报"
                : (flatOrPointDecoration ? "；垂直层高或象限展布过窄，疑似平铺装饰，已降级" : "");

        List<StructureCandidate> found = new ArrayList<>();

        int prismarine = count(blocks, "minecraft:prismarine")
                + count(blocks, "minecraft:prismarine_bricks");
        int dark = count(blocks, "minecraft:dark_prismarine");
        int lamps = count(blocks, "minecraft:sea_lantern");
        if (prismarine >= 18 && dark + lamps >= 3) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:prismarine", "minecraft:prismarine_bricks",
                    "minecraft:dark_prismarine", "minecraft:sea_lantern");
            boolean strong = prismarine >= 35 && dark >= 4 && lamps >= 2 && !downgradeStrongGrade;
            found.add(new StructureCandidate("minecraft:monument",
                    strong ? StructureCandidate.Grade.MATERIAL_PATTERN : StructureCandidate.Grade.WEAK,
                    evidence, prismarine + dark + lamps,
                    trimExplanation("海洋神殿材料组合；仍可能来自人工建筑或自定义生成" + guardNote)));
        }

        int desertStone = count(blocks, "minecraft:sandstone")
                + count(blocks, "minecraft:smooth_sandstone")
                + count(blocks, "minecraft:cut_sandstone")
                + count(blocks, "minecraft:chiseled_sandstone");
        int patterned = count(blocks, "minecraft:orange_terracotta")
                + count(blocks, "minecraft:blue_terracotta");
        int carved = count(blocks, "minecraft:chiseled_sandstone")
                + count(blocks, "minecraft:cut_sandstone");
        if (desertStone >= 18 && patterned >= 3 && carved >= 3) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:sandstone", "minecraft:smooth_sandstone",
                    "minecraft:cut_sandstone", "minecraft:chiseled_sandstone",
                    "minecraft:orange_terracotta", "minecraft:blue_terracotta");
            boolean strong = desertStone >= 32 && patterned >= 7 && carved >= 6 && !downgradeStrongGrade;
            found.add(new StructureCandidate("minecraft:desert_pyramid",
                    strong ? StructureCandidate.Grade.MATERIAL_PATTERN : StructureCandidate.Grade.WEAK,
                    evidence, desertStone + patterned,
                    trimExplanation("沙漠神殿装饰组合；无法单凭材料确定自然生成或模板原点" + guardNote)));
        }

        int darkOakLogs = count(blocks, "minecraft:dark_oak_log");
        int darkOakTrim = count(blocks, "minecraft:dark_oak_planks")
                + count(blocks, "minecraft:dark_oak_stairs")
                + count(blocks, "minecraft:dark_oak_fence")
                + count(blocks, "minecraft:dark_oak_slab");
        int birchPlanks = count(blocks, "minecraft:birch_planks");
        int outpostStone = count(blocks, "minecraft:cobblestone")
                + count(blocks, "minecraft:mossy_cobblestone");
        if (darkOakLogs >= 10 && darkOakTrim >= 12 && birchPlanks >= 4 && outpostStone >= 10) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:dark_oak_log", "minecraft:dark_oak_planks",
                    "minecraft:dark_oak_stairs", "minecraft:dark_oak_fence",
                    "minecraft:birch_planks", "minecraft:cobblestone",
                    "minecraft:mossy_cobblestone");
            boolean strong = darkOakLogs >= 20 && darkOakTrim >= 22
                    && birchPlanks >= 8 && outpostStone >= 18 && !downgradeStrongGrade;
            found.add(new StructureCandidate("minecraft:pillager_outpost",
                    strong ? StructureCandidate.Grade.MATERIAL_PATTERN : StructureCandidate.Grade.WEAK,
                    evidence, darkOakLogs + darkOakTrim + birchPlanks + outpostStone,
                    trimExplanation("掠夺者前哨站深色橡木与桦木哨塔特征；需结合几何轮廓排除玩家哨塔" + guardNote)));
        }

        int mossyCobble = count(blocks, "minecraft:mossy_cobblestone");
        int plainCobble = count(blocks, "minecraft:cobblestone");
        int chiseledBricks = count(blocks, "minecraft:chiseled_stone_bricks");
        int jungleTraps = count(blocks, "minecraft:dispenser")
                + count(blocks, "minecraft:sticky_piston")
                + count(blocks, "minecraft:lever")
                + count(blocks, "minecraft:tripwire_hook");
        if (mossyCobble >= 14 && plainCobble >= 14 && chiseledBricks >= 2 && jungleTraps >= 2) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:mossy_cobblestone", "minecraft:cobblestone",
                    "minecraft:chiseled_stone_bricks", "minecraft:dispenser",
                    "minecraft:sticky_piston", "minecraft:lever", "minecraft:tripwire_hook");
            boolean strong = mossyCobble >= 26 && plainCobble >= 24
                    && chiseledBricks >= 3 && jungleTraps >= 4 && !downgradeStrongGrade;
            found.add(new StructureCandidate("minecraft:jungle_pyramid",
                    strong ? StructureCandidate.Grade.MATERIAL_PATTERN : StructureCandidate.Grade.WEAK,
                    evidence, mossyCobble + plainCobble + chiseledBricks + jungleTraps,
                    trimExplanation("丛林神庙苔石与机关红石组合；仍需核验模板尺寸与朝向" + guardNote)));
        }

        int snowBlocks = count(blocks, "minecraft:snow_block");
        int iglooCarpet = count(blocks, "minecraft:white_carpet")
                + count(blocks, "minecraft:light_gray_carpet")
                + count(blocks, "minecraft:red_carpet");
        int iglooIce = count(blocks, "minecraft:ice") + count(blocks, "minecraft:packed_ice");
        int iglooInterior = count(blocks, "minecraft:redstone_torch")
                + count(blocks, "minecraft:furnace")
                + count(blocks, "minecraft:crafting_table");
        if (snowBlocks >= 16 && iglooCarpet >= 4 && iglooIce >= 2 && iglooInterior >= 1) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:snow_block", "minecraft:white_carpet",
                    "minecraft:light_gray_carpet", "minecraft:red_carpet",
                    "minecraft:ice", "minecraft:packed_ice",
                    "minecraft:redstone_torch", "minecraft:furnace");
            found.add(new StructureCandidate("minecraft:igloo",
                    StructureCandidate.Grade.WEAK, evidence,
                    snowBlocks + iglooCarpet + iglooIce,
                    trimExplanation("雪屋积雪块与冰窗内饰组合候选；小型雪地庇护所亦可能重合" + guardNote)));
        }

        int sprucePlanks = count(blocks, "minecraft:spruce_planks");
        int oakLogs = count(blocks, "minecraft:oak_log");
        int cauldron = count(blocks, "minecraft:cauldron");
        int hutProps = count(blocks, "minecraft:crafting_table")
                + count(blocks, "minecraft:potted_red_mushroom")
                + count(blocks, "minecraft:oak_fence");
        if (sprucePlanks >= 14 && oakLogs >= 4 && cauldron >= 1 && hutProps >= 1) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:spruce_planks", "minecraft:oak_log",
                    "minecraft:cauldron", "minecraft:crafting_table",
                    "minecraft:potted_red_mushroom", "minecraft:oak_fence");
            found.add(new StructureCandidate("minecraft:swamp_hut",
                    StructureCandidate.Grade.WEAK, evidence,
                    sprucePlanks + oakLogs + cauldron,
                    trimExplanation("沼泽女巫小屋云杉木与炼药锅组合候选；不可单凭材料定界" + guardNote)));
        }

        int darkPlanks = count(blocks, "minecraft:dark_oak_planks");
        int mansionCarpet = count(blocks, "minecraft:red_carpet")
                + count(blocks, "minecraft:white_carpet");
        int bookshelves = count(blocks, "minecraft:bookshelf");
        if (darkPlanks >= 32 && plainCobble >= 24 && birchPlanks >= 12
                && mansionCarpet >= 6 && bookshelves >= 4) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:dark_oak_planks", "minecraft:birch_planks",
                    "minecraft:cobblestone", "minecraft:red_carpet",
                    "minecraft:white_carpet", "minecraft:bookshelf");
            found.add(new StructureCandidate("minecraft:woodland_mansion",
                    StructureCandidate.Grade.WEAK, evidence,
                    darkPlanks + birchPlanks + mansionCarpet + bookshelves,
                    trimExplanation("林地府邸大规模深色橡木与地毯书架特征；需排除大型玩家庄园" + guardNote)));
        }

        int planks = suffixCount(blocks, "_planks");
        int stairs = suffixCount(blocks, "_stairs");
        int trapdoors = suffixCount(blocks, "_trapdoor");
        int water = count(blocks, "minecraft:water");
        if (planks >= 18 && stairs >= 4 && trapdoors >= 2 && water >= 12) {
            Map<String, Integer> evidence = new HashMap<>();
            for (var e : blocks.entrySet()) {
                String id = e.getKey();
                if ((id.endsWith("_planks") || id.endsWith("_stairs")
                        || id.endsWith("_trapdoor") || id.equals("minecraft:water"))
                        && !id.contains("_ore") && !id.contains(":ore")
                        && e.getValue() > 0 && evidence.size() < 16) {
                    evidence.put(id, e.getValue());
                }
            }
            found.add(new StructureCandidate("minecraft:shipwreck",
                    StructureCandidate.Grade.WEAK, evidence,
                    planks + stairs + trapdoors,
                    trimExplanation("水域木质建筑线索；船坞、住宅同样可能命中，不可直接用于种子推导" + guardNote)));
        }

        int warmTrim = count(blocks, "minecraft:sandstone_stairs")
                + count(blocks, "minecraft:sandstone_slab")
                + count(blocks, "minecraft:smooth_sandstone_stairs")
                + count(blocks, "minecraft:smooth_sandstone_slab")
                + count(blocks, "minecraft:cut_sandstone_slab");
        if (water >= 12 && desertStone >= 14 && warmTrim >= 4 && patterned < 3) {
            Map<String, Integer> warm = witnesses(blocks,
                    "minecraft:sandstone", "minecraft:cut_sandstone",
                    "minecraft:smooth_sandstone", "minecraft:chiseled_sandstone",
                    "minecraft:sandstone_stairs", "minecraft:sandstone_slab",
                    "minecraft:smooth_sandstone_stairs", "minecraft:smooth_sandstone_slab",
                    "minecraft:cut_sandstone_slab", "minecraft:water");
            found.add(new StructureCandidate("minecraft:ocean_ruin_warm",
                    StructureCandidate.Grade.WEAK, warm,
                    desertStone + warmTrim,
                    trimExplanation("暖水海底遗迹候选：砂岩构件/台阶/半砖与水共现；可能是海床改造" + guardNote)));
        }

        int coldBricks = count(blocks, "minecraft:stone_bricks")
                + count(blocks, "minecraft:mossy_stone_bricks")
                + count(blocks, "minecraft:cracked_stone_bricks");
        int weathered = count(blocks, "minecraft:mossy_stone_bricks")
                + count(blocks, "minecraft:cracked_stone_bricks");
        int coldRuinsDebris = count(blocks, "minecraft:gravel")
                + count(blocks, "minecraft:cobblestone")
                + count(blocks, "minecraft:mossy_cobblestone");
        if (water >= 12 && coldBricks >= 10 && weathered >= 4 && coldRuinsDebris >= 6) {
            Map<String, Integer> cold = witnesses(blocks,
                    "minecraft:stone_bricks", "minecraft:mossy_stone_bricks",
                    "minecraft:cracked_stone_bricks", "minecraft:gravel",
                    "minecraft:cobblestone", "minecraft:mossy_cobblestone",
                    "minecraft:water");
            found.add(new StructureCandidate("minecraft:ocean_ruin_cold",
                    StructureCandidate.Grade.WEAK, cold,
                    coldBricks + weathered,
                    trimExplanation("冷水海底遗迹候选：石砖风化组合与水共现；无法证明原版生成起点" + guardNote)));
        }

        int obsidian = count(blocks, "minecraft:obsidian");
        int crying = count(blocks, "minecraft:crying_obsidian");
        int magma = count(blocks, "minecraft:magma_block");
        int netherrack = count(blocks, "minecraft:netherrack");
        int portalTrim = count(blocks, "minecraft:iron_bars")
                + count(blocks, "minecraft:gold_block")
                + count(blocks, "minecraft:chiseled_stone_bricks");
        if (water >= 8 && obsidian >= 8 && crying >= 2 && magma >= 3) {
            found.add(new StructureCandidate("minecraft:ruined_portal",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:obsidian", "minecraft:crying_obsidian",
                            "minecraft:magma_block", "minecraft:water"),
                    obsidian + crying + magma,
                    trimExplanation("水下废弃传送门材料候选；并非结构自然来源验证" + guardNote)));
        } else if (obsidian >= 6 && crying >= 1 && netherrack >= 6 && (magma + portalTrim) >= 2) {
            found.add(new StructureCandidate("minecraft:ruined_portal",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:obsidian", "minecraft:crying_obsidian",
                            "minecraft:netherrack", "minecraft:magma_block",
                            "minecraft:iron_bars", "minecraft:gold_block"),
                    obsidian + crying + netherrack + magma,
                    trimExplanation("陆地废弃传送门黑曜石与下界岩底座线索；需排除人工传送门遗迹" + guardNote)));
        }

        int sculk = count(blocks, "minecraft:sculk")
                + count(blocks, "minecraft:sculk_bricks")
                + count(blocks, "minecraft:sculk_catalyst");
        int reinforced = count(blocks, "minecraft:reinforced_deepslate");
        if (sculk >= 15 && reinforced >= 2) {
            found.add(new StructureCandidate("minecraft:ancient_city",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:sculk",
                            "minecraft:sculk_bricks", "minecraft:sculk_catalyst",
                            "minecraft:reinforced_deepslate"),
                    sculk + reinforced,
                    trimExplanation("远古城市特殊材料线索；未知生成器与人工建造仍不可排除" + guardNote)));
        }

        int tuff = count(blocks, "minecraft:tuff_bricks")
                + count(blocks, "minecraft:polished_tuff");
        int copper = count(blocks, "minecraft:copper_grate")
                + count(blocks, "minecraft:copper_bulb")
                + count(blocks, "minecraft:exposed_copper_grate");
        int trialSpawner = count(blocks, "minecraft:trial_spawner");
        if (trialSpawner >= 1 && tuff >= 10 && copper >= 4) {
            found.add(new StructureCandidate("minecraft:trial_chambers",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:tuff_bricks", "minecraft:polished_tuff",
                            "minecraft:copper_grate", "minecraft:copper_bulb",
                            "minecraft:exposed_copper_grate", "minecraft:trial_spawner"),
                    tuff + copper + trialSpawner,
                    trimExplanation("试炼密室材料组合候选，不证明真实结构生成来源" + guardNote)));
        }

        int endCityPurpur = count(blocks, "minecraft:purpur_block")
                + count(blocks, "minecraft:purpur_pillar")
                + count(blocks, "minecraft:purpur_stairs");
        int endRod = count(blocks, "minecraft:end_rod");
        if (endCityPurpur >= 18 && endRod >= 3) {
            found.add(new StructureCandidate("minecraft:end_city",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:purpur_block",
                            "minecraft:purpur_pillar", "minecraft:purpur_stairs",
                            "minecraft:end_rod"),
                    endCityPurpur + endRod,
                    trimExplanation("末地城材料候选；未核验自然来源和起始区块" + guardNote)));
        }

        int fortress = count(blocks, "minecraft:nether_bricks");
        int fortressTrim = count(blocks, "minecraft:nether_brick_fence")
                + count(blocks, "minecraft:nether_brick_stairs");
        if (fortress >= 20 && fortressTrim >= 8) {
            found.add(new StructureCandidate("minecraft:fortress",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:nether_bricks",
                            "minecraft:nether_brick_fence", "minecraft:nether_brick_stairs"),
                    fortress + fortressTrim,
                    trimExplanation("下界要塞材料线索，不能排除玩家建筑" + guardNote)));
        }

        int bastion = count(blocks, "minecraft:polished_blackstone_bricks")
                + count(blocks, "minecraft:cracked_polished_blackstone_bricks");
        int gilded = count(blocks, "minecraft:gilded_blackstone");
        if (bastion >= 20 && gilded >= 3) {
            found.add(new StructureCandidate("minecraft:bastion_remnant",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:polished_blackstone_bricks",
                            "minecraft:cracked_polished_blackstone_bricks",
                            "minecraft:gilded_blackstone"),
                    bastion + gilded,
                    trimExplanation("堡垒遗迹材料候选，未知Salt和生成器状态不变" + guardNote)));
        }
        return List.copyOf(found);
    }

    public static boolean hasArtificialFacilityMarkers(Map<String, Integer> blocks) {
        Objects.requireNonNull(blocks);
        if (count(blocks, "minecraft:beacon") >= 1
                || count(blocks, "minecraft:conduit") >= 1
                || count(blocks, "minecraft:ender_chest") >= 1
                || count(blocks, "minecraft:enchanting_table") >= 1
                || count(blocks, "minecraft:command_block") >= 1
                || count(blocks, "minecraft:hopper") >= 2
                || count(blocks, "minecraft:observer") >= 3) {
            return true;
        }
        int shulkers = suffixCount(blocks, "shulker_box");
        int concrete = suffixCount(blocks, "_concrete");
        int glazed = suffixCount(blocks, "_glazed_terracotta");
        return shulkers >= 1 || concrete >= 6 || glazed >= 6;
    }

    private static String trimExplanation(String text) {
        return text.length() <= 240 ? text : text.substring(0, 240);
    }

    private static int count(Map<String, Integer> blocks, String key) {
        return blocks.getOrDefault(key, 0);
    }

    private static int suffixCount(Map<String, Integer> blocks, String suffix) {
        int total = 0;
        for (var e : blocks.entrySet()) {
            if (e.getKey().startsWith("minecraft:") && e.getKey().endsWith(suffix)) {
                total += e.getValue();
            }
        }
        return total;
    }

    private static Map<String, Integer> witnesses(Map<String, Integer> blocks, String... keys) {
        Map<String, Integer> result = new HashMap<>();
        for (String key : keys) {
            int n = count(blocks, key);
            if (n > 0 && result.size() < 16) {
                result.put(key, n);
            }
        }
        return result;
    }
}
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * P2.6 原创稀疏方块指纹分类器。没有读取村民、箱子、NBT、矿物分布或服务端元数据。
 *
 * <p>“材料组合相符”只表示应当近距离继续观察，不等于 Minecraft 结构起点已确定。
 * 自定义地图和玩家建造可能复制完全相同的材料，因此所有结果仅为候选。
 */
public final class StructureSignatureDetector {
    private StructureSignatureDetector() {}

    public static List<StructureCandidate> classify(Map<String, Integer> blocks,
                                                    int scannedCells) {
        Objects.requireNonNull(blocks);
        if (scannedCells < 32 || scannedCells > 8192) {
            throw new IllegalArgumentException("scan cell count outside supported range");
        }
        for (var e : blocks.entrySet()) {
            if (e.getValue() == null || e.getValue() < 0) {
                throw new IllegalArgumentException("negative signature count");
            }
        }
        List<StructureCandidate> found = new ArrayList<>();

        int prismarine = count(blocks, "minecraft:prismarine")
                + count(blocks, "minecraft:prismarine_bricks");
        int dark = count(blocks, "minecraft:dark_prismarine");
        int lamps = count(blocks, "minecraft:sea_lantern");
        if (prismarine >= 18 && dark + lamps >= 3) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:prismarine", "minecraft:prismarine_bricks",
                    "minecraft:dark_prismarine", "minecraft:sea_lantern");
            found.add(new StructureCandidate("minecraft:monument",
                    prismarine >= 35 && dark >= 4 && lamps >= 2
                            ? StructureCandidate.Grade.MATERIAL_PATTERN
                            : StructureCandidate.Grade.WEAK,
                    evidence, prismarine + dark + lamps,
                    "海洋神殿材料组合；仍可能来自人工建筑或自定义生成"));
        }

        int desertStone = count(blocks, "minecraft:sandstone")
                + count(blocks, "minecraft:smooth_sandstone")
                + count(blocks, "minecraft:cut_sandstone")
                + count(blocks, "minecraft:chiseled_sandstone");
        int patterned = count(blocks, "minecraft:orange_terracotta")
                + count(blocks, "minecraft:blue_terracotta");
        int carved = count(blocks, "minecraft:chiseled_sandstone")
                + count(blocks, "minecraft:cut_sandstone");
        if (desertStone >= 18 && patterned >= 3 && carved >= 3) {
            Map<String, Integer> evidence = witnesses(blocks,
                    "minecraft:sandstone", "minecraft:smooth_sandstone",
                    "minecraft:cut_sandstone", "minecraft:chiseled_sandstone",
                    "minecraft:orange_terracotta", "minecraft:blue_terracotta");
            found.add(new StructureCandidate("minecraft:desert_pyramid",
                    desertStone >= 32 && patterned >= 7 && carved >= 6
                            ? StructureCandidate.Grade.MATERIAL_PATTERN
                            : StructureCandidate.Grade.WEAK,
                    evidence, desertStone + patterned,
                    "沙漠神殿装饰组合；无法单凭材料确定自然生成或模板原点"));
        }

        // 沉船材料与普通船坞、村庄住宅高度重合，所以仅保留弱候选。
        int planks = suffixCount(blocks, "_planks");
        int stairs = suffixCount(blocks, "_stairs");
        int trapdoors = suffixCount(blocks, "_trapdoor");
        int water = count(blocks, "minecraft:water");
        if (planks >= 18 && stairs >= 4 && trapdoors >= 2 && water >= 12) {
            Map<String, Integer> evidence = new HashMap<>();
            for (var e : blocks.entrySet()) {
                String id = e.getKey();
                if ((id.endsWith("_planks") || id.endsWith("_stairs")
                        || id.endsWith("_trapdoor") || id.equals("minecraft:water"))
                        && e.getValue() > 0 && evidence.size() < 16) {
                    evidence.put(id, e.getValue());
                }
            }
            found.add(new StructureCandidate("minecraft:shipwreck",
                    StructureCandidate.Grade.WEAK, evidence,
                    planks + stairs + trapdoors,
                    "水域木质建筑线索；船坞、住宅同样可能命中，不可直接用于种子推导"));
        }

        /*
         * P3.8 水下遗迹：冷暖变种拥有不同的材料组合，但普通海床、
         * 玩家建筑以及自定义结构能够仿造它们。这里只产生WEAK材料线索。
         * 正例要求同时出现水体+特定建筑材料+至少一种装饰/风化变体，
         * 而不是仅因看到砂岩或圆石就宣称找到了天然生成的结构。
         */
        int warmTrim = count(blocks, "minecraft:sandstone_stairs")
                + count(blocks, "minecraft:sandstone_slab")
                + count(blocks, "minecraft:smooth_sandstone_stairs")
                + count(blocks, "minecraft:smooth_sandstone_slab")
                + count(blocks, "minecraft:cut_sandstone_slab");
        if (water >= 12 && desertStone >= 14 && warmTrim >= 4
                && patterned < 3) {
            Map<String, Integer> warm = witnesses(blocks,
                    "minecraft:sandstone", "minecraft:cut_sandstone",
                    "minecraft:smooth_sandstone", "minecraft:chiseled_sandstone",
                    "minecraft:sandstone_stairs", "minecraft:sandstone_slab",
                    "minecraft:smooth_sandstone_stairs", "minecraft:smooth_sandstone_slab",
                    "minecraft:cut_sandstone_slab", "minecraft:water");
            found.add(new StructureCandidate("minecraft:ocean_ruin_warm",
                    StructureCandidate.Grade.WEAK, warm,
                    desertStone + warmTrim,
                    "暖水海底遗迹候选：砂岩构件/台阶/半砖与水共现；可能是海床改造"));
        }

        int coldBricks = count(blocks, "minecraft:stone_bricks")
                + count(blocks, "minecraft:mossy_stone_bricks")
                + count(blocks, "minecraft:cracked_stone_bricks");
        int weathered = count(blocks, "minecraft:mossy_stone_bricks")
                + count(blocks, "minecraft:cracked_stone_bricks");
        int coldRuinsDebris = count(blocks, "minecraft:gravel")
                + count(blocks, "minecraft:cobblestone")
                + count(blocks, "minecraft:mossy_cobblestone");
        if (water >= 12 && coldBricks >= 16 && weathered >= 4
                && coldRuinsDebris >= 6) {
            Map<String, Integer> cold = witnesses(blocks,
                    "minecraft:stone_bricks", "minecraft:mossy_stone_bricks",
                    "minecraft:cracked_stone_bricks", "minecraft:gravel",
                    "minecraft:cobblestone", "minecraft:mossy_cobblestone",
                    "minecraft:water");
            found.add(new StructureCandidate("minecraft:ocean_ruin_cold",
                    StructureCandidate.Grade.WEAK, cold,
                    coldBricks + weathered,
                    "冷水海底遗迹候选：石砖风化组合与水共现；无法证明原版生成起点"));
        }

        // 海底废弃传送门和遗迹材料可能与玩家建筑完全重叠，始终WEAK。
        int obsidian = count(blocks, "minecraft:obsidian");
        int crying = count(blocks, "minecraft:crying_obsidian");
        int magma = count(blocks, "minecraft:magma_block");
        if (water >= 8 && obsidian >= 8 && crying >= 2 && magma >= 3) {
            found.add(new StructureCandidate("minecraft:ruined_portal",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:obsidian", "minecraft:crying_obsidian",
                            "minecraft:magma_block", "minecraft:water"),
                    obsidian + crying + magma,
                    "水下废弃传送门材料候选；并非结构自然来源验证"));
        }

        /*
         * 其它具有明显特殊材料的原版结构：只是跨环境的材料候选，
         * 本阶段没有独立的完整几何模板，不接入结构Seed约束。
         */
        int sculk = count(blocks, "minecraft:sculk")
                + count(blocks, "minecraft:sculk_bricks")
                + count(blocks, "minecraft:sculk_catalyst");
        int reinforced = count(blocks, "minecraft:reinforced_deepslate");
        if (sculk >= 15 && reinforced >= 2) {
            found.add(new StructureCandidate("minecraft:ancient_city",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:sculk",
                            "minecraft:sculk_bricks", "minecraft:sculk_catalyst",
                            "minecraft:reinforced_deepslate"),
                    sculk + reinforced,
                    "远古城市特殊材料线索；未知生成器与人工建造仍不可排除"));
        }

        int tuff = count(blocks, "minecraft:tuff_bricks")
                + count(blocks, "minecraft:polished_tuff");
        int copper = count(blocks, "minecraft:copper_grate")
                + count(blocks, "minecraft:copper_bulb")
                + count(blocks, "minecraft:exposed_copper_grate");
        int trialSpawner = count(blocks, "minecraft:trial_spawner");
        if (trialSpawner >= 1 && tuff >= 10 && copper >= 4) {
            found.add(new StructureCandidate("minecraft:trial_chambers",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:tuff_bricks", "minecraft:polished_tuff",
                            "minecraft:copper_grate", "minecraft:copper_bulb",
                            "minecraft:exposed_copper_grate", "minecraft:trial_spawner"),
                    tuff + copper + trialSpawner,
                    "试炼密室材料组合候选，不证明真实结构生成来源"));
        }

        int endCityPurpur = count(blocks, "minecraft:purpur_block")
                + count(blocks, "minecraft:purpur_pillar")
                + count(blocks, "minecraft:purpur_stairs");
        int endRod = count(blocks, "minecraft:end_rod");
        if (endCityPurpur >= 18 && endRod >= 3) {
            found.add(new StructureCandidate("minecraft:end_city",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:purpur_block",
                            "minecraft:purpur_pillar", "minecraft:purpur_stairs",
                            "minecraft:end_rod"),
                    endCityPurpur + endRod, "末地城材料候选；未核验自然来源和起始区块"));
        }

        int fortress = count(blocks, "minecraft:nether_bricks");
        int fortressTrim = count(blocks, "minecraft:nether_brick_fence")
                + count(blocks, "minecraft:nether_brick_stairs");
        if (fortress >= 20 && fortressTrim >= 8) {
            found.add(new StructureCandidate("minecraft:fortress",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:nether_bricks",
                            "minecraft:nether_brick_fence", "minecraft:nether_brick_stairs"),
                    fortress + fortressTrim, "下界要塞材料线索，不能排除玩家建筑"));
        }

        int bastion = count(blocks, "minecraft:polished_blackstone_bricks")
                + count(blocks, "minecraft:cracked_polished_blackstone_bricks");
        int gilded = count(blocks, "minecraft:gilded_blackstone");
        if (bastion >= 20 && gilded >= 3) {
            found.add(new StructureCandidate("minecraft:bastion_remnant",
                    StructureCandidate.Grade.WEAK,
                    witnesses(blocks, "minecraft:polished_blackstone_bricks",
                            "minecraft:cracked_polished_blackstone_bricks",
                            "minecraft:gilded_blackstone"),
                    bastion + gilded, "堡垒遗迹材料候选，未知Salt和生成器状态不变"));
        }
        return List.copyOf(found);
    }

    private static int count(Map<String, Integer> blocks, String key) {
        return blocks.getOrDefault(key, 0);
    }

    private static int suffixCount(Map<String, Integer> blocks, String suffix) {
        int total = 0;
        for (var e : blocks.entrySet()) {
            if (e.getKey().startsWith("minecraft:") && e.getKey().endsWith(suffix)) {
                total += e.getValue();
            }
        }
        return total;
    }

    private static Map<String, Integer> witnesses(Map<String, Integer> blocks, String... keys) {
        Map<String, Integer> result = new HashMap<>();
        for (String key : keys) {
            int n = count(blocks, key);
            if (n > 0) result.put(key, n);
        }
        return result;
    }
}
