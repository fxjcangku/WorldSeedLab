#!/usr/bin/env python3
"""
Generates a ready-to-use Minecraft 26.2 / 26.3 Singleplayer Custom 3-Dimension Test Datapack
(`wsl_custom_3dim_singleplayer_testpack.zip`) with custom structure salts/spacings across
Overworld, Nether, and The End for immediate Singleplayer blind seed-cracking verification.
"""

import json
import os
import zipfile
from pathlib import Path


def build_datapack(out_zip_path: Path) -> None:
    out_zip_path.parent.mkdir(parents=True, exist_ok=True)
    files = {
        "pack.mcmeta": {
            "pack": {
                "description": "WorldSeedLab P48 Singleplayer 3-Dim Custom Worldgen Testpack (MC 26.2 / 26.3)",
                "pack_format": 71,
                "supported_formats": [61, 81],
                "min_format": [61, 0],
                "max_format": [121, 0],
            }
        },
        # Custom Overworld Structure Set (modified non-vanilla spacing=28, separation=8, salt=81234567)
        "data/wsltest/worldgen/structure_set/overworld_shrines.json": {
            "structures": [{"structure": "minecraft:desert_pyramid", "weight": 1}],
            "placement": {
                "type": "minecraft:random_spread",
                "spacing": 28,
                "separation": 8,
                "salt": 81234567,
            },
        },
        # Custom Nether Structure Set (modified spacing=24, separation=6, salt=44556677)
        "data/wsltest/worldgen/structure_set/nether_sanctums.json": {
            "structures": [{"structure": "minecraft:ruined_portal_nether", "weight": 1}],
            "placement": {
                "type": "minecraft:random_spread",
                "spacing": 24,
                "separation": 6,
                "salt": 44556677,
            },
        },
        # Custom End Triangular Structure Set (spacing=20, separation=11, triangular spread, salt=10387313)
        "data/wsltest/worldgen/structure_set/end_void_spires.json": {
            "structures": [{"structure": "minecraft:end_city", "weight": 1}],
            "placement": {
                "type": "minecraft:random_spread",
                "spread_type": "triangular",
                "spacing": 20,
                "separation": 11,
                "salt": 10387313,
            },
        },
        # Preset metadata reference for optional offline cross-check
        "data/wsltest/wsl_preset_manifest.json": {
            "target_minecraft": ["26.2", "26.3"],
            "dimensions": ["minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"],
            "salts": {
                "wsltest:overworld_shrines": 81234567,
                "wsltest:nether_sanctums": 44556677,
                "wsltest:end_void_spires": 10387313,
            },
        },
    }

    with zipfile.ZipFile(out_zip_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for rel, obj in sorted(files.items()):
            zf.writestr(rel, json.dumps(obj, indent=2, ensure_ascii=False) + "\n")


if __name__ == "__main__":
    target = Path("artifacts/file_generation/ttl=63d/intermediate/wsl_p48_custom/singleplayer_datapacks/wsl_custom_3dim_singleplayer_testpack.zip")
    build_datapack(target)
    print(f"Built Singleplayer custom 3-dimension datapack: {target} ({target.stat().st_size} bytes)")
