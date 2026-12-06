#!/usr/bin/env python3
"""
WorldSeedLab P47 Next-Gen Clean-Room Seed Recovery Engine (Minecraft 26.2 and 26.3 Only)
"""

from __future__ import annotations

import enum
import hashlib
import math
import struct
import time
from dataclasses import dataclass
from typing import Callable, Dict, List, Optional, Sequence, Set, Tuple

SUPPORTED_MC_VERSIONS: Tuple[str, ...] = ("26.2", "26.3")

LCG_MASK: int = (1 << 48) - 1
LCG_MULT: int = 0x5DEECE66D
LCG_ADD: int = 0xB

LCG_INV_MULT: int = pow(LCG_MULT, -1, 1 << 48)
LCG_INV_ADD: int = (-LCG_ADD * LCG_INV_MULT) & LCG_MASK
LCG_INV2_MULT: int = (LCG_INV_MULT * LCG_INV_MULT) & LCG_MASK
LCG_INV2_ADD: int = ((LCG_INV_MULT + 1) * LCG_INV_ADD) & LCG_MASK


def _gauss_reduce_2d(v1: Tuple[int, int], v2: Tuple[int, int]) -> Tuple[Tuple[int, int], Tuple[int, int]]:
    while True:
        n1 = v1[0] * v1[0] + v1[1] * v1[1]
        n2 = v2[0] * v2[0] + v2[1] * v2[1]
        if n2 < n1:
            v1, v2 = v2, v1
            n1, n2 = n2, n1
        dot = v1[0] * v2[0] + v1[1] * v2[1]
        q = round(dot / n1)
        if q == 0:
            return v1, v2
        v2 = (v2[0] - q * v1[0], v2[1] - q * v1[1])


_AINV_32: int = LCG_INV_MULT & 0xFFFFFFFF
_B1, _B2 = _gauss_reduce_2d((1, _AINV_32), (0, 1 << 32))
_DET_B: int = _B1[0] * _B2[1] - _B1[1] * _B2[0]


class NextLongLatticeReverser:

    @staticmethod
    def reverse_structure_seed(structure_seed48: int) -> Tuple[List[int], int]:
        s48 = structure_seed48 & LCG_MASK
        low32_u = s48 & 0xFFFFFFFF
        b_signed = low32_u - (1 << 32) if (low32_u & 0x80000000) else low32_u
        a_low16 = (((s48 >> 32) + (1 if b_signed < 0 else 0)) & 0xFFFF)

        s2_base = (low32_u << 16) & LCG_MASK
        s1_base32 = ((s2_base - LCG_ADD) * LCG_INV_MULT) & 0xFFFFFFFF
        y_min = ((a_low16 << 16) - s1_base32) & 0xFFFFFFFF
        y_max = y_min + 0xFFFF

        intervals = [(y_min, min(y_max, 0xFFFFFFFF))]
        if y_max >= (1 << 32):
            intervals.append((0, y_max & 0xFFFFFFFF))

        results: List[int] = []
        checked = 0
        for lo_y, hi_y in intervals:
            us: List[float] = []
            vs: List[float] = []
            for cx in (0, 65535):
                for cy in (lo_y, hi_y):
                    us.append((cx * _B2[1] - cy * _B2[0]) / _DET_B)
                    vs.append((-cx * _B1[1] + cy * _B1[0]) / _DET_B)
            u_lo, u_hi = math.floor(min(us)), math.ceil(max(us))
            v_lo, v_hi = math.floor(min(vs)), math.ceil(max(vs))

            for u in range(u_lo, u_hi + 1):
                for v in range(v_lo, v_hi + 1):
                    checked += 1
                    x = u * _B1[0] + v * _B2[0]
                    y = u * _B1[1] + v * _B2[1]
                    if 0 <= x <= 65535 and lo_y <= y <= hi_y:
                        s2 = ((low32_u << 16) | x) & LCG_MASK
                        s1 = ((s2 - LCG_ADD) * LCG_INV_MULT) & LCG_MASK
                        a_u32 = (s1 >> 16) & 0xFFFFFFFF
                        a_signed = a_u32 - (1 << 32) if (a_u32 & 0x80000000) else a_u32
                        world_seed64 = ((a_signed << 32) + b_signed) & ((1 << 64) - 1)
                        if (world_seed64 & LCG_MASK) == s48 and world_seed64 not in results:
                            results.append(world_seed64)

        results.sort()
        return results, checked


