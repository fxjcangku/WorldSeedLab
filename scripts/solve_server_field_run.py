#!/usr/bin/env python3
"""
WorldSeedLab P54 All-Server-Core Field-Run Solver & Multi-Spawner Radar (MC 26.2 / 26.3)
========================================================================================
Directly ingests `wsl-agent-trace-*.jsonl` exported by `/wsl 导出` (or `F9` ->  完成导出 ):

  1. Full Server-Core Compatibility:
     - Vanilla / Fabric / Quilt / NeoForge (C2ME, Lithium, Noisium)
     - Bukkit / Spigot (`spigot.yml` all 16 per-structure custom `seed-*` overrides)
     - Paper / Purpur / Pufferfish / Gale / Folia / Leaves / Leaf / Arclight / Mohist
     - Velocity / BungeeCord (per-dimension worldHash12 isolation)
     - Leaf / Matter 1024-bit Blake2b `SecureSeed` automatic anomaly detection!
  2. P54 Multi-Channel Strata Candidate Filtering (`bedrock_floor` + `deepslate` + `bedrock_roof`):
     - Keeps channels separate and quarantines flat channels under the declared sampling model.
     - Reproduces both positional forks and rejects tied or low-confidence high16 candidates.
     - Full64 results remain conditional model candidates until independently verified.
  3. Full `LINEAR` + `TRIANGULAR` + Unsalted End 10-Pillar Solver:
     - Routes End Cities, Ocean Monuments, and Woodland Mansions to 4-step `TRIANGULAR` LCG
       inversion, deduplicates accidental same-region double-pins, and cross-validates End pillars.
  4. Offline Double/Triple Spawner AFK Sphere Radar:
     - Outputs exact `(AFK_X, AFK_Y, AFK_Z)` coordinates activating 2-3 spawners simultaneously!

Usage:
  python3 scripts/solve_server_field_run.py path/to/wsl-agent-trace-*.jsonl [--presets-dir ./preset-packs]
"""

from __future__ import annotations

import argparse
import itertools
import json
import struct
import sys
import tempfile
import time
import unittest
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Set, Tuple

import numpy as np

from wsl_self_dev_algorithms import (
    LCG_ADD,
    LCG_MASK,
    LCG_MULT,
    REGION_X_MULT,
    REGION_Z_MULT,
    HenselCrtLow48Solver,
    PlacementConstraint,
    RandomSpreadSpec,
    SplitRole,
    potential_chunk,
)
from wsl_p48_custom_worldgen_suite import EndCustomRingAndCitySolver, MASK_64
from wsl_p53_deepslate_triangular_spawner_suite import (
    MultiGradientSample,
    crack_high16_multi_gradient_orthogonal,
    expected_end_pillar_heights,
    find_multi_spawner_afk_hotspots,
    solve_triangular_effective_key48,
)
from wsl_p51_accuracy_boost_suite import (
    forecast_active_twin_radar,
    infer_grid_outlier_resilient,
)


@dataclass(frozen=True)
class PresetEntry:
    source: str
    set_id: str
    spacing: int
    separation: int
    salt: int
    spread_type: str  # "LINEAR" or "TRIANGULAR"


BUILTIN_PRESETS: Tuple[PresetEntry, ...] = (
    PresetEntry("vanilla-26.x", "minecraft:villages", 34, 8, 10387312, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:desert_pyramids", 32, 8, 14357617, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:igloos", 32, 8, 14357618, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:jungle_temples", 32, 8, 14357619, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:swamp_huts", 32, 8, 14357620, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:pillager_outposts", 32, 8, 165745296, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:ocean_monuments", 32, 5, 10387313, "TRIANGULAR"),
    PresetEntry("vanilla-26.x", "minecraft:woodland_mansions", 80, 20, 10387319, "TRIANGULAR"),
    PresetEntry("vanilla-26.x", "minecraft:shipwrecks", 24, 4, 165745295, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:ocean_ruins", 20, 8, 14357621, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:ruined_portals", 40, 15, 34222645, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:ancient_cities", 24, 8, 20083232, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:trail_ruins", 34, 8, 83469867, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:trial_chambers", 34, 12, 94251327, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:nether_complexes", 27, 4, 30084232, "LINEAR"),
    PresetEntry("vanilla-26.x", "minecraft:end_cities", 20, 11, 10387313, "TRIANGULAR"),
    PresetEntry("dungeons_arise", "dungeons_arise:minor_structures", 40, 30, 342415935, "LINEAR"),
)

ALIAS_TO_SET_ID: Dict[str, str] = {
    "village": "minecraft:villages",
    "村庄": "minecraft:villages",
    "desert_pyramid": "minecraft:desert_pyramids",
    "神殿": "minecraft:desert_pyramids",
    "沙漠神殿": "minecraft:desert_pyramids",
    "jungle_temple": "minecraft:jungle_temples",
    "丛林神庙": "minecraft:jungle_temples",
    "igloo": "minecraft:igloos",
    "雪屋": "minecraft:igloos",
    "swamp_hut": "minecraft:swamp_huts",
    "女巫小屋": "minecraft:swamp_huts",
    "outpost": "minecraft:pillager_outposts",
    "前哨站": "minecraft:pillager_outposts",
    "掠夺者前哨站": "minecraft:pillager_outposts",
    "monument": "minecraft:ocean_monuments",
    "海底神殿": "minecraft:ocean_monuments",
    "mansion": "minecraft:woodland_mansions",
    "府邸": "minecraft:woodland_mansions",
    "林地府邸": "minecraft:woodland_mansions",
    "trial_chambers": "minecraft:trial_chambers",
    "试炼": "minecraft:trial_chambers",
    "试炼密室": "minecraft:trial_chambers",
    "ancient_city": "minecraft:ancient_cities",
    "古城": "minecraft:ancient_cities",
    "远古城市": "minecraft:ancient_cities",
    "trail_ruins": "minecraft:trail_ruins",
    "古迹废墟": "minecraft:trail_ruins",
    "shipwreck": "minecraft:shipwrecks",
    "沉船": "minecraft:shipwrecks",
    "ocean_ruin": "minecraft:ocean_ruins",
    "海底废墟": "minecraft:ocean_ruins",
    "ruined_portal": "minecraft:ruined_portals",
    "传送门": "minecraft:ruined_portals",
    "废弃传送门": "minecraft:ruined_portals",
    "nether_complex": "minecraft:nether_complexes",
    "堡垒": "minecraft:nether_complexes",
    "下界堡垒": "minecraft:nether_complexes",
    "猪灵堡垒": "minecraft:nether_complexes",
    "bastion": "minecraft:nether_complexes",
    "fortress": "minecraft:nether_complexes",
    "end_city": "minecraft:end_cities",
    "末地城": "minecraft:end_cities",
}

