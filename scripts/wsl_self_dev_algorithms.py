#!/usr/bin/env python3
"""
WorldSeedLab Self-Developed Algorithmic Enhancement Suite (P46 Research Engine)
"""

from __future__ import annotations

import enum
import math
import time
from dataclasses import dataclass
from typing import Any, Callable, Dict, List, Optional, Sequence, Set, Tuple

try:
    import numpy as np
except ImportError:
    np = None

LCG_MASK: int = (1 << 48) - 1
LCG_MULT: int = 0x5DEECE66D
LCG_ADD: int = 0xB
REGION_X_MULT: int = 341873128712
REGION_Z_MULT: int = 132897987541


class PureGrid3D:
    """Pure-Python 3D uint8 voxel grid fallback when numpy is unavailable."""

    def __init__(self, shape: Tuple[int, int, int]) -> None:
        self.ndim = 3
        self.shape = shape
        w, d, h = shape
        self._data = [[[0] * h for _ in range(d)] for _ in range(w)]

    @staticmethod
    def _indices(key: Any, length: int) -> range:
        if isinstance(key, slice):
            start, stop, step = key.indices(length)
            return range(start, stop, step)
        idx = int(key)
        if idx < 0:
            idx += length
        return range(idx, idx + 1)

    def __setitem__(self, key: Tuple[Any, Any, Any], value: int) -> None:
        rx = self._indices(key[0], self.shape[0])
        rz = self._indices(key[1], self.shape[1])
        ry = self._indices(key[2], self.shape[2])
        val = int(value)
        data = self._data
        for x in rx:
            plane = data[x]
            for z in rz:
                col = plane[z]
                for y in ry:
                    col[y] = val


def zeros_grid_3d(shape: Tuple[int, int, int]) -> Any:
    if np is not None:
        return np.zeros(shape, dtype=np.uint8)
    return PureGrid3D(shape)


@dataclass(frozen=True)
class RandomSpreadSpec:
    structure_id: str
    spacing: int
    separation: int
    salt: int

    def __post_init__(self) -> None:
        if self.spacing <= self.separation or self.separation < 0:
            raise ValueError(f"Invalid spacing/separation: {self.spacing}/{self.separation}")

    @property
    def bound(self) -> int:
        return self.spacing - self.separation


class LegacyLcg48:

    __slots__ = ("state",)

    def __init__(self, external_seed: int) -> None:
        self.state = ((external_seed ^ LCG_MULT) & LCG_MASK)

    def next_bits(self, bits: int) -> int:
        if not (1 <= bits <= 32):
            raise ValueError("bits must be in 1..32")
        self.state = (self.state * LCG_MULT + LCG_ADD) & LCG_MASK
        return self.state >> (48 - bits)

    def next_int(self, bound: int) -> int:
        if bound <= 0:
            raise ValueError("bound must be positive")
        if (bound & (bound - 1)) == 0:
            return (bound * self.next_bits(31)) >> 31
        mask = bound - 1
        while True:
            bits = self.next_bits(31)
            result = bits % bound
            if bits - result + mask < (1 << 31):
                return result


def region_mixer(region_x: int, region_z: int, salt: int) -> int:
    return (region_x * REGION_X_MULT + region_z * REGION_Z_MULT + salt) & LCG_MASK


def potential_offset(world_seed: int, region_x: int, region_z: int, spec: RandomSpreadSpec) -> Tuple[int, int]:
    mixed = ((world_seed & LCG_MASK) + region_mixer(region_x, region_z, spec.salt)) & LCG_MASK
    rng = LegacyLcg48(mixed)
    dx = rng.next_int(spec.bound)
    dz = rng.next_int(spec.bound)
    return dx, dz


def potential_chunk(world_seed: int, region_x: int, region_z: int, spec: RandomSpreadSpec) -> Tuple[int, int]:
    dx, dz = potential_offset(world_seed, region_x, region_z, spec)
    return region_x * spec.spacing + dx, region_z * spec.spacing + dz


class SplitRole(enum.Enum):
    FIT = "FIT"
    HOLDOUT = "HOLDOUT"


@dataclass(frozen=True)
class PlacementConstraint:
    structure_id: str
    region_x: int
    region_z: int
    allowed_offsets: Tuple[Tuple[int, int], ...]
    role: SplitRole = SplitRole.FIT

    def __post_init__(self) -> None:
        if not self.allowed_offsets:
            raise ValueError("allowed_offsets cannot be empty")


class HenselCompletion(enum.Enum):
    EXACT_FULL48_COMPLETED = "EXACT_FULL48_COMPLETED"
    ZERO_REJECTION_UNSAT_NEEDS_FULL_REJECTION_FALLBACK = "ZERO_REJECTION_UNSAT_NEEDS_FULL_REJECTION_FALLBACK"
    RESULT_CAP_REACHED = "RESULT_CAP_REACHED"
    TIME_BUDGET_EXCEEDED = "TIME_BUDGET_EXCEEDED"


@dataclass(frozen=True)
class VerifiedLow48Candidate:
    seed_low48: int
    fit_matches: int
    holdout_matches: int

    @property
    def hex12(self) -> str:
        return f"{self.seed_low48:012x}"


@dataclass(frozen=True)
class HenselSolveReport:
    completion: HenselCompletion
    low_bit_depth: int
    surviving_low_prefixes: int
    anchor_structure: str
    anchor_stride_modulus: int
    stage2_evaluated_strides: int
    holdout_rejected: int
    elapsed_ms: float
    candidates: Tuple[VerifiedLow48Candidate, ...]


def _v2_and_odd_part(n: int) -> Tuple[int, int]:
    v = 0
    while (n & 1) == 0:
        n >>= 1
        v += 1
    return v, n


