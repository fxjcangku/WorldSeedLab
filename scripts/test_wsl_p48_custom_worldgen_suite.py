#!/usr/bin/env python3
"""
Unit Tests & Benchmarks for P48 Multi-Dimension Custom-Terrain Seed Cracking Suite
"""

import json
import random
import unittest
import numpy as np

from wsl_p48_custom_worldgen_suite import (
    BlindBiomeObservation,
    BlindCustomBiomeAnovaCracker,
    BlindSaltAndSpacingSolver,
    EndCustomRingAndCitySolver,
    LCG_MASK,
    SUPPORTED_MC_VERSIONS,
    XoroshiroPositionalGradientSolver,
)


class TestP48CustomWorldgenSuite(unittest.TestCase):

    def test_1_blind_spacing_and_unknown_salt_deconvolution(self) -> None:
        self.assertEqual(SUPPORTED_MC_VERSIONS, ("26.2", "26.3"))
        # Simulate a custom server datapack with spacing=28, separation=8 (bound=20), secret salt=99887766
        rng = random.Random(2026)
        secret_spacing = 28
        secret_bound = 20
        chunks = []
        for rx in range(-3, 4):
            for rz in range(-2, 3):
                chunks.append((rx * secret_spacing + rng.randint(0, secret_bound - 1),
                               rz * secret_spacing + rng.randint(0, secret_bound - 1)))
        # Ensure max offset 19 appears at least once
        chunks[0] = ((-3) * secret_spacing + 19, (-2) * secret_spacing + 18)

        ests = BlindSaltAndSpacingSolver.infer_grid_spacing_and_separation(chunks)
        self.assertEqual(ests[0].estimated_spacing, 28)
        self.assertEqual(ests[0].estimated_bound, 20)

        # Cross-structure datapack preset resolution
        true_ws48 = 0x55AA_1122_3344
        presets = {
            "terralith_plus_incendium": {"custom:shrine": 81234567, "incendium:sanctum": 44556677},
            "vanilla": {"custom:shrine": 14357617, "incendium:sanctum": 20083232},
        }
        eff_keys = {
            "custom:shrine": (true_ws48 + 81234567) & LCG_MASK,
            "incendium:sanctum": (true_ws48 + 44556677) & LCG_MASK,
        }
        res = BlindSaltAndSpacingSolver.resolve_world_seed_from_effective_keys(eff_keys, presets)
        self.assertEqual(res[0].matched_datapack_preset, "terralith_plus_incendium")
        self.assertEqual(res[0].resolved_world_seed48, true_ws48)

    def test_2_blind_custom_biome_anova_cracker_without_json(self) -> None:
        # Server runs 3 secret custom biomes ("srv:ash_peaks", "srv:void_oasis", "srv:frost_rift")
        # User does NOT have the server's custom biome JSON!
        true_low48 = 0x1234_5678_9ABC
        true_high16 = 0x01A7
        true_full64 = (true_high16 << 48) | true_low48

        def mock_climate_router(seed64: int):
            def sample6d(qx: int, qy: int, qz: int):
                out = []
                for axis in range(6):
                    h = (seed64 ^ (qx * 0x9E3779B97F4A7C15) ^ (qy * 0xBF58476D1CE4E5B9)
                         ^ (qz * 0x94D049BB133111EB) ^ (axis * 0x517CC1B727220A95)) & ((1 << 64) - 1)
                    h = ((h ^ (h >> 30)) * 0xBF58476D1CE4E5B9) & ((1 << 64) - 1)
                    h = ((h ^ (h >> 27)) * 0x94D049BB133111EB) & ((1 << 64) - 1)
                    val = ((h >> 11) / float(1 << 53)) * 4.0 - 2.0
                    out.append(val)
                return tuple(out)
            return sample6d

        # Hidden server ground-truth classifier (unknown to client!)
        true_router = mock_climate_router(true_full64)
        obs_list = []
        for idx in range(600):
            qx, qy, qz = idx * 300 - 40000, 16, (idx * 719 % 50000) - 25000
            t, h, c, e, d, w = true_router(qx, qy, qz)
            if t > 1.1 and h < -0.8:
                obs_list.append(BlindBiomeObservation(qx, qy, qz, "srv:ash_peaks"))
            elif t < -1.1 and c > 0.8:
                obs_list.append(BlindBiomeObservation(qx, qy, qz, "srv:frost_rift"))
            elif abs(w) > 1.3 and e < -0.7:
                obs_list.append(BlindBiomeObservation(qx, qy, qz, "srv:void_oasis"))
            if len(obs_list) >= 18:
                break

        # Crack across 512 candidate high16 values WITHOUT knowing the custom JSON thresholds!
        crack = BlindCustomBiomeAnovaCracker.crack_high16_without_json(
            low48=true_low48,
            observations=obs_list,
            climate_router_factory=mock_climate_router,
            candidate_high16_range=range(512),
        )
        self.assertEqual(crack.best_full64_seed, true_full64)
        self.assertTrue(crack.confident_identification)
        self.assertGreater(crack.z_score_separation, 8.0)

    def test_3_xoroshiro_bedrock_and_nether_strata_cracker_with_spoof_check(self) -> None:
        true_low48 = 0x89AB_CDEF_0123
        true_high16 = 0x02C4
        true_ws64 = (true_high16 << 48) | true_low48

        # Collect 36 Nether roof bedrock observations at y=123 (p=0.20, high entropy!)
        flo, fhi = XoroshiroPositionalGradientSolver.world_to_gradient_factory_seed(true_ws64, "minecraft:bedrock_roof")
        obs = []
        for i in range(44):
            x, y, z = i * 7 - 100, 123, i * 13 + 50
            present = XoroshiroPositionalGradientSolver.expected_gradient_block_present(flo, fhi, x, y, z, 127, 122)
            obs.append(XoroshiroPositionalGradientSolver.StrataObservation(x, y, z, present, is_holdout=(i >= 34)))

        verdict, hits = XoroshiroPositionalGradientSolver.filter_high16_by_strata(
            low48=true_low48,
            gradient_id="minecraft:bedrock_roof",
            anchor_full_y=127,
            anchor_zero_y=122,
            observations=obs,
            candidate_high16=range(1024),
        )
        self.assertEqual(verdict, XoroshiroPositionalGradientSolver.GradientVerdict.MATCHED_CONSISTENT)
        self.assertEqual(hits, [true_ws64])

        # Simulate custom flat-bedrock plugin (all y=123 forced False -> contradicts holdout/fit!)
        flat_obs = [XoroshiroPositionalGradientSolver.StrataObservation(i, 123, i * 3, True, is_holdout=(i >= 20)) for i in range(28)]
        v_flat, hits_flat = XoroshiroPositionalGradientSolver.filter_high16_by_strata(
            true_low48, "minecraft:bedrock_roof", 127, 122, flat_obs, range(1024)
        )
        self.assertEqual(v_flat, XoroshiroPositionalGradientSolver.GradientVerdict.CUSTOM_FLAT_OR_MODIFIED_STRATA)
        self.assertEqual(hits_flat, [])

    def test_4_end_city_triangular_spread_model(self) -> None:
        dx, dz = EndCustomRingAndCitySolver.exact_triangular_offset(0x123456789ABC, 5, -7)
        self.assertTrue(0 <= dx < 9 and 0 <= dz < 9)


if __name__ == "__main__":
    res = unittest.TextTestRunner(verbosity=2).run(
        unittest.defaultTestLoader.loadTestsFromTestCase(TestP48CustomWorldgenSuite)
    )
    if not res.wasSuccessful():
        raise SystemExit(1)
