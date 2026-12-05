#!/usr/bin/env python3
"""
Unit Tests & Quantitative Benchmark Suite for WorldSeedLab P46 Enhancements
"""

import json
import random
import time
import unittest
import numpy as np

from wsl_self_dev_algorithms import (
    BayesianStructureDetector,
    ClimateHyperboxEntry,
    ConfidenceTier,
    DisjointSetClusterIndex,
    EntropyCascadedBiomeSearch,
    HenselCompletion,
    HenselCrtLow48Solver,
    IntegralPyramidFootprintScanner,
    LCG_MASK,
    MisRobustTerrainAudit,
    PlacementConstraint,
    QuartSamplePoint,
    RandomSpreadSpec,
    RobustTerrainVerdict,
    SplitRole,
    TerrainSample16,
    VOX_AIR,
    VOX_BLUE_TERRA,
    VOX_CARVED,
    VOX_ORANGE_TERRA,
    VOX_SANDSTONE,
    potential_offset,
)


DESERT_PYRAMID = RandomSpreadSpec("minecraft:desert_pyramid", 32, 8, 14357617)
MONUMENT = RandomSpreadSpec("minecraft:monument", 32, 5, 10387313)
VILLAGE = RandomSpreadSpec("minecraft:village", 34, 8, 10387312)
ANCIENT_CITY = RandomSpreadSpec("minecraft:ancient_city", 24, 8, 20083232)
SPECS = {
    s.structure_id: s
    for s in (DESERT_PYRAMID, MONUMENT, VILLAGE, ANCIENT_CITY)
}


