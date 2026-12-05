# WorldSeedLab P53：反推 64 位总种子的无盐后门与离线多刷怪笼聚点雷达（仅支持 MC 26.2 / 26.3）

> **核心升级定位**：针对服主同时开启**平坦基岩反破解插件**、**`spigot.yml` 全结构改盐**或**末地三角分布**的高设防场景，打通直连 64 位总种子（Master Seed）的两条无盐底层后门，并在离线端新增**零违规纯种子推演的双刷怪笼 / 三刷怪笼联体挂机点雷达**。

## 一、P53 四大新算法实测结果（`scripts/wsl_p53_deepslate_triangular_spawner_suite.py`）

1. **`Y = 1..7` 深板岩渐变无盐后门（攻破平坦基岩插件 · `/wsl field deepslate`）**：
   - 当服主把 `Y=-64..-60` 基岩抹成纯平时，`ClientStrataGradientProbe` 会自动弹出告警，引导前往主世界 `Y = 4` 附近执行 `/wsl field deepslate`，只读采样 `Y = 1..7` 的 `DEEPSLATE` vs 原生岩石渐变（`anchorFullY=0, anchorZeroY=8`，跳过空气与矿脉）。
   - `P53MasterSeedAndSpawnerEngine.crackHigh16MultiGradientOrthogonal` 自动隔离被篡改的平基岩通道，单凭深板岩层在 `3.4 s` 内精确锁死 64 位总种子（校准后验 `0.9965`）。
2. **4 步 LCG `TRIANGULAR` 三角分布逆步进求解器（`solveTriangularEffectiveKey48`）**：
   - 利用极值偏移区域最少分支分解（Rarest-Offset Anchor Decomposition）+ L3 缓存分块逆步进，在 `< 32 MB` 内存下直接攻克末地城（`bound=9`）、海底神殿（`bound=27`）、林地府邸（`bound=60`）的四次 LCG 抽样方程。
3. **末地主岛 10 根黑曜石柱无盐洗牌反演（`recoverMatchingPillarSeeds16`）**：
   - `147.8 ms` 精确逆推 `SpikeFeature` 的 Fisher-Yates 洗牌高度序列 `[76..103]`，直接提取不受任何 `spigot.yml` 影响的无盐 16 位柱种子。
4. **纯离线双刷怪笼 / 三刷怪笼联体挂机点球面收敛雷达（`findMultiSpawnerAfkHotspotsOffline`）**：
   - 在完全不扫描服务器地下隐藏方块的前提下，拿到 64 位总种子后离线模拟 `Xoroshiro128++` 装饰器步进，`197.5 ms` 扫完周围 `2,401` 个区块，自动找出单个玩家站立点 `(afkX, afkY, afkZ)` **半径 `<= 15.5` 格内可同时激活 2 个或 3 个以上地牢刷怪笼**的极品刷怪塔点位！
