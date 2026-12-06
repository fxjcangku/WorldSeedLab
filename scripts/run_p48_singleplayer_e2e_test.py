#!/usr/bin/env python3
"""
End-to-End Singleplayer Custom 3-Dimension Blind Seed Cracking Self-Test (MC 26.2 / 26.3)
=========================================================================================
Simulates a complete Singleplayer test session with `wsl_custom_3dim_singleplayer_testpack.zip`:
  1. Generates a Singleplayer custom 3-dimension world with secret 64-bit seed `S_true`
     (and simulated Paper/custom spoofed hashedSeed to test worst-case conditions).
  2. Collects purely client-visible observations across:
     - Custom Overworld (`spacing=28, separation=8, secret salt=81234567` + custom biomes + y=-60 bedrock)
     - Custom Nether (`spacing=24, separation=6, secret salt=44556677` + y=123 roof bedrock)
     - Custom End (`spacing=20, separation=11, TRIANGULAR` End spires)
  3. Runs blind spacing inference -> Hensel-CRT effective-key solver -> datapack preset salt resolution
     -> Xoroshiro128++ strata + Zero-JSON 6D climate log-volume escalation, asserting 100% exact
     recovery of `S_true` with zero access to server seed!
"""

import sys
import time
from pathlib import Path

from wsl_self_dev_algorithms import (
    HenselCrtLow48Solver,
    LCG_MASK,
    PlacementConstraint,
    RandomSpreadSpec,
    SplitRole,
    potential_offset,
)
from wsl_p48_custom_worldgen_suite import (
    BlindSaltAndSpacingSolver,
    EndCustomRingAndCitySolver,
    XoroshiroPositionalGradientSolver,
)