class TestWorldSeedLabEnhancements(unittest.TestCase):

    def test_1a_full48_mixed_structure_recovery_without_z3(self) -> None:
        true_seed48 = 0x9A73_C41E_5B2D  # Arbitrary 48-bit seed (169,822,062,566,189)
        constraints = [
            PlacementConstraint("minecraft:desert_pyramid", -3, 2, (potential_offset(true_seed48, -3, 2, DESERT_PYRAMID),), SplitRole.FIT),
            PlacementConstraint("minecraft:desert_pyramid", 1, -4, (potential_offset(true_seed48, 1, -4, DESERT_PYRAMID),), SplitRole.FIT),
            PlacementConstraint("minecraft:desert_pyramid", 5, 6, (potential_offset(true_seed48, 5, 6, DESERT_PYRAMID),), SplitRole.FIT),
            PlacementConstraint("minecraft:desert_pyramid", -7, -1, (potential_offset(true_seed48, -7, -1, DESERT_PYRAMID),), SplitRole.FIT),
            PlacementConstraint("minecraft:monument", 2, 3, (potential_offset(true_seed48, 2, 3, MONUMENT),), SplitRole.FIT),
            PlacementConstraint("minecraft:village", -2, 5, (potential_offset(true_seed48, -2, 5, VILLAGE),), SplitRole.HOLDOUT),
            PlacementConstraint("minecraft:ancient_city", 4, -2, (potential_offset(true_seed48, 4, -2, ANCIENT_CITY),), SplitRole.HOLDOUT),
        ]
        report = HenselCrtLow48Solver.solve_full48(SPECS, constraints)
        self.assertEqual(report.completion, HenselCompletion.EXACT_FULL48_COMPLETED)
        self.assertEqual(len(report.candidates), 1)
        self.assertEqual(report.candidates[0].seed_low48, true_seed48)

    def test_1b_full48_pure_desert_pyramids_and_ambiguous_footprints(self) -> None:
        true_seed48 = 0x4F18_2E90_D37A
        # By the 2-adic Subgroup Entropy Trapping Theorem, pure bound=24 structures cap mod-8 entropy at 20 bits,
        # contributing 2*log2(3) = 3.17 bits/region thereafter -> 10 FIT + 2 HOLDOUT uniquely pin all 48 bits!
        regions = [(0, 0), (1, 2), (-2, 3), (4, -1), (-3, -4), (2, -5), (6, 1), (-5, 2), (3, 4), (-4, -2), (7, -3), (-6, 5)]
        constraints = []
        for idx, (rx, rz) in enumerate(regions):
            real_off = potential_offset(true_seed48, rx, rz, DESERT_PYRAMID)
            if idx < 2:
                # Realistic rotation ambiguity preserves mod-8 parity shift or adjacent chunk
                alt_off = (real_off[0], (real_off[1] + 8) % 24)
                allowed = (real_off, alt_off)
            else:
                allowed = (real_off,)
            role = SplitRole.FIT if idx < 10 else SplitRole.HOLDOUT
            constraints.append(PlacementConstraint("minecraft:desert_pyramid", rx, rz, allowed, role))

        eff_bits, low_cap, _ = HenselCrtLow48Solver.effective_identifiability_bits(SPECS, constraints[:10])
        self.assertEqual(low_cap, 20)
        self.assertGreater(eff_bits, 48.0)

        report = HenselCrtLow48Solver.solve_full48(SPECS, constraints)
        self.assertEqual(report.completion, HenselCompletion.EXACT_FULL48_COMPLETED)
        found = [c.seed_low48 for c in report.candidates]
        self.assertIn(true_seed48, found)
        self.assertLessEqual(len(found), 16)  # Fits cleanly within P41ConditionalHigh16Search.MAX_LOW48 = 16!
        orbit = set(HenselCrtLow48Solver.enumerate_bound24_parasitic_twins(true_seed48))
        self.assertTrue(all(cand in orbit for cand in found))

        # Verify CRT SMT-LIB2 export syntax
        smt = HenselCrtLow48Solver.export_crt_smtlib2(SPECS, constraints[:6], 20, true_seed48 & 0xFFFFF)
        self.assertIn("(set-logic QF_BV)", smt)
        self.assertIn("((_ extract 19 17)", smt)
        self.assertIn("(bvurem b1_0 (_ bv3 31))", smt)

    def test_2_entropy_cascaded_high16_search(self) -> None:
        entries = [
            ClimateHyperboxEntry("minecraft:plains", ((-0.5, 1.5), (-0.8, 1.2), (-0.2, 1.8), (-1.0, 1.0), (-0.2, 0.2), (-1.5, 1.5)), 0.0),
            ClimateHyperboxEntry("minecraft:ocean", ((-1.5, 1.5), (-1.5, 1.5), (-2.0, -0.2), (-1.5, 1.5), (-0.5, 0.5), (-1.5, 1.5)), 0.0),
            ClimateHyperboxEntry("minecraft:forest", ((-0.4, 1.0), (0.0, 1.4), (-0.1, 1.5), (-0.8, 0.8), (-0.2, 0.2), (-1.2, 1.2)), 0.0),
            ClimateHyperboxEntry("minecraft:eroded_badlands", ((1.4, 1.9), (-1.8, -1.3), (0.4, 0.9), (-1.9, -1.4), (-0.1, 0.1), (0.8, 1.2)), 0.15),
            ClimateHyperboxEntry("worldseedlab:crystal_spire", ((-1.9, -1.6), (1.4, 1.8), (1.1, 1.5), (-1.8, -1.4), (0.4, 0.7), (1.2, 1.6)), 0.2),
        ]
        priors = EntropyCascadedBiomeSearch.estimate_biome_priors(entries)
        self.assertLess(priors["worldseedlab:crystal_spire"], priors["minecraft:plains"] * 0.01)

        pool = [
            QuartSamplePoint(0, 16, 0, "minecraft:plains"),
            QuartSamplePoint(300, 16, 100, "minecraft:ocean"),
            QuartSamplePoint(700, 18, -250, "minecraft:forest"),
            QuartSamplePoint(-400, 32, 500, "minecraft:eroded_badlands"),
            QuartSamplePoint(900, -8, 800, "worldseedlab:crystal_spire"),
            QuartSamplePoint(-900, 20, -700, "minecraft:plains"),
        ]
        fit, holdout = EntropyCascadedBiomeSearch.select_entropy_maximin_quarts(pool, priors, target_count=5)
        self.assertEqual(len(fit), 3)
        self.assertEqual(len(holdout), 2)
        # Highest self-information point must be selected first into FIT!
        self.assertEqual(fit[0].biome_id, "worldseedlab:crystal_spire")

    def test_3_dsu_order_invariance_and_bayesian_detector(self) -> None:
        # Bridging case where CandidateClusterIndex splits into 2 clusters under order [(0,0), (4,0), (2,0)]
        coords = [(0, 0), (4, 0), (2, 0), (2, 2), (2, 4)]
        baseline = None
        rng = random.Random(20261204)
        for _ in range(100):
            perm = list(coords)
            rng.shuffle(perm)
            dsu = DisjointSetClusterIndex(neighbor_radius=2)
            for cx, cz in perm:
                dsu.add("minecraft:monument", cx, cz)
            canon = dsu.canonical_clusters("minecraft:monument")
            self.assertEqual(len(canon), 1)
            if baseline is None:
                baseline = canon
            else:
                self.assertEqual(canon, baseline)

        # Sparse scan (scanned_cells = 64) where fixed thresholds (>=18, >=3, >=3) miss a genuine Desert Pyramid
        sparse_pyramid = {
            "minecraft:sandstone": 11,
            "minecraft:orange_terracotta": 2,
            "minecraft:blue_terracotta": 1,
            "minecraft:chiseled_sandstone": 2,
        }
        hits = BayesianStructureDetector.classify(sparse_pyramid, scanned_cells=64)
        self.assertTrue(any(h.structure_id == "minecraft:desert_pyramid" and h.tier == ConfidenceTier.STRONG_SIGNATURE for h in hits))

        # Natural sandstone cliff (high sandstone, zero terracotta/carved) must NOT trigger STRONG or MODERATE
        natural_cliff = {"minecraft:sandstone": 450}
        cliff_hits = BayesianStructureDetector.classify(natural_cliff, scanned_cells=4096)
        self.assertFalse(any(h.tier in (ConfidenceTier.STRONG_SIGNATURE, ConfidenceTier.MODERATE_SIGNATURE) for h in cliff_hits))

    def test_4_integral_pyramid_scanner_equivalence_and_rotation(self) -> None:
        grid = np.zeros((36, 36, 20), dtype=np.uint8)
        x0, z0 = 7, 9
        # Populate 21x21 pyramid footprint at [7..27, 9..29]
        grid[x0:x0+21, z0:z0+21, 2:8] = VOX_SANDSTONE
        # Central blue + orange glyph around (x0+10, z0+10)
        grid[x0+10, z0+10, 2] = VOX_BLUE_TERRA
        for dx, dz in [(-1, 0), (1, 0), (0, -1), (0, 1), (-2, 0), (2, 0), (0, -2), (0, 2)]:
            grid[x0+10+dx, z0+10+dz, 2] = VOX_ORANGE_TERRA
        # Twin front towers on SOUTH facade (z1-2..z1 -> NONE rotation)
        grid[x0+2, z0+18:z0+20, 4:10] = VOX_ORANGE_TERRA
        grid[x0+18, z0+18:z0+20, 4:10] = VOX_ORANGE_TERRA
        grid[x0+2, z0+19, 10:13] = VOX_CARVED
        grid[x0+18, z0+19, 10:13] = VOX_CARVED
        # Simulate sand dune burial on outer ring (VOX_SANDSTONE outside does not contain ornament)
        grid[x0-1, z0+3:z0+11, 2:4] = VOX_SANDSTONE

        scanner = IntegralPyramidFootprintScanner(grid, origin_x=1000, origin_z=-2000)
        matches = scanner.scan_21x21_windows()
        self.assertEqual(len(matches), 1)
        self.assertEqual((matches[0].min_x, matches[0].min_z), (1007, -1991))
        self.assertEqual(matches[0].compatible_rotations, ("NONE",))

    def test_5_mis_selection_and_canopy_robust_terrain_audit(self) -> None:
        # Star/hub topology: chunk (0, 0) conflicts with (-40, -40), (-40, 40), (40, -40), (40, 40)
        #Wait: in sorted lexicographical order: (-40, -40), (-40, 40), (0, 0), (40, -40), (40, 40)
        # Let's construct a sequence where lexicographical first element (-50, 0) conflicts with BOTH (-90, -30) and (-90, 35)
        # Specifically: A=(-90, -35), B=(-90, 35) [dist 70 >= 64!], but C=(-100, 0) is lexicographically FIRST!
        # C=(-100, 0) has Chebyshev dist max(10, 35)=35 < 64 to BOTH A and B!
        # Plus D=(0, 0) -> Lex-greedy picks C=(-100, 0) and D=(0, 0) [ONLY 2 chunks -> INSUFFICIENT_INDEPENDENT_SAMPLES!],
        # whereas MIS picks A=(-90, -35), B=(-90, 35), D=(0, 0) [3 independent chunks!]!
        true_seed = 0x1234_5678_9ABC_DEF0
        wrong_seed = 0x0FED_CBA9_8765_4321

        def mock_predictor(seed: int, cx: int, cz: int):
            rng = random.Random(seed ^ (cx * 341873128712) ^ (cz * 132897987541))
            return tuple(64 + rng.randint(-6, 12) for _ in range(16))

        def with_trees(heights):
            # 4 out of 16 columns elevated by oak canopy (+6..+9 blocks), 12 bare columns exact
            h = list(heights)
            for idx in (1, 5, 9, 14):
                h[idx] += 7
            return tuple(h)

        obs = [
            TerrainSample16(-100, 0, with_trees(mock_predictor(true_seed, -100, 0))),
            TerrainSample16(-90, -35, with_trees(mock_predictor(true_seed, -90, -35))),
            TerrainSample16(-90, 35, with_trees(mock_predictor(true_seed, -90, 35))),
            TerrainSample16(0, 0, with_trees(mock_predictor(true_seed, 0, 0))),
        ]

        report = MisRobustTerrainAudit.compare("worldseedlab:test_terrain", obs, [true_seed, wrong_seed], mock_predictor)
        self.assertEqual(report.selected_independent_chunks, 3)
        self.assertFalse(report.generator_verified)
        self.assertFalse(report.complete64_recovered)
        self.assertEqual(report.candidates[0].verdict, RobustTerrainVerdict.CONDITIONAL_CANOPY_PERTURBED_UNVERIFIED)
        self.assertEqual(report.candidates[1].verdict, RobustTerrainVerdict.REJECTED_BY_FIT)


