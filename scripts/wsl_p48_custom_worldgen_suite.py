#!/usr/bin/env python3
"""
WorldSeedLab P48 Multi-Dimension Custom-Terrain Seed Cracking Suite (MC 26.2 and 26.3 Only)
"""

from __future__ import annotations

import enum
import hashlib
import math
import struct
from dataclasses import dataclass
from typing import Callable, Dict, List, Optional, Sequence, Set, Tuple

SUPPORTED_MC_VERSIONS: Tuple[str, ...] = ("26.2", "26.3")

LCG_MASK: int = (1 << 48) - 1
LCG_MULT: int = 0x5DEECE66D
LCG_ADD: int = 0xB
REGION_X_MULT: int = 341873128712
REGION_Z_MULT: int = 132897987541
MASK_64: int = (1 << 64) - 1


@dataclass(frozen=True)
class BlindGridEstimate:
    estimated_spacing: int
    estimated_separation: int
    estimated_bound: int
    confidence_score: float


@dataclass(frozen=True)
class BlindSaltRecoveryResult:
    effective_seed48: int
    resolved_world_seed48: Optional[int]
    matched_datapack_preset: Optional[str]
    inferred_salt: Optional[int]


class BlindSaltAndSpacingSolver:

    @staticmethod
    def infer_grid_spacing_and_separation(
        observed_chunks: Sequence[Tuple[int, int]],
        candidate_spacings: Sequence[int] = range(12, 65),
    ) -> List[BlindGridEstimate]:
        if len(observed_chunks) < 4:
            raise ValueError("Need >= 4 observed structures to estimate unknown grid spacing")

        scored: List[BlindGridEstimate] = []
        for s in candidate_spacings:
            cells: Set[Tuple[int, int]] = set()
            collision = False
            max_dx = 0
            max_dz = 0
            for cx, cz in observed_chunks:
                rx, dx = divmod(cx, s)
                rz, dz = divmod(cz, s)
                if (rx, rz) in cells:
                    collision = True
                    break
                cells.add((rx, rz))
                max_dx = max(max_dx, dx)
                max_dz = max(max_dz, dz)
            if collision:
                continue

            observed_max_off = max(max_dx, max_dz)
            est_bound = observed_max_off + 1
            est_sep = s - est_bound
            if est_sep < 2:
                continue
            rxs = [cx // s for cx, _ in observed_chunks]
            rzs = [cz // s for _, cz in observed_chunks]
            grid_span_cells = max(1, (max(rxs) - min(rxs) + 1) * (max(rzs) - min(rzs) + 1))
            n = len(observed_chunks)
            occupancy = min(1.0, n / float(grid_span_cells))
            gap_surprise = -2.0 * n * math.log(est_bound / float(s))
            log_score = gap_surprise + 18.0 * math.log(max(1e-6, occupancy))
            scored.append(BlindGridEstimate(
                estimated_spacing=s,
                estimated_separation=est_sep,
                estimated_bound=est_bound,
                confidence_score=round(log_score, 4),
            ))

        scored.sort(key=lambda x: -x.confidence_score)
        return scored[:5]

    @staticmethod
    def resolve_world_seed_from_effective_keys(
        effective_keys_by_structure: Dict[str, int],
        known_preset_salts: Dict[str, Dict[str, int]],
    ) -> List[BlindSaltRecoveryResult]:
        results: List[BlindSaltRecoveryResult] = []
        struct_ids = list(effective_keys_by_structure.keys())
        primary_id = struct_ids[0]
        primary_k = effective_keys_by_structure[primary_id] & LCG_MASK

        for preset_name, salt_table in known_preset_salts.items():
            if primary_id not in salt_table:
                continue
            implied_seed48 = (primary_k - salt_table[primary_id]) & LCG_MASK
            consistent = True
            for sid, k_val in effective_keys_by_structure.items():
                if sid in salt_table:
                    if ((implied_seed48 + salt_table[sid]) & LCG_MASK) != (k_val & LCG_MASK):
                        consistent = False
                        break
            if consistent:
                results.append(BlindSaltRecoveryResult(
                    effective_seed48=primary_k,
                    resolved_world_seed48=implied_seed48,
                    matched_datapack_preset=preset_name,
                    inferred_salt=salt_table[primary_id],
                ))

        if not results:
            results.append(BlindSaltRecoveryResult(
                effective_seed48=primary_k,
                resolved_world_seed48=None,
                matched_datapack_preset=None,
                inferred_salt=None,
            ))
        return results


@dataclass(frozen=True)
class BlindBiomeObservation:
    quart_x: int
    quart_y: int
    quart_z: int
    custom_biome_id: str


@dataclass(frozen=True)
class BlindClimateCrackResult:
    best_full64_seed: int
    best_f_ratio: float
    second_best_f_ratio: float
    z_score_separation: float
    confident_identification: bool


def _axis_var(pts: Sequence[Tuple[float, ...]]) -> List[float]:
    n = len(pts)
    means = [sum(p[a] for p in pts) / n for a in range(6)]
    return [sum((p[a] - means[a]) ** 2 for p in pts) / n for a in range(6)]


class BlindCustomBiomeAnovaCracker:

    @staticmethod
    def compute_climate_anova_f_ratio(
        observations: Sequence[BlindBiomeObservation],
        climate_6d_sampler: Callable[[int, int, int], Tuple[float, float, float, float, float, float]],
    ) -> float:
        groups: Dict[str, List[Tuple[float, ...]]] = {}
        all_vecs: List[Tuple[float, ...]] = []
        for obs in observations:
            vec = tuple(float(v) for v in climate_6d_sampler(obs.quart_x, obs.quart_y, obs.quart_z))
            groups.setdefault(obs.custom_biome_id, []).append(vec)
            all_vecs.append(vec)

        multi_groups = [pts for pts in groups.values() if len(pts) >= 2]
        if len(multi_groups) < 2:
            raise ValueError("Need >= 2 distinct custom biomes with >= 2 spatially separated observations each")

        global_var = [v + 1e-3 for v in _axis_var(all_vecs)]
        info_gain_nats = 0.0
        for pts in multi_groups:
            within_var = [v + 1e-3 for v in _axis_var(pts)]
            axis_gain = sum(max(0.0, math.log(global_var[a] / within_var[a])) for a in range(6))
            info_gain_nats += len(pts) * axis_gain
        return math.exp(min(40.0, info_gain_nats / max(1, len(all_vecs))))

    @staticmethod
    def crack_high16_without_json(
        low48: int,
        observations: Sequence[BlindBiomeObservation],
        climate_router_factory: Callable[[int], Callable[[int, int, int], Tuple[float, float, float, float, float, float]]],
        candidate_high16_range: Sequence[int] = range(1 << 16),
    ) -> BlindClimateCrackResult:
        low_masked = low48 & LCG_MASK
        scores: List[Tuple[float, int]] = []
        for h16 in candidate_high16_range:
            full64 = ((h16 & 0xFFFF) << 48) | low_masked
            sampler = climate_router_factory(full64)
            f_val = BlindCustomBiomeAnovaCracker.compute_climate_anova_f_ratio(observations, sampler)
            scores.append((f_val, full64))

        scores.sort(key=lambda x: -x[0])
        best_f, best_seed = scores[0]
        second_f = scores[1][0] if len(scores) > 1 else 1.0
        bg_vals = [s[0] for s in scores[1:]] if len(scores) > 2 else [1.0]
        mean_bg = sum(bg_vals) / len(bg_vals)
        var_bg = sum((v - mean_bg) ** 2 for v in bg_vals) / len(bg_vals)
        std_bg = max(1e-6, math.sqrt(var_bg))
        z_sep = (best_f - mean_bg) / std_bg

        return BlindClimateCrackResult(
            best_full64_seed=best_seed,
            best_f_ratio=round(best_f, 4),
            second_best_f_ratio=round(second_f, 4),
            z_score_separation=round(z_sep, 2),
            confident_identification=(z_sep >= 6.0 and best_f >= 1.8 * second_f),
        )


def _rotl64(x: int, k: int) -> int:
    return ((x << k) | (x >> (64 - k))) & MASK_64


def _stafford_mix13(z: int) -> int:
    z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9 & MASK_64
    z = (z ^ (z >> 27)) * 0x94D049BB133111EB & MASK_64
    return (z ^ (z >> 31)) & MASK_64


def _minecraft_get_seed_code(x: int, y: int, z: int) -> int:
    xi = struct.unpack("<i", struct.pack("<I", (x * 3129871) & 0xFFFFFFFF))[0]
    l_val = xi ^ (z * 116129781) ^ y
    l64 = struct.unpack("<q", struct.pack("<Q", l_val & MASK_64))[0]
    prod = (l64 * l64 * 42317861 + l64 * 11) & MASK_64
    prod_signed = struct.unpack("<q", struct.pack("<Q", prod))[0]
    return (prod_signed >> 16) & MASK_64


class XoroshiroPositionalGradientSolver:

    SILVER_RATIO_64 = 0x6A09E667F3BCC909
    GOLDEN_RATIO_64 = 0x9E3779B97F4A7C15

    _MD5_CACHE: Dict[str, Tuple[int, int]] = {}

    @classmethod
    def _md5_lo_hi(cls, resource_id: str) -> Tuple[int, int]:
        if resource_id not in cls._MD5_CACHE:
            digest = hashlib.md5(resource_id.encode("utf-8")).digest()
            lo, hi = struct.unpack(">QQ", digest)
            cls._MD5_CACHE[resource_id] = (lo, hi)
        return cls._MD5_CACHE[resource_id]

    @staticmethod
    def _fork_positional_pair(seed_lo: int, seed_hi: int) -> Tuple[int, int]:
        lo, hi = seed_lo & MASK_64, seed_hi & MASK_64
        if (lo | hi) == 0:
            lo, hi = 0x9E3779B97F4A7C15, 0x6A09E667F3BCC909
        first = (_rotl64((lo + hi) & MASK_64, 17) + lo) & MASK_64
        mixed = hi ^ lo
        next_lo = (_rotl64(lo, 49) ^ mixed ^ ((mixed << 21) & MASK_64)) & MASK_64
        next_hi = _rotl64(mixed, 28)
        second = (_rotl64((next_lo + next_hi) & MASK_64, 17) + next_lo) & MASK_64
        return first, second

    @classmethod
    def world_to_gradient_factory_seed(cls, world_seed64: int, gradient_id: str) -> Tuple[int, int]:
        ws = world_seed64 & MASK_64
        unmixed_lo = ws ^ cls.SILVER_RATIO_64
        unmixed_hi = (unmixed_lo + cls.GOLDEN_RATIO_64) & MASK_64
        root_lo, root_hi = cls._fork_positional_pair(
            _stafford_mix13(unmixed_lo), _stafford_mix13(unmixed_hi),
        )
        md5_lo, md5_hi = cls._md5_lo_hi(gradient_id)
        return cls._fork_positional_pair(root_lo ^ md5_lo, root_hi ^ md5_hi)

    @staticmethod
    def positional_next_float(factory_lo: int, factory_hi: int, x: int, y: int, z: int) -> float:
        pos_hash = _minecraft_get_seed_code(x, y, z)
        s0 = (pos_hash ^ factory_lo) & MASK_64
        s1 = factory_hi & MASK_64
        if (s0 | s1) == 0:
            s0 = 0x9E3779B97F4A7C15
            s1 = 0x6A09E667F3BCC909
        raw64 = (_rotl64((s0 + s1) & MASK_64, 17) + s0) & MASK_64
        return (raw64 >> 40) / float(1 << 24)

    @classmethod
    def expected_gradient_block_present(
        cls,
        factory_lo: int,
        factory_hi: int,
        x: int,
        y: int,
        z: int,
        anchor_full_y: int,
        anchor_zero_y: int,
    ) -> bool:
        if anchor_full_y < anchor_zero_y:
            if y <= anchor_full_y:
                return True
            if y >= anchor_zero_y:
                return False
            prob = (anchor_zero_y - y) / float(anchor_zero_y - anchor_full_y)
        else:
            if y >= anchor_full_y:
                return True
            if y <= anchor_zero_y:
                return False
            prob = (y - anchor_zero_y) / float(anchor_full_y - anchor_zero_y)
        return cls.positional_next_float(factory_lo, factory_hi, x, y, z) < prob

    @dataclass(frozen=True)
    class StrataObservation:
        x: int
        y: int
        z: int
        is_gradient_block: bool
        is_holdout: bool = False

    class GradientVerdict(enum.Enum):
        MATCHED_CONSISTENT = "MATCHED_CONSISTENT"
        CUSTOM_FLAT_OR_MODIFIED_STRATA = "CUSTOM_FLAT_OR_MODIFIED_STRATA"

    @classmethod
    def filter_high16_by_strata(
        cls,
        low48: int,
        gradient_id: str,
        anchor_full_y: int,
        anchor_zero_y: int,
        observations: Sequence["XoroshiroPositionalGradientSolver.StrataObservation"],
        candidate_high16: Sequence[int] = range(1 << 16),
    ) -> Tuple["XoroshiroPositionalGradientSolver.GradientVerdict", List[int]]:
        fit_obs = [o for o in observations if not o.is_holdout]
        hold_obs = [o for o in observations if o.is_holdout]
        low_masked = low48 & LCG_MASK
        survivors: List[int] = []

        for h16 in candidate_high16:
            ws = ((h16 & 0xFFFF) << 48) | low_masked
            flo, fhi = cls.world_to_gradient_factory_seed(ws, gradient_id)
            if not all(
                cls.expected_gradient_block_present(flo, fhi, o.x, o.y, o.z, anchor_full_y, anchor_zero_y)
                == o.is_gradient_block
                for o in fit_obs
            ):
                continue
            if hold_obs and not all(
                cls.expected_gradient_block_present(flo, fhi, o.x, o.y, o.z, anchor_full_y, anchor_zero_y)
                == o.is_gradient_block
                for o in hold_obs
            ):
                continue
            survivors.append(ws)

        verdict = (
            cls.GradientVerdict.MATCHED_CONSISTENT
            if survivors
            else cls.GradientVerdict.CUSTOM_FLAT_OR_MODIFIED_STRATA
        )
        return verdict, survivors


class EndCustomRingAndCitySolver:

    END_CITY_SALT = 10387313
    END_CITY_SPACING = 20
    END_CITY_SEPARATION = 11
    END_CITY_BOUND = 9

    @staticmethod
    def exact_triangular_offset(seed48: int, rx: int, rz: int, salt: int = 10387313, bound: int = 9) -> Tuple[int, int]:
        mix = ((seed48 & LCG_MASK) + rx * REGION_X_MULT + rz * REGION_Z_MULT + salt) & LCG_MASK
        state = (mix ^ LCG_MULT) & LCG_MASK

        def draw() -> int:
            nonlocal state
            while True:
                state = (state * LCG_MULT + LCG_ADD) & LCG_MASK
                bits = state >> 17
                val = bits % bound
                if bits - val + (bound - 1) < (1 << 31):
                    return val

        dx = (draw() + draw()) // 2
        dz = (draw() + draw()) // 2
        return dx, dz
