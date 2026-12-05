#!/usr/bin/env python3
"""
WorldSeedLab P49-P50 AI-Agent Forensic Trace Analyzer & Validator (`WSL_AGENT_TRACE_V1`)
========================================================================================
Parses `wsl-agent-trace-*.jsonl` exported by `/wsl trace dump` (including `/wsl trace note`
developer field notes and `/wsl intel` generator fingerprints), verifies strict privacy
redaction (zero IP / OS path leak), and outputs structured root-cause diagnosis & next steps.
"""

from __future__ import annotations

import json
import re
import sys
import unittest
from pathlib import Path
from typing import Dict, List


IPV4_RE = re.compile(r"\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b")
HOME_PATH_RE = re.compile(r"([A-Za-z]:\\[^\s\"]+|/home/[^\s\"]+|/Users/[^\s\"]+)")


def scrub_text(raw: str) -> str:
    s = HOME_PATH_RE.sub("<REDACTED_PATH>", raw)
    s = IPV4_RE.sub("<LOOPBACK_OR_REDACTED_IP>", s)
    return s[:280]


def diagnose_trace_lines(lines: List[str]) -> Dict[str, object]:
    events = [json.loads(ln) for ln in lines if ln.strip()]
    for ev in events:
        if ev.get("schema") != "WSL_AGENT_TRACE_V1":
            raise ValueError(f"Unsupported trace schema: {ev.get('schema')}")
        raw_dump = json.dumps(ev, ensure_ascii=False)
        if IPV4_RE.search(raw_dump) or HOME_PATH_RE.search(raw_dump):
            raise ValueError("Privacy violation: unredacted IP or OS home path detected in trace!")

    anomalies = [e for e in events if e["kind"] == "ANOMALY_FLAG"]
    sp_verifies = [e for e in events if e["kind"] == "SINGLEPLAYER_BLIND_VERIFY"]
    cov_snaps = [e for e in events if e["kind"] == "COVERAGE_SNAPSHOT"]
    field_notes = [e for e in events if e["kind"] == "USER_FIELD_NOTE"]
    intel_findings = [e for e in events if e["kind"] == "INTELLIGENCE_FINDING"]

    recommendations: List[str] = []
    for a in anomalies:
        subj = a["subject"]
        if subj == "PURE_CUSTOM_NAMESPACE_BIOMES":
            recommendations.append("检测到纯自定义群系命名空间 优先启用 P48 零 JSON 6D 气候超盒对数体积压缩或 Xoroshiro 基岩梯度筛高 16 位 ")
        elif subj == "HIGH_UNLOADED_CHUNK_DROPS":
            recommendations.append("区块卸载丢包偏高 建议在单人/服务器跑图时降低飞行速度 或将每 Tick 采样预算上调至 192~256 ")

    for f in intel_findings:
        m = f.get("metrics", {})
        if m.get("family") == "PLUGIN_CUSTOM_CHUNK_GENERATOR_IRIS_TERRA":
            recommendations.append("识别到 Iris/Terra 插件自定义 ChunkGenerator 跳过原版 6D 气候表 直接走 K_T 零 Salt 有效键雷达预测全图同类建筑坐标 ")
        if m.get("verdict") == "INDEPENDENT_SUBSERVER_SEEDS" or m.get("cross_dim") == "SPLIT_SUBSERVER_ISOLATED":
            recommendations.append("侦测到跨维度独立子服种子 BungeeCord/Multiverse  已按维度分桶隔离求解 切勿跨维度混拼遗迹约束 ")

    if sp_verifies:
        last_v = sp_verifies[-1]["metrics"]
        if last_v.get("exact_hit") == "false":
            cnt = int(last_v.get("strata_samples", "0"))
            surv = int(last_v.get("surviving_sisters", "0"))
            if cnt < 48 and surv > 1:
                recommendations.append(f"基岩样本数 ({cnt}) 偏少导致剩余 {surv} 个姊妹种子未消歧 补采 1 次 `/wsl strata sample` 达到 >=64 点即可唯一收敛 ")
            elif surv == 0:
                recommendations.append("基岩梯度返回 0 存活 该自定义地形包重写了平坦基岩规则 请改走 `crackHigh16BlindWithoutJson` 气候压缩通道 ")

    return {
        "event_count": len(events),
        "coverage_checkpoints": len(cov_snaps),
        "developer_field_notes": [
            {"chunk_hint": n.get("metrics", {}).get("chunk_hint", ""), "note": n.get("metrics", {}).get("note", "")}
            for n in field_notes
        ],
        "intelligence_findings": [f.get("metrics", {}) for f in intel_findings],
        "anomalies_detected": [a["subject"] for a in anomalies],
        "singleplayer_verifies": [v["metrics"] for v in sp_verifies],
        "agent_recommendations": recommendations,
    }