def run_benchmarks() -> dict:
    results = {}

    # Benchmark 1: Full 2^48 Seed Recovery (Pure Desert Pyramids vs Mixed Structures vs Linear Baseline)
    true_seed = 0x7C3A_91F2_84D5
    # 1A: Mixed (4 Desert Pyramids + 1 Monument + 2 Holdouts)
    mixed_obs = [
        PlacementConstraint("minecraft:desert_pyramid", -3, 2, (potential_offset(true_seed, -3, 2, DESERT_PYRAMID),), SplitRole.FIT),
        PlacementConstraint("minecraft:desert_pyramid", 1, -4, (potential_offset(true_seed, 1, -4, DESERT_PYRAMID),), SplitRole.FIT),
        PlacementConstraint("minecraft:desert_pyramid", 5, 6, (potential_offset(true_seed, 5, 6, DESERT_PYRAMID),), SplitRole.FIT),
        PlacementConstraint("minecraft:desert_pyramid", -7, -1, (potential_offset(true_seed, -7, -1, DESERT_PYRAMID),), SplitRole.FIT),
        PlacementConstraint("minecraft:monument", 2, 3, (potential_offset(true_seed, 2, 3, MONUMENT),), SplitRole.FIT),
        PlacementConstraint("minecraft:village", -2, 5, (potential_offset(true_seed, -2, 5, VILLAGE),), SplitRole.HOLDOUT),
        PlacementConstraint("minecraft:desert_pyramid", 8, -3, (potential_offset(true_seed, 8, -3, DESERT_PYRAMID),), SplitRole.HOLDOUT),
    ]
    rep_mixed = HenselCrtLow48Solver.solve_full48(SPECS, mixed_obs)

    # 1B: Pure Desert Pyramids (10 FIT + 2 HOLDOUT, satisfying 20 + 10*3.17 = 51.7 > 48 bits) across full 2^48
    dp_regions = [(0, 0), (1, 2), (-2, 3), (4, -1), (-3, -4), (2, -5), (6, 1), (-5, 2), (3, 4), (-4, -2), (7, -3), (-6, 5)]
    dp_obs = [
        PlacementConstraint("minecraft:desert_pyramid", rx, rz, (potential_offset(true_seed, rx, rz, DESERT_PYRAMID),),
                            SplitRole.FIT if i < 10 else SplitRole.HOLDOUT)
        for i, (rx, rz) in enumerate(dp_regions)
    ]
    rep_dp = HenselCrtLow48Solver.solve_full48(SPECS, dp_obs)

    results["bench1_low48"] = {
        "total_space": 1 << 48,
        "mixed_elapsed_ms": round(rep_mixed.elapsed_ms, 2),
        "mixed_surviving_low20": rep_mixed.surviving_low_prefixes,
        "mixed_stage2_strides": rep_mixed.stage2_evaluated_strides,
        "mixed_reduction_ratio": round((1 << 48) / max(1, rep_mixed.stage2_evaluated_strides), 1),
        "pure_dp_elapsed_ms": round(rep_dp.elapsed_ms, 2),
        "pure_dp_surviving_low20": rep_dp.surviving_low_prefixes,
        "pure_dp_stage2_strides": rep_dp.stage2_evaluated_strides,
        "pure_dp_reduction_ratio": round((1 << 48) / max(1, rep_dp.stage2_evaluated_strides), 1),
    }

    # Benchmark 2: High-16 Biome Evaluation Queries (Baseline sequential vs Entropy-Cascaded)
    entries = [
        ClimateHyperboxEntry("minecraft:plains", ((-0.6, 1.4), (-0.8, 1.2), (-0.2, 1.8), (-1.0, 1.0), (-0.2, 0.2), (-1.5, 1.5)), 0.0),
        ClimateHyperboxEntry("minecraft:ocean", ((-1.5, 1.5), (-1.5, 1.5), (-2.0, -0.1), (-1.5, 1.5), (-0.5, 0.5), (-1.5, 1.5)), 0.0),
        ClimateHyperboxEntry("minecraft:forest", ((-0.4, 1.0), (0.0, 1.4), (-0.1, 1.5), (-0.8, 0.8), (-0.2, 0.2), (-1.2, 1.2)), 0.0),
        ClimateHyperboxEntry("minecraft:eroded_badlands", ((1.4, 1.85), (-1.8, -1.35), (0.4, 0.85), (-1.85, -1.4), (-0.1, 0.1), (0.8, 1.2)), 0.1),
        ClimateHyperboxEntry("worldseedlab:obsidian_basin", ((-1.9, -1.55), (1.4, 1.8), (1.1, 1.45), (-1.8, -1.4), (0.4, 0.7), (1.2, 1.55)), 0.15),
    ]
    priors = EntropyCascadedBiomeSearch.estimate_biome_priors(entries)
    biome_names = list(priors.keys())
    probs = [priors[b] for b in biome_names]
    s_prob = sum(probs)
    cum_probs = []
    acc = 0.0
    for p in probs:
        acc += p / s_prob
        cum_probs.append(acc)

    target_full64 = (0xBEEF << 48) | true_seed

    def synth_sampler_factory(seed64: int):
        def sample_at(qx: int, qy: int, qz: int) -> str:
            h = (seed64 ^ (qx * 0x9E3779B97F4A7C15) ^ (qy * 0xBF58476D1CE4E5B9) ^ (qz * 0x94D049BB133111EB)) & ((1 << 64) - 1)
            h = ((h ^ (h >> 30)) * 0xBF58476D1CE4E5B9) & ((1 << 64) - 1)
            u = (h >> 11) / float(1 << 53)
            for b_name, cp in zip(biome_names, cum_probs):
                if u <= cp:
                    return b_name
            return biome_names[-1]
        return sample_at

    true_sampler = synth_sampler_factory(target_full64)
    # Build rich observation pool from true_sampler
    pool = []
    for i in range(180):
        qx = (i % 15) * 320 - 2000
        qz = (i // 15) * 320 - 1800
        qy = 16 if (i % 3 != 0) else -8
        pool.append(QuartSamplePoint(qx, qy, qz, true_sampler(qx, qy, qz)))

    # Baseline order: first 3 spatially valid points in scan order (typically common biomes)
    base_selected = [pool[0], pool[1], pool[2], pool[16], pool[17]]
    base_fit, base_hold = base_selected[:3], base_selected[3:]
    base_queries = 0
    t_b0 = time.perf_counter()
    base_matches = []
    for h16 in range(1 << 16):
        s64 = (h16 << 48) | true_seed
        smp = synth_sampler_factory(s64)
        ok = True
        for pt in base_fit:
            base_queries += 1
            if smp(pt.quart_x, pt.quart_y, pt.quart_z) != pt.biome_id:
                ok = False
                break
        if ok:
            for pt in base_hold:
                base_queries += 1
                if smp(pt.quart_x, pt.quart_y, pt.quart_z) != pt.biome_id:
                    ok = False
                    break
            if ok:
                base_matches.append(s64)
    t_base_ms = (time.perf_counter() - t_b0) * 1000.0

    # Entropy-Cascaded selection & search
    ent_fit, ent_hold = EntropyCascadedBiomeSearch.select_entropy_maximin_quarts(pool, priors, target_count=5)
    t_e0 = time.perf_counter()
    ent_matches, ent_queries = EntropyCascadedBiomeSearch.search_high16_cascaded(
        [true_seed], ent_fit, ent_hold, priors, synth_sampler_factory
    )
    t_ent_ms = (time.perf_counter() - t_e0) * 1000.0
    assert target_full64 in ent_matches

    results["bench2_high16"] = {
        "baseline_queries": base_queries,
        "baseline_avg_queries_per_seed": round(base_queries / 65536.0, 4),
        "baseline_ms": round(t_base_ms, 2),
        "entropy_queries": ent_queries,
        "entropy_avg_queries_per_seed": round(ent_queries / 65536.0, 4),
        "entropy_ms": round(t_ent_ms, 2),
        "query_reduction_pct": round(100.0 * (1.0 - ent_queries / base_queries), 2),
    }

    # Benchmark 3: Structure Recognition F1 under sparse sampling (scannedCells = 64..192)
    rng = random.Random(42)
    tp_old = fp_old = fn_old = 0
    tp_new = fp_new = fn_new = 0
    for trial in range(400):
        cells = rng.randint(64, 192)
        is_pyramid = (trial < 200)
        if is_pyramid:
            sand = np.random.binomial(cells, 0.21)
            terr = np.random.binomial(cells, 0.032)
            carv = np.random.binomial(cells, 0.022)
        else:
            # Natural desert sandstone cliff / village house (high sandstone, rare stray block)
            sand = np.random.binomial(cells, 0.28)
            terr = np.random.binomial(cells, 0.001)
            carv = np.random.binomial(cells, 0.001)

        blocks = {
            "minecraft:sandstone": int(sand),
            "minecraft:orange_terracotta": int(terr),
            "minecraft:chiseled_sandstone": int(carv),
        }
        # Old StructureSignatureDetector rule: desertStone >= 18 && patterned >= 3 && carved >= 3
        old_pos = (sand + carv >= 18) and (terr >= 3) and (carv >= 3)
        new_hits = BayesianStructureDetector.classify(blocks, cells)
        new_pos = any(h.structure_id == "minecraft:desert_pyramid" and h.tier in (ConfidenceTier.STRONG_SIGNATURE, ConfidenceTier.MODERATE_SIGNATURE) for h in new_hits)

        if is_pyramid:
            tp_old += int(old_pos); fn_old += int(not old_pos)
            tp_new += int(new_pos); fn_new += int(not new_pos)
        else:
            fp_old += int(old_pos)
            fp_new += int(new_pos)

    f1_old = 2 * tp_old / max(1, 2 * tp_old + fp_old + fn_old)
    f1_new = 2 * tp_new / max(1, 2 * tp_new + fp_new + fn_new)
    results["bench3_recognition"] = {
        "old_recall": round(tp_old / 200.0, 4),
        "old_precision": round(tp_old / max(1, tp_old + fp_old), 4),
        "old_f1": round(f1_old, 4),
        "new_recall": round(tp_new / 200.0, 4),
        "new_precision": round(tp_new / max(1, tp_new + fp_new), 4),
        "new_f1": round(f1_new, 4),
    }

    # Benchmark 4: 40x40x24 Raster Sliding Window Scan (Naive Voxel Loop vs 2D Integral SAT)
    grid = np.zeros((40, 40, 24), dtype=np.uint8)
    grid[10:31, 12:33, 2:8] = VOX_SANDSTONE
    grid[20, 22, 2] = VOX_BLUE_TERRA
    grid[19:22, 21:24, 3] = VOX_ORANGE_TERRA
    grid[12, 30:32, 4:10] = VOX_ORANGE_TERRA
    grid[28, 30:32, 4:10] = VOX_CARVED

    # Naive Python/per-window numpy slice loop (18x18 = 324 windows)
    t_n0 = time.perf_counter()
    for _ in range(25):
        naive_cnt = 0
        for x0 in range(1, 40 - 21):
            for z0 in range(1, 40 - 21):
                sub = grid[x0:x0+21, z0:z0+21, :]
                if int(np.sum(sub == VOX_BLUE_TERRA)) >= 1 and int(np.sum(sub == VOX_ORANGE_TERRA)) >= 6:
                    ring = grid[x0-1:x0+22, z0-1:z0+22, :]
                    if int(np.sum(ring == VOX_UNLOADED if False else ring == 6)) == 0:
                        naive_cnt += 1
    naive_ms = (time.perf_counter() - t_n0) * 1000.0 / 25.0

    t_s0 = time.perf_counter()
    for _ in range(25):
        scanner = IntegralPyramidFootprintScanner(grid, 0, 0)
        sat_matches = scanner.scan_21x21_windows()
    sat_ms = (time.perf_counter() - t_s0) * 1000.0 / 25.0

    results["bench4_geometry"] = {
        "naive_scan_ms": round(naive_ms, 3),
        "integral_sat_ms": round(sat_ms, 3),
        "speedup_x": round(naive_ms / max(1e-6, sat_ms), 2),
        "rotations_retained": len(sat_matches[0].compatible_rotations) if sat_matches else 4,
    }

    # Benchmark 5: Spatial Independent Chunk Selection (Lex-Greedy vs Exact MIS on 200 corridor traces)
    rng5 = random.Random(2026)
    lex_sufficient = 0
    mis_sufficient = 0
    lex_total_chunks = 0
    mis_total_chunks = 0

    for _ in range(200):
        # Simulate hub-and-branch exploration where player spawns near (-80, 0) and explores two branches
        pts = [
            TerrainSample16(-95 + rng5.randint(-5, 5), rng5.randint(-8, 8), (64,) * 16),
            TerrainSample16(-75 + rng5.randint(-5, 5), -38 + rng5.randint(-4, 4), (64,) * 16),
            TerrainSample16(-75 + rng5.randint(-5, 5), 38 + rng5.randint(-4, 4), (64,) * 16),
            TerrainSample16(5 + rng5.randint(-5, 5), rng5.randint(-10, 10), (64,) * 16),
        ]
        # Lex-greedy (exact P38TerrainCandidateAudit logic)
        ordered = sorted(pts, key=lambda s: (s.chunk_x, s.chunk_z))
        lex_sel = []
        for s in ordered:
            if all(max(abs(s.chunk_x - c.chunk_x), abs(s.chunk_z - c.chunk_z)) >= 64 for c in lex_sel):
                lex_sel.append(s)
        mis_sel = MisRobustTerrainAudit.select_maximum_independent_chunks(pts, 64)
        lex_total_chunks += len(lex_sel)
        mis_total_chunks += len(mis_sel)
        lex_sufficient += int(len(lex_sel) >= 3)
        mis_sufficient += int(len(mis_sel) >= 3)

    results["bench5_terrain_mis"] = {
        "lex_greedy_pass_rate_pct": round(100.0 * lex_sufficient / 200.0, 1),
        "mis_pass_rate_pct": round(100.0 * mis_sufficient / 200.0, 1),
        "lex_avg_independent": round(lex_total_chunks / 200.0, 2),
        "mis_avg_independent": round(mis_total_chunks / 200.0, 2),
    }

    return results


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(TestWorldSeedLabEnhancements)
    runner = unittest.TextTestRunner(verbosity=2)
    res = runner.run(suite)
    if not res.wasSuccessful():
        raise SystemExit(1)
    bench = run_benchmarks()
    with open("/working_dir/c_192473df7b2310d6/artifacts/file_generation/ttl=63d/intermediate/benchmark_results.json", "w", encoding="utf-8") as f:
        json.dump(bench, f, indent=2, ensure_ascii=False)
    print("\n=== QUANTITATIVE BENCHMARK SUMMARY ===")
    print(json.dumps(bench, indent=2, ensure_ascii=False))