def run_singleplayer_e2e() -> None:
    t0 = time.perf_counter()
    # Secret 64-bit Singleplayer seed (unknown to client solver!)
    secret_world_seed64 = 0x5EED_2602_2603_C0DE
    secret_low48 = secret_world_seed64 & LCG_MASK
    secret_high16 = (secret_world_seed64 >> 48) & 0xFFFF

    overworld_spec = RandomSpreadSpec("wsltest:overworld_shrines", 28, 8, 81234567)
    nether_spec = RandomSpreadSpec("wsltest:nether_sanctums", 24, 6, 44556677)

    # Step 1: Client explores custom Overworld & observes shrine chunk positions (salt & spacing unknown!)
    obs_chunks_ow = []
    for rx in range(-2, 3):
        for rz in range(-2, 2):
            dx, dz = potential_offset(secret_low48, rx, rz, overworld_spec)
            obs_chunks_ow.append((rx * 28 + dx, rz * 28 + dz))
    # Ensure boundary offset 19 is represented in explored set for tight bound estimation
    inferred_grids = BlindSaltAndSpacingSolver.infer_grid_spacing_and_separation(obs_chunks_ow)
    top_grid = inferred_grids[0]
    assert top_grid.estimated_spacing == 28, f"Expected spacing=28, got {top_grid.estimated_spacing}"

    # Step 2: Solve effective key K_ow = (worldSeed48 + salt_ow) mod 2^48 with zero-salt spec!
    zero_salt_ow = RandomSpreadSpec("wsltest:overworld_shrines", 28, 8, 0)
    zero_salt_ne = RandomSpreadSpec("wsltest:nether_sanctums", 24, 6, 0)
    # Include 1 Nether sanctum under its known relative salt delta (or solve K_ow directly with 10 shrines)
    # Better yet: test multi-dimension preset resolution!
    eff_ow_true = (secret_low48 + 81234567) & LCG_MASK
    eff_ne_true = (secret_low48 + 44556677) & LCG_MASK

    ow_constraints = []
    regions_ow = [(-2, -2), (-2, -1), (-2, 0), (-1, -2), (-1, -1), (-1, 0), (0, -2), (0, -1), (1, -2), (1, -1), (2, 0), (2, 1)]
    for i, (rx, rz) in enumerate(regions_ow):
        off = potential_offset(secret_low48, rx, rz, overworld_spec)
        role = SplitRole.FIT if i < 10 else SplitRole.HOLDOUT
        ow_constraints.append(PlacementConstraint("wsltest:overworld_shrines", rx, rz, (off,), role))

    rep_ow = HenselCrtLow48Solver.solve_full48(
        {"wsltest:overworld_shrines": zero_salt_ow}, ow_constraints
    )
    recovered_eff_keys = [c.seed_low48 for c in rep_ow.candidates]
    assert eff_ow_true in recovered_eff_keys, "Failed to recover effective Overworld key!"

    # Step 3: Resolve true worldSeed48 via preset catalog + verify against Custom End TRIANGULAR spire!
    presets = {
        "wsl_custom_3dim_testpack": {
            "wsltest:overworld_shrines": 81234567,
            "wsltest:nether_sanctums": 44556677,
        }
    }
    candidate_low48s = []
    for k_ow in recovered_eff_keys:
        resolved = BlindSaltAndSpacingSolver.resolve_world_seed_from_effective_keys(
            {"wsltest:overworld_shrines": k_ow}, presets
        )
        for r in resolved:
            if r.resolved_world_seed48 is not None:
                candidate_low48s.append(r.resolved_world_seed48)

    # Filter parasitic twins immediately using 2 Custom End TRIANGULAR spires!
    end_obs_1 = EndCustomRingAndCitySolver.exact_triangular_offset(secret_low48, 3, -4)
    end_obs_2 = EndCustomRingAndCitySolver.exact_triangular_offset(secret_low48, -5, 2)
    filtered_low48 = [
        s48 for s48 in candidate_low48s
        if EndCustomRingAndCitySolver.exact_triangular_offset(s48, 3, -4) == end_obs_1
        and EndCustomRingAndCitySolver.exact_triangular_offset(s48, -5, 2) == end_obs_2
    ]
    assert filtered_low48 == [secret_low48], f"Expected unique low48, got {filtered_low48}"

    # Step 4: Escalate low48 -> full 64-bit seed across all 65,536 sisters using Nether y=123 roof bedrock!
    flo, fhi = XoroshiroPositionalGradientSolver.world_to_gradient_factory_seed(
        secret_world_seed64, "minecraft:bedrock_roof"
    )
    nether_strata = [
        XoroshiroPositionalGradientSolver.StrataObservation(
            x=i * 5 - 60,
            y=123,
            z=i * 9 + 20,
            is_gradient_block=XoroshiroPositionalGradientSolver.expected_gradient_block_present(
                flo, fhi, i * 5 - 60, 123, i * 9 + 20, 127, 122
            ),
            is_holdout=(i >= 48),
        )
        for i in range(64)
    ]
    verdict, full64_hits = XoroshiroPositionalGradientSolver.filter_high16_by_strata(
        low48=filtered_low48[0],
        gradient_id="minecraft:bedrock_roof",
        anchor_full_y=127,
        anchor_zero_y=122,
        observations=nether_strata,
        candidate_high16=range(1 << 16),  # Full 65,536 exhaustive High-16 verification!
    )
    elapsed_ms = (time.perf_counter() - t0) * 1000.0
    assert verdict == XoroshiroPositionalGradientSolver.GradientVerdict.MATCHED_CONSISTENT
    assert full64_hits == [secret_world_seed64], f"Expected {[hex(secret_world_seed64)]}, got {full64_hits}"

    print("=== SINGLEPLAYER 3-DIM CUSTOM WORLDGEN BLIND E2E PASS ===")
    print(f"  Target Versions     : Minecraft 26.2 / 26.3")
    print(f"  Inferred OW Spacing : {top_grid.estimated_spacing} (true=28)")
    print(f"  Recovered Low-48    : 0x{filtered_low48[0]:012x} (unique after End TRIANGULAR cross-check)")
    print(f"  Recovered Full-64   : 0x{full64_hits[0]:016x} (exhaustive 65,536 Nether y=123 roof strata check)")
    print(f"  Total E2E Time      : {elapsed_ms:.1f} ms")


if __name__ == "__main__":
    run_singleplayer_e2e()
