#!/usr/bin/env python3
"""
Unit Tests and Quantitative Benchmark Suite for WorldSeedLab P46 Enhancements
"""

import json
import random
import time
import unittest

from wsl_self_dev_algorithms import (
    BayesianStructureDetector,
    ClimateHyperboxEntry,
    ConfidenceTier,
    DisjointSetClusterIndex,
    EntropyCascadedBiomeSearch,
    HenselCompletion,
    HenselCrtLow48Solver,
    IntegralPyramidFootprintScanner,
    MisRobustTerrainAudit,
    PlacementConstraint,
    QuartSamplePoint,
    RandomSpreadSpec,
    RobustTerrainVerdict,
    SplitRole,
    TerrainSample16,
    VOX_BLUE_TERRA,
    VOX_CARVED,
    VOX_ORANGE_TERRA,
    VOX_SANDSTONE,
    potential_offset,
    zeros_grid_3d,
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
        true_seed48 = 0x9A73_C41E_5B2D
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
        regions = [(0, 0), (1, 2), (-2, 3), (4, -1), (-3, -4), (2, -5), (6, 1), (-5, 2), (3, 4), (-4, -2), (7, -3), (-6, 5)]
        constraints = []
        for idx, (rx, rz) in enumerate(regions):
            real_off = potential_offset(true_seed48, rx, rz, DESERT_PYRAMID)
            if idx < 2:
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
        self.assertLessEqual(len(found), 16)
        orbit = set(HenselCrtLow48Solver.enumerate_bound24_parasitic_twins(true_seed48))
        self.assertTrue(all(cand in orbit for cand in found))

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
        self.assertEqual(fit[0].biome_id, "worldseedlab:crystal_spire")

    def test_3_dsu_order_invariance_and_bayesian_detector(self) -> None:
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

        sparse_pyramid = {
            "minecraft:sandstone": 11,
            "minecraft:orange_terracotta": 2,
            "minecraft:blue_terracotta": 1,
            "minecraft:chiseled_sandstone": 2,
        }
        hits = BayesianStructureDetector.classify(sparse_pyramid, scanned_cells=64)
        self.assertTrue(any(h.structure_id == "minecraft:desert_pyramid" and h.tier == ConfidenceTier.STRONG_SIGNATURE for h in hits))

        natural_cliff = {"minecraft:sandstone": 450}
        cliff_hits = BayesianStructureDetector.classify(natural_cliff, scanned_cells=4096)
        self.assertFalse(any(h.tier in (ConfidenceTier.STRONG_SIGNATURE, ConfidenceTier.MODERATE_SIGNATURE) for h in cliff_hits))

    def test_4_integral_pyramid_scanner_equivalence_and_rotation(self) -> None:
        grid = zeros_grid_3d((36, 36, 20))
        x0, z0 = 7, 9
        grid[x0:x0+21, z0:z0+21, 2:8] = VOX_SANDSTONE
        grid[x0+10, z0+10, 2] = VOX_BLUE_TERRA
        for dx, dz in [(-1, 0), (1, 0), (0, -1), (0, 1), (-2, 0), (2, 0), (0, -2), (0, 2)]:
            grid[x0+10+dx, z0+10+dz, 2] = VOX_ORANGE_TERRA
        grid[x0+2, z0+18:z0+20, 4:10] = VOX_ORANGE_TERRA
        grid[x0+18, z0+18:z0+20, 4:10] = VOX_ORANGE_TERRA
        grid[x0+2, z0+19, 10:13] = VOX_CARVED
        grid[x0+18, z0+19, 10:13] = VOX_CARVED
        grid[x0-1, z0+3:z0+11, 2:4] = VOX_SANDSTONE

        scanner = IntegralPyramidFootprintScanner(grid, origin_x=1000, origin_z=-2000)
        matches = scanner.scan_21x21_windows()
        self.assertEqual(len(matches), 1)
        self.assertEqual((matches[0].min_x, matches[0].min_z), (1007, -1991))
        self.assertEqual(matches[0].compatible_rotations, ("NONE",))

    def test_5_mis_selection_and_canopy_robust_terrain_audit(self) -> None:
        true_seed = 0x1234_5678_9ABC_DEF0
        wrong_seed = 0x0FED_CBA9_8765_4321

        def mock_predictor(seed: int, cx: int, cz: int):
            rng = random.Random(seed ^ (cx * 341873128712) ^ (cz * 132897987541))
            return tuple(64 + rng.randint(-6, 12) for _ in range(16))

        def with_trees(heights):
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

    def test_6_hensel_timeout_covers_outer_prefix_loop(self) -> None:
        constraints = [
            PlacementConstraint(DESERT_PYRAMID.structure_id, rx, rz, ((dx, dz),), SplitRole.FIT)
            for rx, rz, dx, dz in [(0, 0, 3, 7), (4, -3, 9, 11)]
        ]
        started = time.perf_counter()
        report = HenselCrtLow48Solver.solve_full48(
            {DESERT_PYRAMID.structure_id: DESERT_PYRAMID},
            constraints,
            timeout_sec=0.001,
        )
        self.assertLess(time.perf_counter() - started, 5.0)
        self.assertEqual(report.completion, HenselCompletion.TIME_BUDGET_EXCEEDED)


if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(TestWorldSeedLabEnhancements)
    runner = unittest.TextTestRunner(verbosity=2)
    res = runner.run(suite)
    if not res.wasSuccessful():
        raise SystemExit(1)
