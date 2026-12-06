# WorldSeedLab P50：AI 智体交互取证黑匣子与高设防自定义服情报挖掘引擎（仅支持 MC 26.2 / 26.3）

> **核心定位**：严格遵循 `开发习惯.md` 与 `AGENTS.md` 红线（**仅支持 Minecraft Java `26.2` / `26.3`**，放弃 `26.1.2`；纯客户端只读、零服务端权限、零 `yiyiaddon` 耦合、零外网回传）。不仅解决“如何把游戏内现场观测与手动备注导出成 AI 智体秒懂的结构化日志”，更突破了**当服务器开启未知私有结构 Salt、平坦基岩反破解插件、跨服 BungeeCord/Velocity 独立维度种子或 Iris/Terra 插件地形时，依然能挖掘出高价值实战情报**的算法天花板。

---

## 一、交互式 AI 智体取证日志系统（`AgentForensicRecorder` · `WSL_AGENT_TRACE_V1`）

### 1. 游戏内与网页双端随手录入 + 一键导出喂给智体
- **游戏内命令行闭环（`WorldSeedLabClient.java`）**：
  1. `/wsl trace on`：启动 512 条有界环形缓冲黑匣子（自动脱敏服务器 IP、系统用户名路径与 `identity.key`，世界指纹截断为 12 位不可逆哈希）。
  2. `/wsl trace note <任意现场备注>`：例如 `/wsl trace note 出生点东侧 x=480 发现未知紫水晶祭坛，疑似自定义建筑`，自动绑定当前维度与粗粒度区块坐标 `(chunkX, chunkZ)` 写入 `USER_FIELD_NOTE` 事件（若尚未开启录制会自动唤醒录制）。
  3. `/wsl intel`：现场对当前维度执行自定义生成器指纹画像，并将 `INTELLIGENCE_FINDING` 自动写入黑匣子。
  4. `/wsl trace snapshot`：打点当前已接受区块、宏区域、Quart 样本、飞行过快卸载丢包数（`unloaded_drops`）、磁盘背压与前 5 大自定义群系占比，并自动触发退化诊断告警（`HIGH_UNLOADED_CHUNK_DROPS` / `PURE_CUSTOM_NAMESPACE_BIOMES`）。
  5. `/wsl trace dump`：在 `config/worldseedlab/agent-traces/` 一键生成成对产物：
     - `wsl-agent-trace-<UTC时间戳>.jsonl`（供 `scripts/analyze_agent_trace.py` 或智体脚本精准解析）；
     - `wsl-agent-brief-<UTC时间戳>.md`（预排版为 Token 极度紧凑的 Markdown 简报，可直接拖进对话框发给 AI 智体定位算法卡点）。
- **液态玻璃网页工作台（`worldseedlab-live-workbench.html` -> `智体日志与情报雷达` 页签）**：
  - 内置现场备注输入框、快捷异常标签、一键快照打点、`.md` / `.jsonl` 本地文件直出下载与一键复制完整智体简报。

---

## 二、高设防自定义服务器四大高价值情报突破（`ServerWorldgenIntelligenceEngine`）

即便目标服务器魔改了全部三个维度、隐藏了自定义结构 `salt`、开启了 Paper `biomeZoomSeed` 伪造甚至改平了基岩，P50 依然能稳定提取四类核心情报：

### 突破 1：零 Salt 知识有效键全图未探索建筑精准雷达（Zero-Salt Effective-Key Radar）
- **数学不变量**：Minecraft（含自定义数据包 `RandomSpreadStructurePlacement`）在计算区域 `(rx, rz)` 的建筑生成区块时，内部种子满足：
  $$S_{\text{region}} = \bigl(\underbrace{(\text{worldSeed}_{48} + \text{secretSalt}) \bmod 2^{48}}_{K_T\text{（48 位有效结构键）}} + 341873128712\cdot rx + 132897987541\cdot rz\bigr) \oplus \texttt{0x5DEECE66D}$$
- **实战威力**：客户端**完全不需要知道服主私有的 `secretSalt`，甚至不需要先拆出 `worldSeed48`**！只要观测到同一种自定义或原版遗迹的若干实例，用 `CustomWorldgenSeedCracker.inferGridBlind` 盲推出 `(spacing, separation)`，再把 `salt = 0` 代入 `HenselCrtLow48Solver` 直接解出 $K_T$，就能**以 100% 确定性直接算出全服任意未探索远方区域 `(rx, rz)` 中该种遗迹的精确区块与方块坐标**！
- **实测验证**：`scripts/wsl_p50_intelligence_radar.py` 在未知 `secretSalt = 918273645` 下，远在 `(x = +11200, z = -17920)` 的未探索区域坐标预测命中率 **100%**。

### 突破 2：跨维度 BungeeCord / Velocity / Multiverse 独立种子自动侦测与分桶隔离（`CrossDimensionSeedLinker`）
- 主流大型服务器常把主世界、资源界、下界、末地放在不同子服或独立种子维度。若强行把不同维度的遗迹放进同一个求解器联立，会导致 100% 矛盾无解（Poisoned Join）。
- `auditCrossDimensionLinkage` 自动比对各维度反推出的隐含 `worldSeed48` 与下发的 `biomeZoomSeed` 指纹：一旦发现跨维度不一致，立即返回 `INDEPENDENT_SUBSERVER_OR_MULTIVERSE_SEEDS` 并为每个维度分配独立求解桶 `bucketId`；若确认同源（`SHARED_WORLD_SEED_CONFIRMED`），才安全联立全维度约束实现指数级提速。

### 突破 3：服务端自定义地形技术栈指纹画像（`CustomGeneratorFingerprinter`）
- 仅凭客户端合法可见的群系命名空间比例、高度上下界 `[minY, maxYExclusive)`、地表起伏标准差与基岩过渡层样本分布，自动识别服务端属于：
  - `DATAPACK_NOISE_ROUTER_TERRALITH_LIKE`（MultiNoise 数据包自定义主世界）
  - `DATAPACK_EXTENDED_HEIGHT_TECTONIC_LIKE`（扩展高度边界如 `-128..512` 数据包）
  - `DATAPACK_CUSTOM_NETHER_INCENDIUM_LIKE` / `DATAPACK_CUSTOM_END_NULLSCAPE_LIKE`
  - `PLUGIN_CUSTOM_CHUNK_GENERATOR_IRIS_TERRA`（Iris / Terra 插件完全接管噪声路由器，提示放弃原版 6D 气候表、改走 $K_T$ 有效键雷达）
  - 并同步判定基岩层属于 `STANDARD_XOROSHIRO_GRADIENT`、`MODIFIED_FLAT_BEDROCK`（平坦基岩插件）还是 `ANTI_CRACKER_RANDOMIZED_OR_UNKNOWN`。

### 突破 4：多结构通用 $O(1)$ 二维积分图轮廓定位器（`UniversalIntegralFootprintScanner`）
- 将原本仅支持沙漠神殿 $21\times 21$ 的二维前缀和（Summed-Area Table）扩展为通用多结构模板库：原生内置沙漠神殿（`21×21`）、海底神殿（`58×58`）、末地城首层塔座（`13×13`）、下界堡垒遗迹（`28×28`），并支持自定义服任意矩形建筑模板注册，单候选窗口打分恒为 **$O(1)$（仅 8 次数组读取）**。
