# 服务端核心与地形包兼容性说明

## 1. 服务端核心与代理识别

WorldSeedLab 在客户端侧仅通过已同步的内存标识与注册表进行**零发包被动识别**，覆盖以下主流核心与代理：

- **原版与模组核心**：Vanilla、Fabric、Quilt、NeoForge、Arclight
- **Bukkit / Spigot 生态核心**：Spigot、Paper、Purpur、Folia、Pufferfish、Leaves、Leaf
- **群组代理层**：Velocity、BungeeCord

## 2. 常见魔改与防护场景自适应

### 单层平坦基岩（Paper / Folia / Purpur）
当服务端开启 `generate-flat-bedrock: true` 导致主世界 `Y=-63..-60` 或下界 `Y=1..4` 无自然基岩渐变时，WorldSeedLab 会自动将对应维度的基岩通道标记为禁用，并无缝切换至主世界 `Y=0..8` 深板岩过渡层及自然地牢苔石地板通道，避免误判或卡死。

### 跨维度独立种子与局部覆写（Purpur / Velocity）
当检测到末地黑曜石柱与主世界通道无法统一时（常见于 Purpur 独立覆写末地柱种子或 Velocity 独立末地子服），系统会自动解除跨维度硬绑定，分别在各自维度独立完成分析，互不干扰。

### 大型模组服特征索引漂移（NeoForge / Fabric / Arclight）
大型整合包新增大量地下特征时，地牢刷怪笼的装饰序号往往超过原版默认值。WorldSeedLab 已将自动校准上限扩展至 `0..127`，并可结合客户端实测到的自然刷怪笼自动锁定真实装饰步进。

### 地形数据包指纹识别
内建识别 `terralith`、`tectonic`、`iris`、`lithosphere`、`incendium`、`nullscape`、`stellaris`、`terra` 等命名空间，并自动统计未知自定义群系数量与维度高度区间（`minY`、`height`、`logicalHeight`）。