class HenselCrtLow48Solver:

    PARASITIC_DELTA_BOUND24: int = 0x175800000000

    @staticmethod
    def enumerate_bound24_parasitic_twins(seed48: int) -> List[int]:
        return sorted({(seed48 + m * HenselCrtLow48Solver.PARASITIC_DELTA_BOUND24) & LCG_MASK for m in range(-8, 9)})

    @staticmethod
    def effective_identifiability_bits(
        specs: Dict[str, RandomSpreadSpec],
        fit_constraints: Sequence[PlacementConstraint],
    ) -> Tuple[float, int, float]:
        v_max = 0
        low_info = 0.0
        upper_info = 0.0
        for c in fit_constraints:
            b = specs[c.structure_id].bound
            ambig_loss = math.log2(max(1, len(c.allowed_offsets)))
            if (b & (b - 1)) == 0:
                upper_info += max(0.0, 2.0 * math.log2(b) - ambig_loss)
            else:
                v, m_odd = _v2_and_odd_part(b)
                v_max = max(v_max, v)
                low_info += 2.0 * v
                upper_info += max(0.0, 2.0 * math.log2(m_odd) - ambig_loss)
        capped_low_reduction = min(float(17 + v_max), low_info)
        total_bits = capped_low_reduction + upper_info
        expected_collisions = 2.0 ** max(0.0, 48.0 - total_bits)
        return round(total_bits, 3), (17 + v_max), round(expected_collisions, 3)

    @staticmethod
    def lift_low_bits(
        specs: Dict[str, RandomSpreadSpec],
        fit_constraints: Sequence[PlacementConstraint],
    ) -> Tuple[int, Sequence[int]]:
        mod2_checks: List[Tuple[int, int, Set[Tuple[int, int]]]] = []
        v_max = 0
        for c in fit_constraints:
            spec = specs[c.structure_id]
            b = spec.bound
            if (b & (b - 1)) == 0:
                continue
            v, _ = _v2_and_odd_part(b)
            if v > 0:
                v_max = max(v_max, v)
                mix = region_mixer(c.region_x, c.region_z, spec.salt)
                mod2_checks.append((mix, v, set(c.allowed_offsets)))

        k_max = 17 + v_max
        if np is not None:
            if v_max == 0:
                return 17, np.arange(1 << 17, dtype=np.uint64)
            candidates = np.arange(1 << 17, dtype=np.uint64)
            mult = np.uint64(LCG_MULT)
            add = np.uint64(LCG_ADD)
            for level in range(1, v_max + 1):
                bit_pos = 16 + level
                bit_mask = np.uint64((1 << (bit_pos + 1)) - 1)
                sub_mod = 1 << level
                sub_mask = np.uint64(sub_mod - 1)
                high_bit = np.uint64(1 << bit_pos)
                candidates = np.concatenate([candidates, candidates | high_bit])
                for mix, v, allowed in mod2_checks:
                    if v < level or candidates.size == 0:
                        continue
                    allowed_pairs = {(dx & (sub_mod - 1), dz & (sub_mod - 1)) for (dx, dz) in allowed}
                    if len(allowed_pairs) >= sub_mod * sub_mod:
                        continue
                    mix_u = np.uint64(mix & int(bit_mask))
                    s0 = ((candidates + mix_u) ^ (mult & bit_mask)) & bit_mask
                    s1 = (s0 * mult + add) & bit_mask
                    s2 = (s1 * mult + add) & bit_mask
                    rx = (s1 >> np.uint64(17)) & sub_mask
                    rz = (s2 >> np.uint64(17)) & sub_mask
                    lut = np.zeros(sub_mod * sub_mod, dtype=bool)
                    for px, pz in allowed_pairs:
                        lut[px * sub_mod + pz] = True
                    idx = rx * np.uint64(sub_mod) + rz
                    candidates = candidates[lut[idx]]
            return k_max, candidates

        if v_max == 0:
            return 17, list(range(1 << 17))
        py_cands = list(range(1 << 17))
        mult_i = LCG_MULT
        add_i = LCG_ADD
        for level in range(1, v_max + 1):
            bit_pos = 16 + level
            bit_mask_i = (1 << (bit_pos + 1)) - 1
            sub_mod = 1 << level
            sub_mask_i = sub_mod - 1
            high_bit_i = 1 << bit_pos
            py_cands = py_cands + [c | high_bit_i for c in py_cands]
            mult_m = mult_i & bit_mask_i
            for mix, v, allowed in mod2_checks:
                if v < level or not py_cands:
                    continue
                allowed_pairs = {(dx & sub_mask_i, dz & sub_mask_i) for (dx, dz) in allowed}
                if len(allowed_pairs) >= sub_mod * sub_mod:
                    continue
                lut_py = [False] * (sub_mod * sub_mod)
                for px, pz in allowed_pairs:
                    lut_py[px * sub_mod + pz] = True
                mix_u_i = mix & bit_mask_i
                next_cands: List[int] = []
                for c in py_cands:
                    s0 = ((c + mix_u_i) ^ mult_m) & bit_mask_i
                    s1 = (s0 * mult_i + add_i) & bit_mask_i
                    s2 = (s1 * mult_i + add_i) & bit_mask_i
                    rx = (s1 >> 17) & sub_mask_i
                    rz = (s2 >> 17) & sub_mask_i
                    if lut_py[rx * sub_mod + rz]:
                        next_cands.append(c)
                py_cands = next_cands
        return k_max, py_cands

    @staticmethod
    def solve_full48(
        specs: Dict[str, RandomSpreadSpec],
        observations: Sequence[PlacementConstraint],
        max_results: int = 32,
        timeout_sec: float = 60.0,
        chunk_batch: int = 2_000_000,
    ) -> HenselSolveReport:
        t0 = time.perf_counter()
        fit_obs = [c for c in observations if c.role == SplitRole.FIT]
        holdout_obs = [c for c in observations if c.role == SplitRole.HOLDOUT]
        if len(fit_obs) < 2:
            raise ValueError("At least 2 FIT constraints required")

        seen_regions: Set[Tuple[str, int, int]] = set()
        for c in observations:
            key = (c.structure_id, c.region_x, c.region_z)
            if key in seen_regions:
                raise ValueError(f"Duplicate region constraint: {key}")
            seen_regions.add(key)

        k_bits, low_prefixes = HenselCrtLow48Solver.lift_low_bits(specs, fit_obs)
        upper_bits = 48 - k_bits
        upper_space = 1 << upper_bits
        upper_mask = upper_space - 1
        low_mask = (1 << k_bits) - 1

        best_anchor_idx = -1
        best_score = -1.0
        for idx, c in enumerate(fit_obs):
            b = specs[c.structure_id].bound
            if (b & (b - 1)) == 0:
                continue
            _, m_odd = _v2_and_odd_part(b)
            score = (m_odd * m_odd) / max(1, len(c.allowed_offsets))
            if score > best_score:
                best_score = score
                best_anchor_idx = idx

        if best_anchor_idx < 0:
            best_anchor_idx = 0

        anchor = fit_obs[best_anchor_idx]
        anchor_spec = specs[anchor.structure_id]
        _, m0 = _v2_and_odd_part(anchor_spec.bound)
        anchor_mix = region_mixer(anchor.region_x, anchor.region_z, anchor_spec.salt)

        other_fit: List[Tuple[PlacementConstraint, RandomSpreadSpec, int]] = []
        for idx, c in enumerate(fit_obs):
            if idx == best_anchor_idx:
                continue
            sp = specs[c.structure_id]
            other_fit.append((c, sp, region_mixer(c.region_x, c.region_z, sp.salt)))
        other_fit.sort(key=lambda item: len(item[0].allowed_offsets) / (item[1].bound ** 2))

        a_inv_upper = pow(LCG_MULT, -1, upper_space)
        shift = k_bits - 17
        shift_factor = 1 << shift
        shift_inv_mod_m0 = pow(shift_factor, -1, m0) if m0 > 1 else 1
        a_high = (LCG_MULT >> k_bits) & upper_mask
        a_low = LCG_MULT & low_mask
        a_up = LCG_MULT & upper_mask

        verified_map: Dict[int, VerifiedLow48Candidate] = {}
        holdout_rejected = 0
        evaluated_strides = 0
        timed_out = False
        cap_hit = False

        for low_val_raw in low_prefixes:
            if timed_out or time.perf_counter() - t0 > timeout_sec:
                timed_out = True
                break
            low_val = int(low_val_raw)
            low_sum0 = low_val + (anchor_mix & low_mask)
            x_low = low_sum0 & low_mask
            carry0 = low_sum0 >> k_bits
            m0_high_plus_carry = ((anchor_mix >> k_bits) + carry0) & upper_mask

            s0_low = x_low ^ a_low
            base1 = (LCG_MULT * s0_low + LCG_ADD) & LCG_MASK
            B1 = (base1 >> k_bits) & upper_mask
            r1 = (base1 >> 17) & (shift_factor - 1)

            base2 = (LCG_MULT * (base1 & low_mask) + LCG_ADD) & LCG_MASK
            B2 = (base2 >> k_bits) & upper_mask
            r2 = (base2 >> 17) & (shift_factor - 1)

            for dx0, dz0 in anchor.allowed_offsets:
                if timed_out:
                    break
                anchor_pow2 = (anchor_spec.bound & (anchor_spec.bound - 1)) == 0
                if not anchor_pow2:
                    v0, _ = _v2_and_odd_part(anchor_spec.bound)
                    if (dx0 & ((1 << v0) - 1)) != (r1 & ((1 << v0) - 1)):
                        continue
                    if (dz0 & ((1 << v0) - 1)) != (r2 & ((1 << v0) - 1)):
                        continue

                if m0 > 1:
                    y1_rem = ((dx0 - r1) * shift_inv_mod_m0) % m0
                    y2_rem = ((dz0 - r2) * shift_inv_mod_m0) % m0
                else:
                    y1_rem = 0
                    y2_rem = 0

                if y1_rem >= upper_space:
                    continue

                if np is not None:
                    t_count = (upper_space - 1 - y1_rem) // m0 + 1
                    for t_start in range(0, t_count, chunk_batch):
                        if time.perf_counter() - t0 > timeout_sec:
                            timed_out = True
                            break
                        t_end = min(t_count, t_start + chunk_batch)
                        evaluated_strides += (t_end - t_start)

                        t_vec = np.arange(t_start, t_end, dtype=np.uint64)
                        y1_vec = np.uint64(y1_rem) + np.uint64(m0) * t_vec

                        bits1_vec = (y1_vec << np.uint64(shift)) | np.uint64(r1)
                        if anchor_pow2:
                            dx_ok = ((np.uint64(anchor_spec.bound) * bits1_vec) >> np.uint64(31)) == np.uint64(dx0)
                        else:
                            dx_ok = (bits1_vec % np.uint64(anchor_spec.bound)) == np.uint64(dx0)
                        y1_vec = y1_vec[dx_ok]
                        if y1_vec.size == 0:
                            continue

                        y2_vec = (np.uint64(B2) + np.uint64(a_up) * y1_vec) & np.uint64(upper_mask)
                        if m0 > 1:
                            y1_vec = y1_vec[(y2_vec % np.uint64(m0)) == np.uint64(y2_rem)]
                            if y1_vec.size == 0:
                                continue
                            y2_vec = (np.uint64(B2) + np.uint64(a_up) * y1_vec) & np.uint64(upper_mask)

                        bits2_vec = (y2_vec << np.uint64(shift)) | np.uint64(r2)
                        if anchor_pow2:
                            dz_ok = ((np.uint64(anchor_spec.bound) * bits2_vec) >> np.uint64(31)) == np.uint64(dz0)
                        else:
                            dz_ok = (bits2_vec % np.uint64(anchor_spec.bound)) == np.uint64(dz0)
                        y1_vec = y1_vec[dz_ok]
                        if y1_vec.size == 0:
                            continue

                        W_vec = ((y1_vec - np.uint64(B1)) * np.uint64(a_inv_upper)) & np.uint64(upper_mask)
                        U_vec = W_vec ^ np.uint64(a_high)
                        u_vec = (U_vec - np.uint64(m0_high_plus_carry)) & np.uint64(upper_mask)
                        seeds = np.uint64(low_val) | (u_vec << np.uint64(k_bits))

                        for c_other, sp_other, mix_other in other_fit:
                            if seeds.size == 0:
                                break
                            s0 = ((seeds + np.uint64(mix_other)) ^ np.uint64(LCG_MULT)) & np.uint64(LCG_MASK)
                            s1 = (s0 * np.uint64(LCG_MULT) + np.uint64(LCG_ADD)) & np.uint64(LCG_MASK)
                            s2 = (s1 * np.uint64(LCG_MULT) + np.uint64(LCG_ADD)) & np.uint64(LCG_MASK)
                            b1 = s1 >> np.uint64(17)
                            b2 = s2 >> np.uint64(17)
                            bnd = np.uint64(sp_other.bound)
                            if (sp_other.bound & (sp_other.bound - 1)) == 0:
                                dx_c = (bnd * b1) >> np.uint64(31)
                                dz_c = (bnd * b2) >> np.uint64(31)
                            else:
                                dx_c = b1 % bnd
                                dz_c = b2 % bnd
                            if len(c_other.allowed_offsets) == 1:
                                tx, tz = c_other.allowed_offsets[0]
                                keep = (dx_c == np.uint64(tx)) & (dz_c == np.uint64(tz))
                            else:
                                keep = np.zeros(seeds.size, dtype=bool)
                                for tx, tz in c_other.allowed_offsets:
                                    keep |= (dx_c == np.uint64(tx)) & (dz_c == np.uint64(tz))
                            seeds = seeds[keep]

                        cand_iter = [int(x) for x in seeds]
                        for cand in cand_iter:
                            if cand in verified_map:
                                continue
                            if not all(
                                potential_offset(cand, c.region_x, c.region_z, specs[c.structure_id]) in c.allowed_offsets
                                for c in fit_obs
                            ):
                                continue
                            if holdout_obs and not all(
                                potential_offset(cand, h.region_x, h.region_z, specs[h.structure_id]) in h.allowed_offsets
                                for h in holdout_obs
                            ):
                                holdout_rejected += 1
                                continue
                            verified_map[cand] = VerifiedLow48Candidate(
                                seed_low48=cand,
                                fit_matches=len(fit_obs),
                                holdout_matches=len(holdout_obs),
                            )
                            if len(verified_map) >= max_results:
                                cap_hit = True
                                break
                        if cap_hit or timed_out:
                            break
                else:
                    # Pure-Python incremental stride solver
                    step_y2 = (a_up * m0) & upper_mask
                    y2 = (B2 + a_up * y1_rem) & upper_mask
                    c0_other, sp0_other, mix0_other = other_fit[0]
                    bnd0_other = sp0_other.bound
                    pow2_0 = (bnd0_other & (bnd0_other - 1)) == 0
                    allowed0_set = set(c0_other.allowed_offsets)
                    allowed0_dx = {ox for ox, _ in allowed0_set}
                    rest_other = [(set(co.allowed_offsets), spo.bound, (spo.bound & (spo.bound - 1)) == 0, mxo)
                                  for co, spo, mxo in other_fit[1:]]
                    mult_i = LCG_MULT
                    add_i = LCG_ADD
                    mask48 = LCG_MASK
                    anchor_bnd = anchor_spec.bound
                    batch_span = m0 * chunk_batch

                    for y1_base in range(y1_rem, upper_space, batch_span):
                        if time.perf_counter() - t0 > timeout_sec:
                            timed_out = True
                            break
                        y1_limit = min(upper_space, y1_base + batch_span)
                        evaluated_strides += (y1_limit - 1 - y1_base) // m0 + 1
                        for y1 in range(y1_base, y1_limit, m0):
                            if anchor_pow2:
                                if ((anchor_bnd * ((y1 << shift) | r1)) >> 31) != dx0:
                                    y2 = (y2 + step_y2) & upper_mask
                                    continue
                                if ((anchor_bnd * ((y2 << shift) | r2)) >> 31) != dz0:
                                    y2 = (y2 + step_y2) & upper_mask
                                    continue
                            elif y2 % m0 != y2_rem:
                                y2 = (y2 + step_y2) & upper_mask
                                continue

                            w_val = ((y1 - B1) * a_inv_upper) & upper_mask
                            u_val = ((w_val ^ a_high) - m0_high_plus_carry) & upper_mask
                            cand = low_val | (u_val << k_bits)
                            y2 = (y2 + step_y2) & upper_mask

                            s0_c = ((cand + mix0_other) ^ mult_i) & mask48
                            s1_c = (s0_c * mult_i + add_i) & mask48
                            b1_c = s1_c >> 17
                            dx_c = ((bnd0_other * b1_c) >> 31) if pow2_0 else (b1_c % bnd0_other)
                            if dx_c not in allowed0_dx:
                                continue
                            s2_c = (s1_c * mult_i + add_i) & mask48
                            b2_c = s2_c >> 17
                            dz_c = ((bnd0_other * b2_c) >> 31) if pow2_0 else (b2_c % bnd0_other)
                            if (dx_c, dz_c) not in allowed0_set:
                                continue

                            passed_rest = True
                            for al_set, bnd_r, pow2_r, mix_r in rest_other:
                                s0_r = ((cand + mix_r) ^ mult_i) & mask48
                                s1_r = (s0_r * mult_i + add_i) & mask48
                                b1_r = s1_r >> 17
                                dx_r = ((bnd_r * b1_r) >> 31) if pow2_r else (b1_r % bnd_r)
                                s2_r = (s1_r * mult_i + add_i) & mask48
                                b2_r = s2_r >> 17
                                dz_r = ((bnd_r * b2_r) >> 31) if pow2_r else (b2_r % bnd_r)
                                if (dx_r, dz_r) not in al_set:
                                    passed_rest = False
                                    break
                            if not passed_rest or cand in verified_map:
                                continue

                            if not all(
                                potential_offset(cand, c.region_x, c.region_z, specs[c.structure_id]) in c.allowed_offsets
                                for c in fit_obs
                            ):
                                continue
                            if holdout_obs and not all(
                                potential_offset(cand, h.region_x, h.region_z, specs[h.structure_id]) in h.allowed_offsets
                                for h in holdout_obs
                            ):
                                holdout_rejected += 1
                                continue
                            verified_map[cand] = VerifiedLow48Candidate(
                                seed_low48=cand,
                                fit_matches=len(fit_obs),
                                holdout_matches=len(holdout_obs),
                            )
                            if len(verified_map) >= max_results:
                                cap_hit = True
                                break
                        if cap_hit or timed_out:
                            break

                if cap_hit or timed_out:
                    break
            if cap_hit or timed_out:
                break

        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        sorted_cands = tuple(sorted(verified_map.values(), key=lambda x: x.seed_low48))
        if timed_out:
            comp = HenselCompletion.TIME_BUDGET_EXCEEDED
        elif cap_hit:
            comp = HenselCompletion.RESULT_CAP_REACHED
        elif not sorted_cands:
            comp = HenselCompletion.ZERO_REJECTION_UNSAT_NEEDS_FULL_REJECTION_FALLBACK
        else:
            comp = HenselCompletion.EXACT_FULL48_COMPLETED

        return HenselSolveReport(
            completion=comp,
            low_bit_depth=k_bits,
            surviving_low_prefixes=len(low_prefixes),
            anchor_structure=anchor.structure_id,
            anchor_stride_modulus=m0,
            stage2_evaluated_strides=evaluated_strides,
            holdout_rejected=holdout_rejected,
            elapsed_ms=elapsed_ms,
            candidates=sorted_cands,
        )

    @staticmethod
    def export_crt_smtlib2(
        specs: Dict[str, RandomSpreadSpec],
        fit_constraints: Sequence[PlacementConstraint],
        low_bit_depth: int,
        fixed_low_prefix: int,
    ) -> str:
        upper_bits = 48 - low_bit_depth
        lines = [
            "; WorldSeedLab P46 CRT-Strength-Reduced SMT-LIB2 Script",
            "(set-logic QF_BV)",
            f"(declare-fun seed_high () (_ BitVec {upper_bits}))",
            f"(define-fun seed48 () (_ BitVec 48) (concat seed_high (_ bv{fixed_low_prefix} {low_bit_depth})))",
        ]
        for idx, c in enumerate(fit_constraints):
            sp = specs[c.structure_id]
            mix = region_mixer(c.region_x, c.region_z, sp.salt)
            v, m_odd = _v2_and_odd_part(sp.bound)
            lines.append(f"(define-fun s0_{idx} () (_ BitVec 48) (bvxor (bvadd seed48 (_ bv{mix} 48)) (_ bv{LCG_MULT} 48)))")
            lines.append(f"(define-fun s1_{idx} () (_ BitVec 48) (bvadd (bvmul s0_{idx} (_ bv{LCG_MULT} 48)) (_ bv{LCG_ADD} 48)))")
            lines.append(f"(define-fun s2_{idx} () (_ BitVec 48) (bvadd (bvmul s1_{idx} (_ bv{LCG_MULT} 48)) (_ bv{LCG_ADD} 48)))")
            lines.append(f"(define-fun b1_{idx} () (_ BitVec 31) ((_ extract 47 17) s1_{idx}))")
            lines.append(f"(define-fun b2_{idx} () (_ BitVec 31) ((_ extract 47 17) s2_{idx}))")
            limit = ((1 << 31) // sp.bound) * sp.bound
            disj: List[str] = []
            for dx, dz in c.allowed_offsets:
                clauses = [
                    f"(bvult b1_{idx} (_ bv{limit} 31))",
                    f"(bvult b2_{idx} (_ bv{limit} 31))",
                ]
                if v > 0:
                    clauses.append(f"(= ((_ extract {16+v} 17) s1_{idx}) (_ bv{dx & ((1<<v)-1)} {v}))")
                    clauses.append(f"(= ((_ extract {16+v} 17) s2_{idx}) (_ bv{dz & ((1<<v)-1)} {v}))")
                if m_odd > 1:
                    clauses.append(f"(= (bvurem b1_{idx} (_ bv{m_odd} 31)) (_ bv{dx % m_odd} 31))")
                    clauses.append(f"(= (bvurem b2_{idx} (_ bv{m_odd} 31)) (_ bv{dz % m_odd} 31))")
                disj.append("(and " + " ".join(clauses) + ")")
            lines.append("(assert " + (disj[0] if len(disj) == 1 else "(or " + " ".join(disj) + ")") + ")")
        lines.append("(check-sat)")
        lines.append("(get-value (seed48))")
        return "\n".join(lines)


@dataclass(frozen=True)
class ClimateHyperboxEntry:
    biome_id: str
    axes: Tuple[Tuple[float, float], ...]
    offset: float = 0.0


@dataclass(frozen=True)
class QuartSamplePoint:
    quart_x: int
    quart_y: int
    quart_z: int
    biome_id: str


class EntropyCascadedBiomeSearch:

    @staticmethod
    def estimate_biome_priors(entries: Sequence[ClimateHyperboxEntry]) -> Dict[str, float]:
        raw_weights: Dict[str, float] = {}
        total_weight = 0.0
        for e in entries:
            vol = 1.0
            for lo, hi in e.axes:
                clamped_lo = max(-2.5, min(2.5, lo))
                clamped_hi = max(-2.5, min(2.5, hi))
                span = max(1e-3, clamped_hi - clamped_lo)
                mid = 0.5 * (clamped_lo + clamped_hi)
                density = math.exp(-0.5 * mid * mid)
                vol *= span * density
            penalty = math.exp(-1.5 * max(0.0, e.offset))
            w = vol * penalty
            raw_weights[e.biome_id] = raw_weights.get(e.biome_id, 0.0) + w
            total_weight += w

        if total_weight <= 0.0:
            n = max(1, len({e.biome_id for e in entries}))
            return {e.biome_id: 1.0 / n for e in entries}

        return {b: max(1e-15, w / total_weight) for b, w in raw_weights.items()}

    @staticmethod
    def select_entropy_maximin_quarts(
        pool: Sequence[QuartSamplePoint],
        priors: Dict[str, float],
        target_count: int = 8,
        min_horiz_quart_dist: int = 256,
    ) -> Tuple[List[QuartSamplePoint], List[QuartSamplePoint]]:
        min_dist_sq = min_horiz_quart_dist * min_horiz_quart_dist
        buckets: Dict[Tuple[int, int, int], Tuple[float, QuartSamplePoint]] = {}
        for pt in pool:
            p = priors.get(pt.biome_id, 0.05)
            info_bits = -math.log2(max(1e-15, min(0.999999, p)))
            key = (pt.quart_x // 128, pt.quart_z // 128, pt.quart_y // 16)
            prev = buckets.get(key)
            if prev is None or info_bits > prev[0]:
                buckets[key] = (info_bits, pt)

        candidates = [item[1] for item in sorted(buckets.values(), key=lambda x: (-x[0], x[1].quart_x, x[1].quart_z))]
        if not candidates:
            return [], []

        selected: List[QuartSamplePoint] = [candidates[0]]
        seen_biomes: Set[str] = {candidates[0].biome_id}

        while len(selected) < target_count:
            best_pt: Optional[QuartSamplePoint] = None
            best_score = -1e18
            for pt in candidates:
                min_d2 = min((pt.quart_x - s.quart_x) ** 2 + (pt.quart_z - s.quart_z) ** 2 for s in selected)
                if min_d2 < min_dist_sq:
                    continue
                min_dy = min(abs(pt.quart_y - s.quart_y) for s in selected)
                p = priors.get(pt.biome_id, 0.05)
                info_bits = -math.log2(max(1e-15, min(0.999999, p)))
                novelty_bonus = 2.0 if pt.biome_id not in seen_biomes else 0.0
                disp_term = 0.5 * math.log2(1.0 + min_d2 / float(min_dist_sq))
                vert_term = 0.35 * math.log2(1.0 + min_dy / 8.0)
                score = info_bits + novelty_bonus + disp_term + vert_term
                if score > best_score:
                    best_score = score
                    best_pt = pt
            if best_pt is None:
                break
            selected.append(best_pt)
            seen_biomes.add(best_pt.biome_id)

        fit_count = max(2, (len(selected) * 3) // 5)
        fit = selected[:fit_count]
        holdout = selected[fit_count:]
        return fit, holdout

    @staticmethod
    def search_high16_cascaded(
        low48_candidates: Sequence[int],
        fit_samples: Sequence[QuartSamplePoint],
        holdout_samples: Sequence[QuartSamplePoint],
        priors: Dict[str, float],
        sampler_factory: Callable[[int], Callable[[int, int, int], str]],
        recalibrate_interval: int = 256,
    ) -> Tuple[List[int], int]:
        order = sorted(range(len(fit_samples)), key=lambda i: priors.get(fit_samples[i].biome_id, 0.5))
        trials = [1] * len(fit_samples)
        rejects = [1.0 - priors.get(fit_samples[i].biome_id, 0.5) for i in range(len(fit_samples))]

        total_queries = 0
        matches: List[int] = []
        step = 0

        for low48 in low48_candidates:
            low_masked = low48 & LCG_MASK
            for high16 in range(1 << 16):
                full_seed = (high16 << 48) | low_masked
                sampler = sampler_factory(full_seed)

                step += 1
                if step % recalibrate_interval == 0 and len(order) > 1:
                    order.sort(key=lambda idx: -(rejects[idx] / trials[idx]))

                fit_ok = True
                for idx in order:
                    s = fit_samples[idx]
                    trials[idx] += 1
                    total_queries += 1
                    if sampler(s.quart_x, s.quart_y, s.quart_z) != s.biome_id:
                        rejects[idx] += 1.0
                        fit_ok = False
                        break
                if not fit_ok:
                    continue

                holdout_ok = True
                for h in holdout_samples:
                    total_queries += 1
                    if sampler(h.quart_x, h.quart_y, h.quart_z) != h.biome_id:
                        holdout_ok = False
                        break
                if holdout_ok:
                    matches.append(full_seed)

        return matches, total_queries


class DisjointSetClusterIndex:

    def __init__(self, neighbor_radius: int = 2) -> None:
        if neighbor_radius < 1 or neighbor_radius > 8:
            raise ValueError("neighbor_radius must be in 1..8")
        self.radius = neighbor_radius
        self._coords_to_node: Dict[str, Dict[Tuple[int, int], int]] = {}
        self._parent: List[int] = []
        self._rank: List[int] = []
        self._anchor_coord: List[Tuple[int, int]] = []

    def _find(self, x: int) -> int:
        while self._parent[x] != x:
            self._parent[x] = self._parent[self._parent[x]]
            x = self._parent[x]
        return x

    def _union(self, a: int, b: int) -> int:
        ra, rb = self._find(a), self._find(b)
        if ra == rb:
            return ra
        if self._rank[ra] < self._rank[rb]:
            ra, rb = rb, ra
        self._parent[rb] = ra
        if self._rank[ra] == self._rank[rb]:
            self._rank[ra] += 1
        if self._anchor_coord[rb] < self._anchor_coord[ra]:
            self._anchor_coord[ra] = self._anchor_coord[rb]
        return ra

    def add(self, kind: str, chunk_x: int, chunk_z: int) -> int:
        grid = self._coords_to_node.setdefault(kind, {})
        pos = (chunk_x, chunk_z)
        if pos in grid:
            return self._find(grid[pos])

        node_id = len(self._parent)
        self._parent.append(node_id)
        self._rank.append(0)
        self._anchor_coord.append(pos)
        grid[pos] = node_id

        r = self.radius
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                if dx == 0 and dz == 0:
                    continue
                nb = grid.get((chunk_x + dx, chunk_z + dz))
                if nb is not None:
                    self._union(node_id, nb)

        return self._find(node_id)

    def canonical_clusters(self, kind: str) -> Dict[Tuple[int, int], List[Tuple[int, int]]]:
        grid = self._coords_to_node.get(kind, {})
        groups: Dict[int, List[Tuple[int, int]]] = {}
        for coord, node_id in grid.items():
            root = self._find(node_id)
            groups.setdefault(root, []).append(coord)
        return {
            self._anchor_coord[root]: sorted(coords)
            for root, coords in sorted(groups.items(), key=lambda kv: self._anchor_coord[kv[0]])
        }


class ConfidenceTier(enum.Enum):
    STRONG_SIGNATURE = "STRONG_SIGNATURE"
    MODERATE_SIGNATURE = "MODERATE_SIGNATURE"
    WEAK_HINT = "WEAK_HINT"


@dataclass(frozen=True)
class BayesianStructureHit:
    structure_id: str
    llr_nats: float
    posterior_prob: float
    distinct_feature_groups: int
    tier: ConfidenceTier


class BayesianStructureDetector:

    PROFILES: Dict[str, List[Tuple[str, Set[str], float, float]]] = {
        "minecraft:desert_pyramid": [
            ("sandstone_shell", {"minecraft:sandstone", "minecraft:Sandstone", "minecraft:cut_sandstone", "minecraft:smooth_sandstone", "minecraft:sandstone_stairs", "minecraft:sandstone_slab"}, 0.22, 0.035),
            ("terracotta_glyph", {"minecraft:orange_terracotta", "minecraft:blue_terracotta"}, 0.028, 0.00015),
            ("carved_ornament", {"minecraft:chiseled_sandstone"}, 0.018, 0.00010),
        ],
        "minecraft:monument": [
            ("prismarine_hull", {"minecraft:prismarine", "minecraft:prismarine_bricks"}, 0.24, 0.0005),
            ("dark_core", {"minecraft:dark_prismarine"}, 0.035, 0.0001),
            ("sea_lanterns", {"minecraft:sea_lantern"}, 0.015, 0.00008),
        ],
        "minecraft:trial_chambers": [
            ("tuff_masonry", {"minecraft:tuff_bricks", "minecraft:polished_tuff", "minecraft:chiseled_tuff", "minecraft:chiseled_tuff_bricks"}, 0.20, 0.0003),
            ("waxed_copper", {"minecraft:waxed_copper_block", "minecraft:waxed_cut_copper", "minecraft:waxed_oxidized_cut_copper", "minecraft:waxed_copper_grate", "minecraft:waxed_copper_bulb"}, 0.065, 0.00008),
        ],
        "minecraft:ancient_city": [
            ("deepslate_masonry", {"minecraft:deepslate_bricks", "minecraft:deepslate_tiles", "minecraft:cracked_deepslate_bricks", "minecraft:chiseled_deepslate"}, 0.19, 0.0015),
            ("sculk_soul_accents", {"minecraft:sculk_shrieker", "minecraft:sculk_catalyst", "minecraft:soul_lantern", "minecraft:reinforced_deepslate"}, 0.025, 0.00008),
        ],
    }

    @classmethod
    def classify(cls, blocks: Dict[str, int], scanned_cells: int) -> List[BayesianStructureHit]:
        if not (32 <= scanned_cells <= 8192):
            raise ValueError(f"scanned_cells out of bounds [32, 8192]: {scanned_cells}")

        hits: List[BayesianStructureHit] = []
        prior_odds = 0.01

        for struct_id, groups in cls.PROFILES.items():
            llr = 0.0
            matched_groups = 0
            sum_counts = 0
            sum_p1 = 0.0
            sum_p0 = 0.0

            for _, block_set, p1, p0 in groups:
                cnt = sum(max(0, blocks.get(b, 0)) for b in block_set)
                if cnt > 0:
                    matched_groups += 1
                sum_counts += cnt
                sum_p1 += p1
                sum_p0 += p0
                if cnt > 0:
                    llr += cnt * math.log(p1 / p0)

            rem = max(0, scanned_cells - sum_counts)
            llr += rem * math.log(max(1e-6, 1.0 - sum_p1) / max(1e-6, 1.0 - sum_p0))

            if llr <= 4.0 or matched_groups == 0:
                continue

            log_post_odds = math.log(prior_odds) + llr
            post_prob = 1.0 / (1.0 + math.exp(-max(-50.0, min(50.0, log_post_odds))))

            rare_count = sum(
                sum(max(0, blocks.get(b, 0)) for b in block_set)
                for _, block_set, _, p0 in groups
                if p0 < 0.001
            )
            required_groups = len(groups) if len(groups) <= 2 else len(groups) - 1
            if matched_groups >= len(groups) and rare_count >= 3 and llr >= 18.0:
                tier = ConfidenceTier.STRONG_SIGNATURE
            elif matched_groups >= required_groups and rare_count >= 2 and llr >= 11.0:
                tier = ConfidenceTier.MODERATE_SIGNATURE
            else:
                tier = ConfidenceTier.WEAK_HINT

            hits.append(BayesianStructureHit(
                structure_id=struct_id,
                llr_nats=round(llr, 4),
                posterior_prob=round(post_prob, 6),
                distinct_feature_groups=matched_groups,
                tier=tier,
            ))

        hits.sort(key=lambda h: -h.llr_nats)
        return hits


VOX_AIR = 0
VOX_SANDSTONE = 1
VOX_CARVED = 2
VOX_ORANGE_TERRA = 3
VOX_BLUE_TERRA = 4
VOX_OTHER = 5
VOX_UNLOADED = 6


@dataclass(frozen=True)
class PyramidWindowMatch:
    min_x: int
    min_z: int
    max_x: int
    max_z: int
    compatible_rotations: Tuple[str, ...]


def _build_2d_sat_from_cols(w: int, d: int, cols: List[List[int]]) -> List[List[int]]:
    sat = [[0] * (d + 1) for _ in range(w + 1)]
    for x in range(w):
        row_acc = 0
        prev_row = sat[x]
        cur_row = sat[x + 1]
        col_x = cols[x]
        for z in range(d):
            row_acc += col_x[z]
            cur_row[z + 1] = prev_row[z + 1] + row_acc
    return sat


class IntegralPyramidFootprintScanner:

    PYRAMID_SIZE = 21

    def __init__(self, grid_3d: Any, origin_x: int, origin_z: int) -> None:
        if getattr(grid_3d, "ndim", None) != 3:
            raise ValueError("grid_3d must have shape (W, D, H)")
        self.grid = grid_3d
        self.W, self.D, self.H = grid_3d.shape
        self.origin_x = origin_x
        self.origin_z = origin_z

        mid_h = self.H // 2
        if isinstance(grid_3d, PureGrid3D):
            raw = grid_3d._data
        else:
            raw = grid_3d.tolist()

        codes = (VOX_AIR, VOX_SANDSTONE, VOX_CARVED, VOX_ORANGE_TERRA, VOX_BLUE_TERRA, VOX_UNLOADED)
        col_by_code: Dict[int, List[List[int]]] = {c: [[0] * self.D for _ in range(self.W)] for c in codes}
        upper_air_cols = [[0] * self.D for _ in range(self.W)]
        masonry_cols = [[0] * self.D for _ in range(self.W)]
        masonry_set = {VOX_SANDSTONE, VOX_CARVED, VOX_ORANGE_TERRA, VOX_BLUE_TERRA}

        for x in range(self.W):
            plane = raw[x]
            for z in range(self.D):
                col = plane[z]
                m_cnt = 0
                ua_cnt = 0
                for y, v in enumerate(col):
                    if v in col_by_code:
                        col_by_code[v][x][z] += 1
                    if v in masonry_set:
                        m_cnt += 1
                    if y >= mid_h and v == VOX_AIR:
                        ua_cnt += 1
                masonry_cols[x][z] = m_cnt
                upper_air_cols[x][z] = ua_cnt

        self._sat: Dict[int, List[List[int]]] = {
            c: _build_2d_sat_from_cols(self.W, self.D, col_by_code[c]) for c in codes
        }
        self._upper_air_sat = _build_2d_sat_from_cols(self.W, self.D, upper_air_cols)
        self._masonry_sat = _build_2d_sat_from_cols(self.W, self.D, masonry_cols)

    def _rect_sum(self, code: int, x0: int, z0: int, x1_incl: int, z1_incl: int) -> int:
        s = self._sat[code]
        return s[x1_incl + 1][z1_incl + 1] - s[x0][z1_incl + 1] - s[x1_incl + 1][z0] + s[x0][z0]

    def scan_21x21_windows(self) -> List[PyramidWindowMatch]:
        size = self.PYRAMID_SIZE
        results: List[PyramidWindowMatch] = []
        for x0 in range(1, self.W - size):
            x1 = x0 + size - 1
            for z0 in range(1, self.D - size):
                z1 = z0 + size - 1

                if self._rect_sum(VOX_UNLOADED, x0 - 1, z0 - 1, x1 + 1, z1 + 1) > 0:
                    continue

                orange = self._rect_sum(VOX_ORANGE_TERRA, x0, z0, x1, z1)
                blue = self._rect_sum(VOX_BLUE_TERRA, x0, z0, x1, z1)
                carved = self._rect_sum(VOX_CARVED, x0, z0, x1, z1)
                sandstone = self._rect_sum(VOX_SANDSTONE, x0, z0, x1, z1)

                if blue < 1 or orange < 6 or carved < 4 or sandstone < 80:
                    continue

                ms = self._masonry_sat
                wall_w = ms[x0 + 1][z1 + 1] - ms[x0][z1 + 1] - ms[x0 + 1][z0] + ms[x0][z0]
                wall_e = ms[x1 + 1][z1 + 1] - ms[x1][z1 + 1] - ms[x1 + 1][z0] + ms[x1][z0]
                wall_n = ms[x1 + 1][z0 + 1] - ms[x0][z0 + 1] - ms[x1 + 1][z0] + ms[x0][z0]
                wall_s = ms[x1 + 1][z1 + 1] - ms[x0][z1 + 1] - ms[x1 + 1][z1] + ms[x0][z1]
                if min(wall_w, wall_e, wall_n, wall_s) < 30:
                    continue

                ring_ornament = (
                    (self._rect_sum(VOX_ORANGE_TERRA, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - orange)
                    + (self._rect_sum(VOX_BLUE_TERRA, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - blue)
                    + (self._rect_sum(VOX_CARVED, x0 - 1, z0 - 1, x1 + 1, z1 + 1) - carved)
                )
                if ring_ornament > 0:
                    continue
                ua = self._upper_air_sat
                inner_ua = ua[x1 + 1][z1 + 1] - ua[x0][z1 + 1] - ua[x1 + 1][z0] + ua[x0][z0]
                outer_ua = ua[x1 + 2][z1 + 2] - ua[x0 - 1][z1 + 2] - ua[x1 + 2][z0 - 1] + ua[x0 - 1][z0 - 1]
                ring_ua = outer_ua - inner_ua
                ring_cells_upper = (23 * 23 - 21 * 21) * (self.H - (self.H // 2))
                if ring_ua < int(0.75 * ring_cells_upper):
                    continue

                center_blue = self._rect_sum(VOX_BLUE_TERRA, x0 + 9, z0 + 9, x0 + 11, z0 + 11)
                if center_blue < 1:
                    continue

                north_sig = self._rect_sum(VOX_ORANGE_TERRA, x0, z0, x1, z0 + 4) + self._rect_sum(VOX_CARVED, x0, z0, x1, z0 + 4)
                south_sig = self._rect_sum(VOX_ORANGE_TERRA, x0, z1 - 4, x1, z1) + self._rect_sum(VOX_CARVED, x0, z1 - 4, x1, z1)
                west_sig = self._rect_sum(VOX_ORANGE_TERRA, x0, z0, x0 + 4, z1) + self._rect_sum(VOX_CARVED, x0, z0, x0 + 4, z1)
                east_sig = self._rect_sum(VOX_ORANGE_TERRA, x1 - 4, z0, x1, z1) + self._rect_sum(VOX_CARVED, x1 - 4, z0, x1, z1)

                side_scores = {
                    "NONE": south_sig,
                    "CLOCKWISE_90": west_sig,
                    "CLOCKWISE_180": north_sig,
                    "COUNTERCLOCKWISE_90": east_sig,
                }
                max_sig = max(side_scores.values())
                compat = tuple(rot for rot, sc in side_scores.items() if sc >= max(1, int(0.8 * max_sig)))

                results.append(PyramidWindowMatch(
                    min_x=self.origin_x + x0,
                    min_z=self.origin_z + z0,
                    max_x=self.origin_x + x1,
                    max_z=self.origin_z + z1,
                    compatible_rotations=compat,
                ))
        return results


class RobustTerrainVerdict(enum.Enum):
    CONDITIONAL_EXACT_MATCH_UNVERIFIED = "CONDITIONAL_EXACT_MATCH_UNVERIFIED"
    CONDITIONAL_CANOPY_PERTURBED_UNVERIFIED = "CONDITIONAL_CANOPY_PERTURBED_UNVERIFIED"
    REJECTED_BY_FIT = "REJECTED_BY_FIT"
    REJECTED_BY_HOLDOUT = "REJECTED_BY_HOLDOUT"
    INSUFFICIENT_INDEPENDENT_SAMPLES = "INSUFFICIENT_INDEPENDENT_SAMPLES"


@dataclass(frozen=True)
class TerrainSample16:
    chunk_x: int
    chunk_z: int
    surface_heights: Tuple[int, ...]


@dataclass(frozen=True)
class RobustTerrainCandidateResult:
    seed_bits: int
    verdict: RobustTerrainVerdict
    exact_mismatch_cells: int
    trimmed_mae: float
    negative_dip_cells: int


@dataclass(frozen=True)
class RobustTerrainReport:
    assumed_model: str
    selected_independent_chunks: int
    candidates: Tuple[RobustTerrainCandidateResult, ...]
    generator_verified: bool = False
    complete64_recovered: bool = False

    def __post_init__(self) -> None:
        if self.generator_verified or self.complete64_recovered:
            raise ValueError("Invariant violation: terrain audit never certifies generator or full64 recovery")


class MisRobustTerrainAudit:

    MIN_SEPARATION_CHUNKS = 64

    @staticmethod
    def select_maximum_independent_chunks(
        samples: Sequence[TerrainSample16],
        min_sep: int = 64,
    ) -> List[TerrainSample16]:
        ordered = sorted(samples, key=lambda s: (s.chunk_x, s.chunk_z))
        n = len(ordered)
        if n <= 1:
            return list(ordered)

        adj = [0] * n
        for i in range(n):
            xi, zi = ordered[i].chunk_x, ordered[i].chunk_z
            for j in range(i + 1, n):
                if max(abs(xi - ordered[j].chunk_x), abs(zi - ordered[j].chunk_z)) < min_sep:
                    adj[i] |= (1 << j)
                    adj[j] |= (1 << i)

        rem_mask = (1 << n) - 1
        greedy_mask = 0
        cur = rem_mask
        while cur:
            best_v = -1
            best_deg = n + 1
            m = cur
            while m:
                lsb = m & -m
                v = lsb.bit_length() - 1
                deg = bin(adj[v] & cur).count("1")
                if deg < best_deg:
                    best_deg = deg
                    best_v = v
                m ^= lsb
            greedy_mask |= (1 << best_v)
            cur &= ~((1 << best_v) | adj[best_v])

        best_mask = greedy_mask
        best_size = bin(greedy_mask).count("1")

        nodes_visited = 0
        MAX_BNB_NODES = 8192

        def bnb(chosen_mask: int, chosen_cnt: int, avail_mask: int) -> None:
            nonlocal best_mask, best_size, nodes_visited
            if nodes_visited >= MAX_BNB_NODES:
                return
            nodes_visited += 1
            avail_cnt = bin(avail_mask).count("1")
            if chosen_cnt + avail_cnt <= best_size:
                return
            if avail_mask == 0:
                if chosen_cnt > best_size:
                    best_size = chosen_cnt
                    best_mask = chosen_mask
                return

            best_u = -1
            best_deg = n + 1
            m = avail_mask
            while m:
                lsb = m & -m
                u = lsb.bit_length() - 1
                deg = bin(adj[u] & avail_mask).count("1")
                if deg < best_deg:
                    best_deg = deg
                    best_u = u
                    if deg == 0:
                        break
                m ^= lsb

            if best_deg == 0:
                bnb(chosen_mask | (1 << best_u), chosen_cnt + 1, avail_mask & ~(1 << best_u))
                return

            bnb(chosen_mask | (1 << best_u), chosen_cnt + 1, avail_mask & ~((1 << best_u) | adj[best_u]))
            bnb(chosen_mask, chosen_cnt, avail_mask & ~(1 << best_u))

        if n <= 64:
            bnb(0, 0, rem_mask)

        return [ordered[i] for i in range(n) if (best_mask >> i) & 1]

    @staticmethod
    def _audit_chunk_residuals(
        obs: Tuple[int, ...],
        pred: Tuple[int, ...],
        max_canopy_height: int = 18,
    ) -> Tuple[int, int, float, bool]:
        diffs = [o - p for o, p in zip(obs, pred)]
        exact_bad = sum(1 for d in diffs if d != 0)
        neg_dips = sum(1 for d in diffs if d < 0)
        excessive_pos = sum(1 for d in diffs if d > max_canopy_height)
        zero_matches = sum(1 for d in diffs if d == 0)

        abs_sorted = sorted(abs(d) for d in diffs)
        lower_half_mae = sum(abs_sorted[:8]) / 8.0

        canopy_ok = (neg_dips == 0) and (excessive_pos == 0) and (zero_matches >= 6) and (lower_half_mae <= 0.5)
        return exact_bad, neg_dips, lower_half_mae, canopy_ok

    @classmethod
    def compare(
        cls,
        assumed_model: str,
        observations: Sequence[TerrainSample16],
        candidate_seeds: Sequence[int],
        predictor: Callable[[int, int, int], Tuple[int, ...]],
    ) -> RobustTerrainReport:
        selected = cls.select_maximum_independent_chunks(observations, cls.MIN_SEPARATION_CHUNKS)
        if len(selected) < 3:
            return RobustTerrainReport(
                assumed_model=assumed_model,
                selected_independent_chunks=len(selected),
                candidates=tuple(
                    RobustTerrainCandidateResult(s, RobustTerrainVerdict.INSUFFICIENT_INDEPENDENT_SAMPLES, 0, 0.0, 0)
                    for s in candidate_seeds
                ),
            )

        results: List[RobustTerrainCandidateResult] = []

        for seed in candidate_seeds:
            total_exact_bad = 0
            total_neg_dips = 0
            trimmed_maes: List[float] = []
            fit_compatible = True
            holdout_compatible = True

            for idx, ch in enumerate(selected):
                pred = predictor(seed, ch.chunk_x, ch.chunk_z)
                exact_bad, neg_dips, l_mae, canopy_ok = cls._audit_chunk_residuals(ch.surface_heights, pred)
                total_exact_bad += exact_bad
                total_neg_dips += neg_dips
                trimmed_maes.append(l_mae)
                if exact_bad > 0 and not canopy_ok:
                    if idx < 2:
                        fit_compatible = False
                    else:
                        holdout_compatible = False

            avg_trimmed = round(sum(trimmed_maes) / len(trimmed_maes), 4)
            if not fit_compatible:
                verdict = RobustTerrainVerdict.REJECTED_BY_FIT
            elif not holdout_compatible:
                verdict = RobustTerrainVerdict.REJECTED_BY_HOLDOUT
            elif total_exact_bad == 0:
                verdict = RobustTerrainVerdict.CONDITIONAL_EXACT_MATCH_UNVERIFIED
            else:
                verdict = RobustTerrainVerdict.CONDITIONAL_CANOPY_PERTURBED_UNVERIFIED

            results.append(RobustTerrainCandidateResult(
                seed_bits=seed,
                verdict=verdict,
                exact_mismatch_cells=total_exact_bad,
                trimmed_mae=avg_trimmed,
                negative_dip_cells=total_neg_dips,
            ))

        return RobustTerrainReport(
            assumed_model=assumed_model,
            selected_independent_chunks=len(selected),
            candidates=tuple(results),
            generator_verified=False,
            complete64_recovered=False,
        )