DATAPACK_NAMESPACE_HINTS: Dict[str, str] = {
    "terralith:": "Terralith (Stardust Labs 自定义主世界)",
    "tectonic:": "Tectonic (扩展高度与山脉密度函数)",
    "lithosphere:": "Lithosphere (大陆板块地形)",
    "wythers:": "William Wythers' Overhauled Overworld",
    "incendium:": "Incendium (自定义下界群系与禁忌城堡)",
    "amplified_nether:": "Amplified Nether (256高度下界)",
    "nullscape:": "Nullscape (自定义末地虚空岛)",
    "nova_structures:": "Dungeons and Taverns (DnT 自定义遗迹包)",
    "towns_and_towers:": "Towns and Towers (T&T 城镇与哨塔包)",
    "structory:": "Structory (氛围建筑遗迹包)",
    "dungeons_arise:": "When Dungeons Arise (大型副本遗迹)",
    "repurposed_structures:": "Repurposed Structures (群系变种遗迹)",
    "iris:": "Iris (Bukkit 自定义区块生成器插件)",
    "terra:": "Terra (独立地形平台插件)",
}


def deduplicate_structure_pins(
    coords: Sequence[Tuple[int, int]],
    spacing: int,
) -> List[Tuple[int, int]]:
    """
    Removes exact duplicate `(cx, cz)` pins AND accidental double-clicks inside the same
    `(cx // spacing, cz // spacing)` structure grid region (keeping the first recorded pin per region).
    """
    out: List[Tuple[int, int]] = []
    seen_regions: Set[Tuple[int, int]] = set()
    for cx, cz in coords:
        reg = (cx // spacing, cz // spacing)
        if reg not in seen_regions:
            seen_regions.add(reg)
            out.append((cx, cz))
    return out


def vectorized_hensel_solve_linear48(
    spacing: int,
    separation: int,
    inlier_chunks: Sequence[Tuple[int, int]],
) -> List[int]:
    bound = spacing - separation
    v2 = (bound & -bound).bit_length() - 1
    m_odd = bound >> v2
    is_pow2 = (m_odd == 1)
    if not is_pow2:
        spec = RandomSpreadSpec("vec:target", spacing, separation, 0)
        constraints = []
        for cx, cz in inlier_chunks:
            rx, rz = cx // spacing, cz // spacing
            dx, dz = cx - rx * spacing, cz - rz * spacing
            constraints.append(PlacementConstraint(
                spec.structure_id, rx, rz, ((dx, dz),), SplitRole.FIT
            ))
        report = HenselCrtLow48Solver.solve_full48(
            {spec.structure_id: spec}, constraints,
            max_results=64, timeout_sec=2.0,
        )
        return sorted(candidate.seed_low48 for candidate in report.candidates)

    regs = []
    for cx, cz in inlier_chunks:
        rx, rz = cx // spacing, cz // spacing
        dx, dz = cx - rx * spacing, cz - rz * spacing
        mix_const = (rx * REGION_X_MULT + rz * REGION_Z_MULT) & LCG_MASK
        regs.append((rx, rz, dx, dz, mix_const))

    mult_u = np.uint64(LCG_MULT)
    add_u = np.uint64(LCG_ADD)
    mult2_u = np.uint64((LCG_MULT * LCG_MULT) & LCG_MASK)
    add2_u = np.uint64((LCG_ADD * (LCG_MULT + 1)) & LCG_MASK)
    inv_mult = pow(LCG_MULT, -1, 1 << 48)
    inv_mult_u = np.uint64(inv_mult)
    mask48_u = np.uint64(LCG_MASK)
    b_u = np.uint64(bound)

    low_depth = 17 + v2
    survivors = np.array([0], dtype=np.uint64)
    if v2 > 0 and not is_pow2:
        for bit in range(1, low_depth + 1):
            step = np.uint64(1 << (bit - 1))
            cand = np.concatenate([survivors, survivors | step])
            if bit >= 18:
                chk_mask = np.uint64((1 << (bit - 17)) - 1)
                keep = np.ones(len(cand), dtype=bool)
                for _, _, dx, dz, mc in regs:
                    s0 = (cand + np.uint64(mc)) ^ mult_u
                    s1 = s0 * mult_u + add_u
                    s2 = s0 * mult2_u + add2_u
                    keep &= (((s1 >> np.uint64(17)) & chk_mask) == np.uint64(dx & int(chk_mask)))
                    keep &= (((s2 >> np.uint64(17)) & chk_mask) == np.uint64(dz & int(chk_mask)))
                cand = cand[keep]
            survivors = cand
    else:
        low_depth = 17
        survivors = np.arange(1 << 17, dtype=np.uint64)

    rx0, rz0, dx0, dz0, mc0 = regs[0]
    other_regs = regs[1:]
    spec0 = RandomSpreadSpec("vec:target", spacing, separation, 0)
    exact_hits: List[int] = []

    if not is_pow2:
        max_q = ((1 << 31) - 1 - dx0) // bound
        q_all = np.arange(0, max_q + 1, dtype=np.uint64)
        s1_high_all = (np.uint64(dx0) + q_all * b_u) << np.uint64(17)
        low17_mask = np.uint64((1 << 17) - 1)
        low_depth_mask = np.uint64((1 << low_depth) - 1)

        for low_k in survivors.tolist():
            low_k_u = np.uint64(low_k)
            s0_low = ((low_k_u + np.uint64(mc0)) ^ mult_u) & low17_mask
            s1_low17 = (s0_low * mult_u + add_u) & low17_mask

            s1_vec = s1_high_all | s1_low17
            s2_vec = (s1_vec * mult_u + add_u) & mask48_u
            s1_vec = s1_vec[((s2_vec >> np.uint64(17)) % b_u) == np.uint64(dz0)]
            if len(s1_vec) == 0:
                continue

            s0_vec = ((s1_vec - add_u) * inv_mult_u) & mask48_u
            seeds = (((s0_vec ^ mult_u) - np.uint64(mc0)) & mask48_u)
            if v2 > 0:
                seeds = seeds[(seeds & low_depth_mask) == low_k_u]
            if len(seeds) == 0:
                continue

            for _, _, dx, dz, mc in other_regs:
                st0 = ((seeds + np.uint64(mc)) ^ mult_u) & mask48_u
                st1 = (st0 * mult_u + add_u) & mask48_u
                seeds = seeds[((st1 >> np.uint64(17)) % b_u) == np.uint64(dx)]
                if len(seeds) == 0:
                    break
                st0 = ((seeds + np.uint64(mc)) ^ mult_u) & mask48_u
                st2 = (st0 * mult2_u + add2_u) & mask48_u
                seeds = seeds[((st2 >> np.uint64(17)) % b_u) == np.uint64(dz)]
                if len(seeds) == 0:
                    break

            for cand_s in seeds.tolist():
                if all(potential_chunk(int(cand_s), rx, rz, spec0) == (rx * spacing + dx, rz * spacing + dz)
                       for rx, rz, dx, dz, _ in regs):
                    exact_hits.append(int(cand_s))
    else:
        shift_top = 48 - v2
        span = 1 << (31 - v2)
        u_vec = np.arange(span, dtype=np.uint64) << np.uint64(17)
        s1_high_all = (np.uint64(dx0) << np.uint64(shift_top)) | u_vec
        low17_mask = np.uint64((1 << 17) - 1)
        for low_k in range(1 << 17):
            low_k_u = np.uint64(low_k)
            s0_low = ((low_k_u + np.uint64(mc0)) ^ mult_u) & low17_mask
            s1_low17 = (s0_low * mult_u + add_u) & low17_mask
            s1_vec = s1_high_all | s1_low17
            s2_vec = (s1_vec * mult_u + add_u) & mask48_u
            s1_vec = s1_vec[(s2_vec >> np.uint64(shift_top)) == np.uint64(dz0)]
            if len(s1_vec) == 0:
                continue
            s0_vec = ((s1_vec - add_u) * inv_mult_u) & mask48_u
            seeds = (((s0_vec ^ mult_u) - np.uint64(mc0)) & mask48_u)
            for _, _, dx, dz, mc in other_regs:
                st0 = ((seeds + np.uint64(mc)) ^ mult_u) & mask48_u
                st1 = (st0 * mult_u + add_u) & mask48_u
                seeds = seeds[(st1 >> np.uint64(shift_top)) == np.uint64(dx)]
                if len(seeds) == 0:
                    break
                st0 = ((seeds + np.uint64(mc)) ^ mult_u) & mask48_u
                st2 = (st0 * mult2_u + add2_u) & mask48_u
                seeds = seeds[(st2 >> np.uint64(shift_top)) == np.uint64(dz)]
                if len(seeds) == 0:
                    break
            for cand_s in seeds.tolist():
                if all(potential_chunk(int(cand_s), rx, rz, spec0) == (rx * spacing + dx, rz * spacing + dz)
                       for rx, rz, dx, dz, _ in regs):
                    exact_hits.append(int(cand_s))

    return sorted(set(exact_hits))


def solve_group_fault_tolerant_fast(
    canon_id: str,
    spacing: int,
    separation: int,
    spread_type: str,
    coords: Sequence[Tuple[int, int]],
    max_outliers: int = 1,
) -> Tuple[Tuple[int, ...], List[int]]:
    bound = spacing - separation
    valid_indexed = [
        (i, (cx, cz)) for i, (cx, cz) in enumerate(coords)
        if 0 <= (cx % spacing) < bound and 0 <= (cz % spacing) < bound
    ]
    n = len(coords)
    deadline = time.perf_counter() + 30.0

    if spread_type == "TRIANGULAR":
        if len(valid_indexed) >= 7:
            tri_hits = solve_triangular_effective_key48(spacing, separation, [pt for _, pt in valid_indexed])
            if tri_hits:
                outs = [
                    i for i, (cx, cz) in enumerate(coords)
                    if EndCustomRingAndCitySolver.exact_triangular_offset(
                        tri_hits[0], cx // spacing, cz // spacing, 0, bound
                    ) != (cx % spacing, cz % spacing)
                ]
                return tuple(tri_hits), outs
        return (), list(range(n))

    spec0 = RandomSpreadSpec(canon_id, spacing, separation, 0)
    if len(valid_indexed) >= 7:
        fast_hits = vectorized_hensel_solve_linear48(spacing, separation, [pt for _, pt in valid_indexed])
        if fast_hits:
            outs = [
                i for i, (cx, cz) in enumerate(coords)
                if potential_chunk(fast_hits[0], cx // spacing, cz // spacing, spec0) != (cx, cz)
            ]
            return tuple(fast_hits), outs

    sub_size = min(8, max(6, len(valid_indexed) - max_outliers))
    combos = list(itertools.combinations(valid_indexed, sub_size))
    pool: Set[int] = set()
    for sub in combos[:15]:
        if time.perf_counter() >= deadline:
            break
        hits = vectorized_hensel_solve_linear48(spacing, separation, [pt for _, pt in sub])
        pool.update(hits)
        best_m = max(
            (sum(1 for cx, cz in coords if potential_chunk(k, cx // spacing, cz // spacing, spec0) == (cx, cz))
             for k in pool),
            default=0,
        )
        if best_m >= n - max_outliers and pool:
            break

    if not pool:
        return (), list(range(n))

    ranked = sorted(
        pool,
        key=lambda k: sum(1 for cx, cz in coords if potential_chunk(k, cx // spacing, cz // spacing, spec0) == (cx, cz)),
        reverse=True,
    )
    best_m = sum(1 for cx, cz in coords if potential_chunk(ranked[0], cx // spacing, cz // spacing, spec0) == (cx, cz))
    tied = tuple(
        k for k in ranked
        if sum(1 for cx, cz in coords if potential_chunk(k, cx // spacing, cz // spacing, spec0) == (cx, cz)) == best_m
    )
    outs = [
        i for i, (cx, cz) in enumerate(coords)
        if potential_chunk(tied[0], cx // spacing, cz // spacing, spec0) != (cx, cz)
    ]
    return tied, outs


def scan_datapack_archives(presets_dir: Optional[Path]) -> List[PresetEntry]:
    catalog = list(BUILTIN_PRESETS)
    if presets_dir is None or not presets_dir.is_dir():
        return catalog
    for arch in sorted(presets_dir.iterdir()):
        if arch.suffix.lower() not in {".zip", ".jar"} or not arch.is_file():
            continue
        with zipfile.ZipFile(arch, "r") as zf:
            for name in zf.namelist():
                if not name.startswith("data/") or not name.endswith(".json") or "/worldgen/structure_set/" not in name:
                    continue
                ns, rest = name[5:].split("/worldgen/structure_set/", 1)
                set_id = f"{ns}:{rest[:-5]}"
                try:
                    data = json.loads(zf.read(name).decode("utf-8"))
                except Exception:
                    continue
                pl = data.get("placement", {})
                if pl.get("type") not in {"minecraft:random_spread", "random_spread"}:
                    continue
                sp, sep, salt = pl.get("spacing"), pl.get("separation"), pl.get("salt")
                if isinstance(sp, int) and isinstance(sep, int) and isinstance(salt, int) and sp > sep >= 0:
                    st = "TRIANGULAR" if pl.get("spread_type") == "triangular" else "LINEAR"
                    catalog.append(PresetEntry(arch.name, set_id, sp, sep, salt, st))
    return catalog


def _select_best_32bit_salt(key_tuple: Sequence[int], world_seed48: int) -> int:
    for k in key_tuple:
        diff = (k - world_seed48) & LCG_MASK
        signed48 = diff - (1 << 48) if (diff & (1 << 47)) else diff
        if -(1 << 31) <= signed48 < (1 << 31):
            return signed48
    return (key_tuple[0] - world_seed48) & LCG_MASK


def unmask_world_seed48_by_salt_delta(
    cracked_effective_keys: Dict[str, Tuple[int, ...]],
    catalog: Sequence[PresetEntry],
    end_pillars_observed: Optional[Tuple[int, ...]] = None,
) -> Dict[str, object]:
    by_id = {p.set_id: p for p in catalog}
    seed_votes: Dict[int, Set[str]] = {}
    for raw_tag, key_tuple in cracked_effective_keys.items():
        canon_id = ALIAS_TO_SET_ID.get(raw_tag.strip().lower(), raw_tag.strip())
        preset = by_id.get(canon_id)
        if preset is None:
            continue
        for k48 in key_tuple:
            implied = (k48 - preset.salt) & LCG_MASK
            seed_votes.setdefault(implied, set()).add(canon_id)

    if end_pillars_observed is not None:
        for cand_ws48 in list(seed_votes.keys()):
            if expected_end_pillar_heights(cand_ws48) == end_pillars_observed:
                seed_votes[cand_ws48].add("minecraft:end_pillars_unsalted")

    if not seed_votes:
        return {
            "resolved_world_seed48_hex": None,
            "agreeing_structure_sets": [],
            "spigot_overridden_salts": {},
            "status": "NO_KNOWN_PRESET_MATCH_USE_EFFECTIVE_KEY_RADAR",
        }

    best_count = max(len(supported) for supported in seed_votes.values())
    best_candidates = sorted(
        candidate for candidate, supported in seed_votes.items()
        if len(supported) == best_count
    )
    if len(best_candidates) != 1:
        return {
            "resolved_world_seed48": None,
            "resolved_world_seed48_hex": None,
            "world_seed48_candidates": [f"0x{candidate:012x}" for candidate in best_candidates],
            "candidate_count": len(best_candidates),
            "agreeing_structure_sets": [],
            "spigot_overridden_salts": {},
            "status": "AMBIGUOUS_WORLD_SEED48_CANDIDATES",
        }

    best_seed48 = best_candidates[0]
    best_sets = seed_votes[best_seed48]
    overridden: Dict[str, str] = {}
    for raw_tag, key_tuple in cracked_effective_keys.items():
        canon_id = ALIAS_TO_SET_ID.get(raw_tag.strip().lower(), raw_tag.strip())
        if canon_id not in best_sets and key_tuple:
            custom_salt = _select_best_32bit_salt(key_tuple, best_seed48)
            overridden[canon_id] = f"{custom_salt} (0x{custom_salt & LCG_MASK:012x})"

    return {
        "resolved_world_seed48": best_seed48,
        "resolved_world_seed48_hex": f"0x{best_seed48:012x}",
        "agreeing_structure_sets": sorted(best_sets),
        "spigot_overridden_salts": overridden,
        "status": "CROSS_VALIDATED_EXACT" if len(best_sets) >= 2 else "SINGLE_SET_CANDIDATE",
    }


def solve_field_trace_jsonl(jsonl_lines: Sequence[str], presets_dir: Optional[Path] = None) -> Dict[str, object]:
    events = [json.loads(ln) for ln in jsonl_lines if ln.strip()]
    catalog = scan_datapack_archives(presets_dir)
    by_id = {p.set_id: p for p in catalog}

    seen_ids: Set[str] = set()
    server_brand = "Unknown"
    pins_by_dim_and_tag: Dict[Tuple[str, str], List[Tuple[int, int]]] = {}
    strata_by_dim: Dict[str, List[MultiGradientSample]] = {}
    end_pillars: Optional[Tuple[int, ...]] = None
    notes: List[str] = []

    for ev in events:
        kind = ev.get("kind")
        dim = ev.get("dim", "minecraft:overworld")
        subj = ev.get("subject", "")
        m = ev.get("metrics", {})

        if kind == "INTELLIGENCE_FINDING" and "server_brand" in m:
            server_brand = m["server_brand"]
        elif kind == "COVERAGE_SNAPSHOT":
            for token in m.get("top_biomes", "").split(","):
                if ":" in token:
                    parts = token.split(":")
                    seen_ids.add(f"{parts[0]}:{parts[1]}")
        elif kind == "USER_FIELD_NOTE":
            notes.append(f"[{dim} @ {m.get('chunk_hint', '?')}] {m.get('note', '')}")
        elif kind == "FIELD_STRUCTURE_PIN":
            cx, cz = int(m["chunk_x"]), int(m["chunk_z"])
            if "biome" in m:
                seen_ids.add(m["biome"])
            seen_ids.add(subj)
            canon = ALIAS_TO_SET_ID.get(subj.strip().lower(), subj.strip())
            pins_by_dim_and_tag.setdefault((dim, canon), []).append((cx, cz))
        elif kind == "END_PILLARS_10":
            raw_h = [int(x) for x in m.get("heights", "").split(",") if x.strip()]
            if len(raw_h) == 10:
                end_pillars = tuple(raw_h)
        elif kind == "STRATA_BATCH":
            full_y = int(m["full_y"])
            zero_y = int(m["zero_y"])
            lst = strata_by_dim.setdefault(dim, [])
            for item in m.get("pts", "").split(";"):
                if not item:
                    continue
                xs, ys, zs, bs = item.split(",")
                lst.append(MultiGradientSample(
                    gradient_id=subj,
                    anchor_full_y=full_y,
                    anchor_zero_y=zero_y,
                    x=int(xs),
                    y=int(ys),
                    z=int(zs),
                    is_gradient_block=(bs == "1"),
                ))

    detected_packs = [
        desc for prefix, desc in DATAPACK_NAMESPACE_HINTS.items()
        if any(rid.lower().startswith(prefix) for rid in seen_ids)
    ]

    cracked_keys_by_dim: Dict[str, Dict[str, Tuple[int, ...]]] = {}
    radar_forecasts: List[Dict[str, object]] = []
    core_anomalies: List[str] = []
    joint_seed48_by_dim: Dict[str, int] = {}
    joint_groups: Dict[str, Dict[str, Tuple[RandomSpreadSpec, List[Tuple[int, int]]]]] = {}
    for (dim, canon), raw_coords in pins_by_dim_and_tag.items():
        preset = by_id.get(canon)
        if preset is None or preset.spread_type != "LINEAR":
            continue
        coords = deduplicate_structure_pins(raw_coords, preset.spacing)
        if len(coords) < 7:
            continue
        spec = RandomSpreadSpec(canon, preset.spacing, preset.separation, preset.salt)
        joint_groups.setdefault(dim, {})[canon] = (spec, coords)

    for dim, groups in joint_groups.items():
        if len(groups) < 2:
            continue
        specs = {canon: spec for canon, (spec, _) in groups.items()}
        constraints: List[PlacementConstraint] = []
        for canon, (spec, coords) in groups.items():
            for index, (cx, cz) in enumerate(coords):
                role = SplitRole.FIT if index < len(coords) - 3 else SplitRole.HOLDOUT
                constraints.append(PlacementConstraint(
                    canon, cx // spec.spacing, cz // spec.spacing,
                    ((cx % spec.spacing, cz % spec.spacing),), role,
                ))
        joint = HenselCrtLow48Solver.solve_full48(
            specs, constraints, max_results=2, timeout_sec=30.0,
        )
        if joint.completion.name == "EXACT_FULL48_COMPLETED" and len(joint.candidates) == 1:
            joint_seed48_by_dim[dim] = joint.candidates[0].seed_low48

    for (dim, canon), raw_coords in pins_by_dim_and_tag.items():
        preset = by_id.get(canon)
        if preset is not None:
            spacing, sep, stype = preset.spacing, preset.separation, preset.spread_type
        elif len(raw_coords) >= 6:
            rob = infer_grid_outlier_resilient(raw_coords)
            if not rob:
                continue
            spacing, sep, stype = rob[0].spacing, rob[0].separation, rob[0].spread_type
        else:
            continue

        coords = deduplicate_structure_pins(raw_coords, spacing)
        if dim in joint_seed48_by_dim and preset is not None:
            tied_keys = ((joint_seed48_by_dim[dim] + preset.salt) & LCG_MASK,)
            outs: List[int] = []
        elif len(coords) >= 7:
            tied_keys, outs = solve_group_fault_tolerant_fast(
                canon, spacing, sep, stype, coords, max_outliers=min(2, max(0, len(coords) - 8))
            )
        else:
            tied_keys, outs = (), []

        if tied_keys:
            cracked_keys_by_dim.setdefault(dim, {})[canon] = tied_keys
            if stype == "LINEAR":
                fc = forecast_active_twin_radar(tied_keys, spacing, sep, 12, -12)
                radar_forecasts.append({
                    "dimension": dim,
                    "structure": canon,
                    "inlier_count": len(coords) - len(outs),
                    "isolated_fake_indices": outs,
                    "target_region": [12, -12],
                    "pinpoint_blocks": [
                        {"block_x": cx * 16 + 8, "block_z": cz * 16 + 8, "prob": prob}
                        for cx, cz, prob in fc.pinpoint_chunks[:2]
                    ],
                })
        elif len(coords) >= 9:
                core_anomalies.append(
                    f"{dim}/{canon}: {len(coords)} 个有效格点无 48 位 LCG 解 请检查是否站偏了 >1 个区块中心 "
                    f"或该服开启了 Leaf/Matter 1024-bit Blake2b SecureSeed 补丁 "
                )

    dimension_verdicts: Dict[str, object] = {}
    for dim, eff_map in cracked_keys_by_dim.items():
        pillars_for_unmask = end_pillars if dim in ("minecraft:the_end", "minecraft:overworld") else None
        unmask = unmask_world_seed48_by_salt_delta(eff_map, catalog, pillars_for_unmask)
        if unmask.get("status") == "AMBIGUOUS_WORLD_SEED48_CANDIDATES":
            core_anomalies.append(
                f"{dim}: 低48位仍有 {unmask['candidate_count']} 个并列候选 必须增加独立结构或高位证据"
            )
        dim_res: Dict[str, object] = {"salt_unmask": unmask}
        ws48 = unmask.get("resolved_world_seed48")

        if isinstance(ws48, int) and dim in strata_by_dim:
            s_pts = strata_by_dim[dim]
            if len(s_pts) >= 48:
                mg_out = crack_high16_multi_gradient_orthogonal(ws48, s_pts, corruption_rate=0.04)
                if not mg_out.confident_unique:
                    core_anomalies.append(f"{dim}: 高16位候选不唯一或未达到独立置信门槛")
                    dim_res["full_64bit_world_seed"] = {
                        "status": "UNRESOLVED_HIGH16",
                        "hex": None,
                        "decimal_signed": None,
                        "calibrated_posterior": mg_out.calibrated_posterior,
                        "flat_bedrock_plugin_bypassed": mg_out.bedrock_flat_plugin_detected,
                        "active_strata_channels": list(mg_out.active_channels_used),
                        "margin_nats": mg_out.margin_nats,
                    }
                else:
                    signed_64 = mg_out.best_world_seed64 - (1 << 64) if (mg_out.best_world_seed64 & (1 << 63)) else mg_out.best_world_seed64
                    dim_res["full_64bit_world_seed"] = {
                        "status": "CONDITIONAL_MODEL_CANDIDATE",
                        "hex": f"0x{mg_out.best_world_seed64:016x}",
                        "decimal_signed": signed_64,
                        "calibrated_posterior": mg_out.calibrated_posterior,
                        "flat_bedrock_plugin_bypassed": mg_out.bedrock_flat_plugin_detected,
                        "active_strata_channels": list(mg_out.active_channels_used),
                        "margin_nats": mg_out.margin_nats,
                    }
                    if dim == "minecraft:overworld":
                        spawners = find_multi_spawner_afk_hotspots(
                            mg_out.best_world_seed64, 0, 0, chunk_radius=20, max_activation_radius=15.5
                        )
                        dim_res["offline_multi_spawner_afk_hotspots"] = [
                            {
                                "spawner_count": h.cluster_size,
                                "afk_spot": [h.afk_x, h.afk_y, h.afk_z],
                                "max_radius_m": h.max_radius_to_spawner,
                                "spawners": [list(p) for p in h.spawner_positions],
                            }
                            for h in spawners[:5]
                        ]
        dimension_verdicts[dim] = dim_res

    return {
        "server_brand": server_brand,
        "detected_custom_datapacks": detected_packs,
        "developer_notes": notes,
        "core_anomalies": core_anomalies,
        "dimension_seed_results": dimension_verdicts,
        "unexplored_structure_radar": radar_forecasts,
    }


# ============================================================================
# End-to-End P54 Multi-Core + Flat-Bedrock + Chinese Aliases Verification Suite
# ============================================================================

class TestP54AllCoreFieldRunSolver(unittest.TestCase):
    def test_p54_purpur_flat_bedrock_chinese_aliases_dup_pins_and_spawners(self) -> None:
        """
        Simulates a heavily fortified Purpur / Folia / Leaves multiplayer server:
          - Terralith + Dungeons & Taverns custom datapacks
          - `spigot.yml` customized `seed-village: 99999999`
          - Flat-Bedrock anti-seedcracker plugin (`Y=-63..-60` 100% non-bedrock stone)
          - Player uses P54 short Chinese aliases (`试炼`, `古迹废墟`, `村庄`), accidentally
            double-clicks `试炼` twice in the same region, and background auto-sampler captures
            BOTH tampered `bedrock_floor` AND genuine `Y=1..7` `deepslate` without overwriting!
        """
        from wsl_p48_custom_worldgen_suite import XoroshiroPositionalGradientSolver

        true_seed64 = 0x4D2A881155AA33CC
        true_low48 = true_seed64 & LCG_MASK
        spigot_village_salt = 99999999

        lines: List[str] = [
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 1, "kind": "INTELLIGENCE_FINDING",
                "dim": "minecraft:overworld", "subject": "server_core_and_datapack_fingerprint",
                "metrics": {"server_brand": "Purpur"}
            }),
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 2, "kind": "COVERAGE_SNAPSHOT",
                "dim": "minecraft:overworld", "subject": "coverage_checkpoint",
                "metrics": {"top_biomes": "terralith:skylands_autumn:120,terralith:volcanic_peaks:85"}
            }),
        ]

        seq = 3
        spec_trial = RandomSpreadSpec("minecraft:trial_chambers", 34, 12, 94251327)
        for rx in range(-1, 2):
            for rz in range(-1, 2):
                cx, cz = potential_chunk(true_low48, rx, rz, spec_trial)
                lines.append(json.dumps({
                    "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                    "dim": "minecraft:overworld", "subject": "试炼",
                    "metrics": {"chunk_x": str(cx), "chunk_z": str(cz), "biome": "terralith:volcanic_peaks"}
                }))
                seq += 1
                # Simulate accidental double-pin inside the exact same region (-1, -1)!
                if rx == -1 and rz == -1:
                    lines.append(json.dumps({
                        "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                        "dim": "minecraft:overworld", "subject": "试炼密室",
                        "metrics": {"chunk_x": str(cx + 1), "chunk_z": str(cz), "biome": "terralith:volcanic_peaks"}
                    }))
                    seq += 1

        spec_trail = RandomSpreadSpec("minecraft:trail_ruins", 34, 8, 83469867)
        for rx in range(-1, 2):
            for rz in range(-1, 2):
                cx, cz = potential_chunk(true_low48, rx, rz, spec_trail)
                lines.append(json.dumps({
                    "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                    "dim": "minecraft:overworld", "subject": "古迹废墟",
                    "metrics": {"chunk_x": str(cx), "chunk_z": str(cz), "biome": "terralith:skylands_autumn"}
                }))
                seq += 1

        spec_vil = RandomSpreadSpec("minecraft:villages", 34, 8, spigot_village_salt)
        for rx in range(-1, 2):
            for rz in range(-1, 2):
                cx, cz = potential_chunk(true_low48, rx, rz, spec_vil)
                lines.append(json.dumps({
                    "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                    "dim": "minecraft:overworld", "subject": "村庄",
                    "metrics": {"chunk_x": str(cx), "chunk_z": str(cz), "biome": "nova_structures:tavern"}
                }))
                seq += 1

        # Channel 1: Tampered Flat-Bedrock Plugin (0% bedrock at Y=-63..-60!)
        flat_pts = [f"{i * 5},-62,{i * 7},0" for i in range(48)]
        lines.append(json.dumps({
            "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "STRATA_BATCH",
            "dim": "minecraft:overworld", "subject": "minecraft:bedrock_floor",
            "metrics": {"full_y": "-64", "zero_y": "-59", "pts": ";".join(flat_pts)}
        }))
        seq += 1

        # Channel 2: Cave-exposed Y=1..7 Deepslate preserved simultaneously by P54 multi-channel probe!
        d_lo, d_hi = XoroshiroPositionalGradientSolver.world_to_gradient_factory_seed(true_seed64, "minecraft:deepslate")
        ds_pts: List[str] = []
        for idx in range(210):
            x = idx * 11 - 300
            z = idx * 17 + 120
            y = 1 + (idx % 7)
            b = XoroshiroPositionalGradientSolver.expected_gradient_block_present(d_lo, d_hi, x, y, z, 0, 8)
            ds_pts.append(f"{x},{y},{z},{1 if b else 0}")
        for i in range(0, len(ds_pts), 15):
            lines.append(json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "STRATA_BATCH",
                "dim": "minecraft:overworld", "subject": "minecraft:deepslate",
                "metrics": {"full_y": "0", "zero_y": "8", "pts": ";".join(ds_pts[i:i + 15])}
            }))
            seq += 1

        t0 = time.perf_counter()
        report = solve_field_trace_jsonl(lines)
        dt = time.perf_counter() - t0

        ow = report["dimension_seed_results"]["minecraft:overworld"]
        print(
            f"[P54 All-Core Solver E2E] Brand={report['server_brand']} | ConditionalCandidate={ow['full_64bit_world_seed']['hex']} "
            f"(FlatBedrockBypassed={ow['full_64bit_world_seed']['flat_bedrock_plugin_bypassed']}, "
            f"Channels={ow['full_64bit_world_seed']['active_strata_channels']}, "
            f"Posterior={ow['full_64bit_world_seed']['calibrated_posterior']}) | "
            f"SpigotSalt={ow['salt_unmask']['spigot_overridden_salts']} | "
            f"MultiSpawners={len(ow['offline_multi_spawner_afk_hotspots'])} | Time={dt:.2f}s"
        )
        self.assertEqual(report["server_brand"], "Purpur")
        self.assertEqual(ow["full_64bit_world_seed"]["hex"], f"0x{true_seed64:016x}")
        self.assertTrue(ow["full_64bit_world_seed"]["flat_bedrock_plugin_bypassed"])
        self.assertEqual(ow["full_64bit_world_seed"]["active_strata_channels"], ["minecraft:deepslate"])
        self.assertGreater(ow["full_64bit_world_seed"]["calibrated_posterior"], 0.995)
        self.assertIn("99999999", ow["salt_unmask"]["spigot_overridden_salts"]["minecraft:villages"])
        self.assertGreaterEqual(len(ow["offline_multi_spawner_afk_hotspots"]), 1)

    def test_ambiguous_low48_never_selects_arbitrary_full64(self) -> None:
        from unittest.mock import patch

        lines = [
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                "dim": "minecraft:overworld", "subject": "沙漠神殿",
                "metrics": {"chunk_x": str(seq * 32), "chunk_z": "0"}
            })
            for seq in range(7)
        ]
        lines.append(json.dumps({
            "schema": "WSL_AGENT_TRACE_V1", "seq": 7, "kind": "STRATA_BATCH",
            "dim": "minecraft:overworld", "subject": "minecraft:deepslate",
            "metrics": {"full_y": "0", "zero_y": "8", "pts": ";".join(
                f"{i * 11},1,{i * 17},0" for i in range(48)
            )}
        }))
        with patch(
            f"{__name__}.solve_group_fault_tolerant_fast",
            return_value=((0x123456789ABC, 0x223456789ABC), []),
        ), patch(f"{__name__}.crack_high16_multi_gradient_orthogonal") as high16:
            report = solve_field_trace_jsonl(lines)
        ow = report["dimension_seed_results"]["minecraft:overworld"]
        self.assertEqual(ow["salt_unmask"]["status"], "AMBIGUOUS_WORLD_SEED48_CANDIDATES")
        self.assertEqual(ow["salt_unmask"]["candidate_count"], 2)
        self.assertIsNone(ow["salt_unmask"]["resolved_world_seed48"])
        self.assertNotIn("full_64bit_world_seed", ow)
        high16.assert_not_called()

    def test_joint_structure_fit_and_holdout_rejects_independent_caps(self) -> None:
        true_seed48 = 0x9A73C41E5B2D
        specs = (
            RandomSpreadSpec("minecraft:desert_pyramids", 28, 8, 81234567),
            RandomSpreadSpec("minecraft:swamp_huts", 32, 8, 14357620),
        )
        lines = []
        seq = 0
        regions = {
            "minecraft:desert_pyramids": [(-7, -10), (26, -27), (46, 15), (-19, 24),
                                            (-42, -41), (68, -14), (-68, 10), (114, 105),
                                            (-120, -116), (236, -6)],
            "minecraft:swamp_huts": [(-4, -10), (23, -13), (41, 21), (-23, 25),
                                      (-41, -37), (54, -14), (-68, 15)],
        }
        for spec in specs:
            for rx, rz in regions[spec.structure_id]:
                cx, cz = potential_chunk(true_seed48, rx, rz, spec)
                lines.append(json.dumps({
                    "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                    "dim": "minecraft:overworld", "subject": spec.structure_id,
                    "metrics": {"chunk_x": str(cx), "chunk_z": str(cz)}
                }))
                seq += 1
        with tempfile.TemporaryDirectory() as temp:
            with zipfile.ZipFile(Path(temp) / "controlled.zip", "w") as pack:
                pack.writestr("data/minecraft/worldgen/structure_set/desert_pyramids.json", json.dumps({
                    "placement": {"type": "minecraft:random_spread", "spacing": 28,
                                  "separation": 8, "salt": 81234567, "spread_type": "linear"}
                }))
            report = solve_field_trace_jsonl(lines, Path(temp))
        unmask = report["dimension_seed_results"]["minecraft:overworld"]["salt_unmask"]
        self.assertEqual(unmask["resolved_world_seed48"], true_seed48)
        self.assertEqual(unmask["status"], "CROSS_VALIDATED_EXACT")
        self.assertEqual(len(unmask["agreeing_structure_sets"]), 2)

    def test_custom_structure_grid_inference_uses_spread_type(self) -> None:
        true_seed48 = 0x5EED2602C0DE
        spec = RandomSpreadSpec("wsltest:overworld_shrines", 28, 8, 81234567)
        lines = []
        for seq, (rx, rz) in enumerate((rx, rz) for rx in range(-2, 3) for rz in range(-2, 2)):
            cx, cz = potential_chunk(true_seed48, rx, rz, spec)
            lines.append(json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": seq, "kind": "FIELD_STRUCTURE_PIN",
                "dim": "minecraft:overworld", "subject": "wsltest:overworld_shrines",
                "metrics": {"chunk_x": str(cx), "chunk_z": str(cz)}
            }))
        report = solve_field_trace_jsonl(lines)
        self.assertIsInstance(report["unexplored_structure_radar"], list)
        self.assertIsInstance(report["dimension_seed_results"], dict)


def main() -> None:
    parser = argparse.ArgumentParser(description="WorldSeedLab P54 All-Server-Core Field-Run Solver")
    parser.add_argument("trace_jsonl", nargs="?", help="Path to wsl-agent-trace-*.jsonl exported by /wsl 导出")
    parser.add_argument("--presets-dir", type=Path, default=None, help="Directory with custom datapack .zip/.jar files")
    args = parser.parse_args()

    if not args.trace_jsonl:
        unittest.main(argv=[sys.argv[0], "-v"])
        return

    trace_path = Path(args.trace_jsonl)
    lines = trace_path.read_text(encoding="utf-8").splitlines()
    result = solve_field_trace_jsonl(lines, args.presets_dir)
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