class TestAgentTraceAnalyzer(unittest.TestCase):
    def test_privacy_scrub_notes_and_custom_worldgen_diagnosis(self) -> None:
        sample_lines = [
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 1, "ts": "2026-12-04T20:08:00Z",
                "kind": "SESSION_LIFECYCLE", "dim": "minecraft:overworld", "world12": "a1b2c3d4e5f6",
                "sp": True, "subject": "trace_started", "metrics": {"mc_version": "26.3"}
            }),
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 2, "ts": "2026-12-04T20:08:06Z",
                "kind": "USER_FIELD_NOTE", "dim": "minecraft:overworld", "world12": "a1b2c3d4e5f6",
                "sp": False, "subject": "developer_note",
                "metrics": {"chunk_hint": "14,-28", "note": "发现自定义浮空神殿 间距疑似28"}
            }),
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 3, "ts": "2026-12-04T20:08:09Z",
                "kind": "INTELLIGENCE_FINDING", "dim": "minecraft:the_nether", "world12": "a1b2c3d4e5f6",
                "sp": False, "subject": "cross_dimension_seed_audit",
                "metrics": {"verdict": "INDEPENDENT_SUBSERVER_SEEDS", "buckets": "overworld:0,nether:1"}
            }),
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 4, "ts": "2026-12-04T20:08:12Z",
                "kind": "ANOMALY_FLAG", "dim": "minecraft:overworld", "world12": "a1b2c3d4e5f6",
                "sp": True, "subject": "PURE_CUSTOM_NAMESPACE_BIOMES",
                "metrics": {"top_biomes": "terralith:volcanic_crater:140,tectonic:fjord:95"}
            }),
            json.dumps({
                "schema": "WSL_AGENT_TRACE_V1", "seq": 5, "ts": "2026-12-04T20:08:25Z",
                "kind": "SINGLEPLAYER_BLIND_VERIFY", "dim": "minecraft:the_nether", "world12": "a1b2c3d4e5f6",
                "sp": True, "subject": "sp_blind_verify",
                "metrics": {"strata_samples": "32", "surviving_sisters": "3", "exact_hit": "false", "verdict": "MATCHED_CONSISTENT"}
            }),
        ]
        rep = diagnose_trace_lines(sample_lines)
        self.assertEqual(rep["event_count"], 5)
        self.assertEqual(len(rep["developer_field_notes"]), 1)
        self.assertEqual(len(rep["intelligence_findings"]), 1)
        self.assertEqual(len(rep["agent_recommendations"]), 3)
        self.assertEqual(scrub_text("Path /Users/alice/mc and 127.0.0.1:28765"),
                         "Path <REDACTED_PATH> and <LOOPBACK_OR_REDACTED_IP>")


if __name__ == "__main__":
    if len(sys.argv) > 1 and Path(sys.argv[1]).is_file():
        out = diagnose_trace_lines(Path(sys.argv[1]).read_text(encoding="utf-8").splitlines())
        print(json.dumps(out, indent=2, ensure_ascii=False))
    else:
        res = unittest.TextTestRunner(verbosity=2).run(
            unittest.defaultTestLoader.loadTestsFromTestCase(TestAgentTraceAnalyzer)
        )
        if not res.wasSuccessful():
            raise SystemExit(1)