def generate_end_pillars(pillar_seed16: int) -> Tuple[int, ...]:
    state = (pillar_seed16 ^ LCG_MULT) & LCG_MASK
    arr = list(range(10))
    for i in range(10, 1, -1):
        if (i & (i - 1)) == 0:
            state = (state * LCG_MULT + LCG_ADD) & LCG_MASK
            j = (i * (state >> 17)) >> 31
        else:
            while True:
                state = (state * LCG_MULT + LCG_ADD) & LCG_MASK
                bits = state >> 17
                j = bits % i
                if bits - j + (i - 1) < (1 << 31):
                    break
        arr[i - 1], arr[j] = arr[j], arr[i - 1]
    return tuple(76 + idx * 3 for idx in arr)


def world_seed_to_pillar_seed(world_seed_or_low48: int) -> int:
    s0 = ((world_seed_or_low48 & LCG_MASK) ^ LCG_MULT) & LCG_MASK
    s1 = (s0 * LCG_MULT + LCG_ADD) & LCG_MASK
    s2 = (s1 * LCG_MULT + LCG_ADD) & LCG_MASK
    a_u32 = (s1 >> 16) & 0xFFFFFFFF
    b_u32 = (s2 >> 16) & 0xFFFFFFFF
    b_signed = b_u32 - (1 << 32) if (b_u32 & 0x80000000) else b_u32
    next_long = ((a_u32 << 32) + b_signed) & ((1 << 64) - 1)
    return next_long & 0xFFFF


@dataclass(frozen=True)
class UnifiedPillarStructureReport:
    matching_pillar_seeds: int
    hensel_low20_prefixes: int
    overlap_filtered_pairs: int
    total_lcg_evaluations: int
    elapsed_ms: float
    verified_low48_seeds: Tuple[int, ...]


class UnifiedHenselPillarSolver:

    @staticmethod
    def recover_pillar_seeds(observed_heights: Tuple[int, ...]) -> List[int]:
        if len(observed_heights) != 10:
            raise ValueError("Expected 10 End Pillar heights")
        return [ps for ps in range(1 << 16) if generate_end_pillars(ps) == observed_heights]

    @staticmethod
    def solve_fused_low48(
        observed_pillars: Tuple[int, ...],
        hensel_low20_prefixes: Sequence[int],
        exact_structure_verifier: Callable[[int], bool],
    ) -> UnifiedPillarStructureReport:
        t0 = time.perf_counter()
        pillar_seeds = UnifiedHenselPillarSolver.recover_pillar_seeds(observed_pillars)
        mult2 = (LCG_MULT * LCG_MULT) & LCG_MASK
        add2 = ((LCG_MULT + 1) * LCG_ADD) & LCG_MASK
        low20_mask = (1 << 20) - 1

        valid_s2_low32: List[int] = []
        for low20 in hensel_low20_prefixes:
            s0_low20 = (low20 ^ LCG_MULT) & low20_mask
            s2_low20 = (mult2 * s0_low20 + add2) & low20_mask
            s2_overlap4 = (s2_low20 >> 16) & 0xF
            for ps in pillar_seeds:
                if (ps & 0xF) == s2_overlap4:
                    s2_low32 = (ps << 16) | (s2_low20 & 0xFFFF)
                    valid_s2_low32.append(s2_low32)

        verified: Set[int] = set()
        evals = 0
        inv2_mult = LCG_INV2_MULT
        inv2_add = LCG_INV2_ADD
        mask = LCG_MASK
        mult = LCG_MULT
        for s2_low32 in valid_s2_low32:
            evals += 65536
            for h16 in range(65536):
                s2 = (h16 << 32) | s2_low32
                s0 = (s2 * inv2_mult + inv2_add) & mask
                cand = s0 ^ mult
                if exact_structure_verifier(cand):
                    verified.add(cand)

        elapsed = (time.perf_counter() - t0) * 1000.0
        return UnifiedPillarStructureReport(
            matching_pillar_seeds=len(pillar_seeds),
            hensel_low20_prefixes=len(hensel_low20_prefixes),
            overlap_filtered_pairs=len(valid_s2_low32),
            total_lcg_evaluations=evals,
            elapsed_ms=round(elapsed, 3),
            verified_low48_seeds=tuple(sorted(verified)),
        )


class Flat6DBiomeRTree:

    def __init__(self, boxes: Sequence[Tuple[str, Tuple[Tuple[int, int], ...], int]], branch_factor: int = 6) -> None:
        if not boxes:
            raise ValueError("Empty climate parameter list")
        self.bf = branch_factor
        sorted_leaves = sorted(boxes, key=lambda item: tuple((lo + hi) // 2 for (lo, hi) in item[1]))
        self.leaf_biomes: List[str] = [b[0] for b in sorted_leaves]
        n_leaves = len(sorted_leaves)

        self.leaf_lo: List[Tuple[int, ...]] = [tuple(int(ax[0]) for ax in b[1]) for b in sorted_leaves]
        self.leaf_hi: List[Tuple[int, ...]] = [tuple(int(ax[1]) for ax in b[1]) for b in sorted_leaves]
        self.leaf_off2: List[int] = [int(b[2]) for b in sorted_leaves]

        self.group_ranges: List[Tuple[int, int]] = []
        self.group_lo: List[Tuple[int, ...]] = []
        self.group_hi: List[Tuple[int, ...]] = []
        self.group_off2: List[int] = []
        for start in range(0, n_leaves, branch_factor):
            end = min(n_leaves, start + branch_factor)
            self.group_ranges.append((start, end))
            self.group_lo.append(tuple(min(self.leaf_lo[i][a] for i in range(start, end)) for a in range(6)))
            self.group_hi.append(tuple(max(self.leaf_hi[i][a] for i in range(start, end)) for a in range(6)))
            self.group_off2.append(min(self.leaf_off2[start:end]))

        self.biome_envelope: Dict[str, Tuple[List[int], List[int]]] = {}
        for idx, b_id in enumerate(self.leaf_biomes):
            if b_id not in self.biome_envelope:
                self.biome_envelope[b_id] = (list(self.leaf_lo[idx]), list(self.leaf_hi[idx]))
            else:
                cur_lo, cur_hi = self.biome_envelope[b_id]
                for a in range(6):
                    if self.leaf_lo[idx][a] < cur_lo[a]:
                        cur_lo[a] = self.leaf_lo[idx][a]
                    if self.leaf_hi[idx][a] > cur_hi[a]:
                        cur_hi[a] = self.leaf_hi[idx][a]

    def _leaf_dist_sq(self, pt: Tuple[int, int, int, int, int, int], idx: int) -> int:
        d2 = self.leaf_off2[idx]
        lo = self.leaf_lo[idx]
        hi = self.leaf_hi[idx]
        for a in range(6):
            v = pt[a]
            if v < lo[a]:
                diff = lo[a] - v
                d2 += diff * diff
            elif v > hi[a]:
                diff = v - hi[a]
                d2 += diff * diff
        return d2

    def _group_dist_sq(self, pt: Tuple[int, int, int, int, int, int], g_idx: int) -> int:
        d2 = self.group_off2[g_idx]
        lo = self.group_lo[g_idx]
        hi = self.group_hi[g_idx]
        for a in range(6):
            v = pt[a]
            if v < lo[a]:
                diff = lo[a] - v
                d2 += diff * diff
            elif v > hi[a]:
                diff = v - hi[a]
                d2 += diff * diff
        return d2

    def lookup_with_hint(self, pt: Tuple[int, int, int, int, int, int], last_leaf: int = 0) -> Tuple[str, int, int]:
        best_idx = max(0, min(len(self.leaf_biomes) - 1, last_leaf))
        best_d2 = self._leaf_dist_sq(pt, best_idx)
        evals = 1
        if best_d2 == 0:
            return self.leaf_biomes[best_idx], best_idx, evals

        for g_idx, (start, end) in enumerate(self.group_ranges):
            evals += 1
            if self._group_dist_sq(pt, g_idx) >= best_d2:
                continue
            for l_idx in range(start, end):
                if l_idx == best_idx:
                    continue
                evals += 1
                d2 = self._leaf_dist_sq(pt, l_idx)
                if d2 < best_d2:
                    best_d2 = d2
                    best_idx = l_idx
                    if best_d2 == 0:
                        return self.leaf_biomes[best_idx], best_idx, evals
        return self.leaf_biomes[best_idx], best_idx, evals

    def check_lazy_single_axis_octave_gate(
        self,
        target_biome: str,
        axis_idx: int,
        coarse_octave_val: int,
        tail_bound_quantized: int,
        voronoi_margin: int = 1800,
    ) -> bool:
        env = self.biome_envelope.get(target_biome)
        if env is None:
            return False
        lo = env[0][axis_idx] - tail_bound_quantized - voronoi_margin
        hi = env[1][axis_idx] + tail_bound_quantized + voronoi_margin
        return lo <= coarse_octave_val <= hi


def minecraft_obfuscate_seed_sha256(world_seed64: int) -> int:
    le_bytes = struct.pack("<q", struct.unpack("<q", struct.pack("<Q", world_seed64 & ((1 << 64) - 1)))[0])
    digest = hashlib.sha256(le_bytes).digest()
    return struct.unpack(">Q", digest[:8])[0]


class EscalationPathUsed(enum.Enum):
    TIER1_RANDOM_NEXT_LONG_O1 = "TIER1_RANDOM_NEXT_LONG_O1"
    TIER2_SHA256_BIOME_ZOOM_SEED = "TIER2_SHA256_BIOME_ZOOM_SEED"
    TIER4_SPOOF_RESISTANT_BIOME_FALLBACK = "TIER4_SPOOF_RESISTANT_BIOME_FALLBACK"


@dataclass(frozen=True)
class EscalationResult:
    path_used: EscalationPathUsed
    hashed_seed_spoof_detected: bool
    biome_evaluations: int
    sha256_evaluations: int
    lattice_points_checked: int
    elapsed_ms: float
    matched_world_seeds: Tuple[int, ...]


class MultiPathHigh16Escalator:

    @staticmethod
    def escalate_low48_to_full64(
        verified_low48: Sequence[int],
        client_hashed_seed: Optional[int],
        fit_verifier: Callable[[int], bool],
        holdout_verifier: Callable[[int], bool],
    ) -> EscalationResult:
        t0 = time.perf_counter()
        biome_evals = 0
        sha_evals = 0
        lattice_pts = 0

        tier1_hits: List[int] = []
        for s48 in verified_low48:
            cands, pts = NextLongLatticeReverser.reverse_structure_seed(s48)
            lattice_pts += pts
            for ws in cands:
                if client_hashed_seed is not None:
                    sha_evals += 1
                    if minecraft_obfuscate_seed_sha256(ws) == client_hashed_seed:
                        biome_evals += 1
                        if fit_verifier(ws) and holdout_verifier(ws):
                            tier1_hits.append(ws)
                            continue
                biome_evals += 1
                if fit_verifier(ws) and holdout_verifier(ws):
                    tier1_hits.append(ws)

        if tier1_hits:
            spoofed = (
                client_hashed_seed is not None
                and any(minecraft_obfuscate_seed_sha256(ws) != client_hashed_seed for ws in tier1_hits)
            )
            return EscalationResult(
                path_used=EscalationPathUsed.TIER1_RANDOM_NEXT_LONG_O1,
                hashed_seed_spoof_detected=spoofed,
                biome_evaluations=biome_evals,
                sha256_evaluations=sha_evals,
                lattice_points_checked=lattice_pts,
                elapsed_ms=round((time.perf_counter() - t0) * 1000.0, 3),
                matched_world_seeds=tuple(sorted(set(tier1_hits))),
            )

        spoof_detected = False
        if client_hashed_seed is not None:
            tier2_hits: List[int] = []
            for s48 in verified_low48:
                low_masked = s48 & LCG_MASK
                for h16 in range(1 << 16):
                    ws = (h16 << 48) | low_masked
                    sha_evals += 1
                    if minecraft_obfuscate_seed_sha256(ws) == client_hashed_seed:
                        biome_evals += 1
                        if fit_verifier(ws) and holdout_verifier(ws):
                            tier2_hits.append(ws)
            if tier2_hits:
                return EscalationResult(
                    path_used=EscalationPathUsed.TIER2_SHA256_BIOME_ZOOM_SEED,
                    hashed_seed_spoof_detected=False,
                    biome_evaluations=biome_evals,
                    sha256_evaluations=sha_evals,
                    lattice_points_checked=lattice_pts,
                    elapsed_ms=round((time.perf_counter() - t0) * 1000.0, 3),
                    matched_world_seeds=tuple(sorted(set(tier2_hits))),
                )
            spoof_detected = True

        tier4_hits: List[int] = []
        for s48 in verified_low48:
            low_masked = s48 & LCG_MASK
            for h16 in range(1 << 16):
                ws = (h16 << 48) | low_masked
                biome_evals += 1
                if fit_verifier(ws) and holdout_verifier(ws):
                    tier4_hits.append(ws)

        return EscalationResult(
            path_used=EscalationPathUsed.TIER4_SPOOF_RESISTANT_BIOME_FALLBACK,
            hashed_seed_spoof_detected=spoof_detected,
            biome_evaluations=biome_evals,
            sha256_evaluations=sha_evals,
            lattice_points_checked=lattice_pts,
            elapsed_ms=round((time.perf_counter() - t0) * 1000.0, 3),
            matched_world_seeds=tuple(sorted(set(tier4_hits))),
        )
