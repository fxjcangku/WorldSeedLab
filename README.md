<div align="center">

<img src="assets/worldseedlab-hero-motion-v2.webp" alt="WorldSeedLab — Minecraft 世界生成研究动态横幅" width="100%" />

<br />

# WorldSeedLab

**观察真实世界 研究生成规则 验证种子候选**

<sub>Independent Minecraft world generation research · Fabric client · Original implementation</sub>

<br /><br />

![Development status](https://img.shields.io/badge/STATUS-ACTIVE_DEVELOPMENT-B05C18?style=flat-square&labelColor=07111F)
![Minecraft](https://img.shields.io/badge/MINECRAFT-26.2%20%2F%2026.3-236A99?style=flat-square&labelColor=07111F)
![Fabric](https://img.shields.io/badge/PLATFORM-FABRIC-236A99?style=flat-square&labelColor=07111F)
![Java](https://img.shields.io/badge/JAVA-25%2B-236A99?style=flat-square&labelColor=07111F)
![Privacy](https://img.shields.io/badge/DATA-LOCAL_FIRST-087EA4?style=flat-square&labelColor=07111F)

<br />

**项目仍在积极开发中 当前不是稳定版 不承诺恢复任意服务器种子**

</div>

---

## 项目简介

WorldSeedLab 是一个独立 开放的 Minecraft Java 世界生成研究项目。它尝试仅使用普通客户端已经加载且正常可见的世界证据 研究结构放置规律 地形特征与种子候选验证。

项目关注的不是简单得到一个数字 而是这个数字是否能够被独立证据复核 适用于哪个世界 维度 生成器和生成阶段。

> [!IMPORTANT]
> **当前处于持续开发阶段。** 新功能与求解算法仍在接受真实客户端和离线正反测试。受控世界成功不代表未知自定义服务器已被破解。结构候选不等于完整 64 位世界 Seed 条件匹配不等于生成器身份已确认。

## 当前版本

| 项目 | 当前基线 |
| :--- | :--- |
| Minecraft Java | **26.2 / 26.3** 分别编译和验证 |
| 模组平台 | Fabric 客户端 |
| Java | **25 或更高版本** |
| 映射 | Mojang 官方 Mojmap |
| 界面 | 中文原生面板 F8 / F9 |
| 数据 | 本机保存 世界与维度隔离 |
| 旧版本 | 26.1.2 已停止支持 |

既有 Release 仅对应其发布时的版本范围 不包含当前全部源码能力和 26.3 构建。请以本页开发状态及实际 JAR 构建结果为准。

## 研究能力

### 客户端真实观测

- 读取已加载 FULL 区块的群系 地形高度 方块状态和地下稀疏剖面
- 记录结构材料候选与人工确认的结构观察位置
- 保存世界指纹 维度 游戏版本与世界纪元隔离的证据
- 已探索地图只显示真实采样区域 不使用候选 Seed 补全未知地形
- 默认关闭采集 离开世界或切换维度时停止 不主动请求额外区块

### 中文操作面板

- **F8** 打开研究与地图控制台
- **F9** 打开中文跑图与遗迹记录面板
- `/wsl 开始` 启动一次显式授权的联合采集
- `/wsl 采样` 采集基岩和可见深板岩渐变证据
- `/wsl 导出` 封存本机观测证据
- `/wsl 状态` 查看采集状态与失败诊断
- `/wsl 帮助` 查看完整中文命令

结构材料候选 玩家观察位置 完整可见轮廓和服务端 StructureStart 是不同层级的证据 不会混为同一种真值。

### 离线求解研究

- 原创 Legacy 48 位随机数与 RandomSpread 前向计算
- Hensel 与 CRT 低 48 位候选搜索
- 可选本机 Z3 位向量约束求解
- FIT 训练与独立 HOLDOUT 留出复核
- 条件高 16 位与完整 64 位候选研究
- 自定义结构集合 Salt 和生成器假设的显式隔离
- 基岩 深板岩 末地柱与刷怪笼离线算法研究

**低 48 位候选不是完整世界 Seed 完整 64 位候选也不是服务器真实身份的证明。**

## 当前开发状态

| 范围 | 状态 |
| :--- | :--- |
| 26.2 / 26.3 Mod JAR | 已在本地分别编译产出 |
| P51 / P53 / P54 Python 离线回归 | 已通过 |
| F9 中文面板与真实单人世界采集 | 已实际运行并导出证据 |
| 自定义三维测试数据包 | 已修正格式并由 26.2 客户端实际启用 |
| P51 Java 容错求解测试 | 仍有失败 待修复 |
| P28 三角分布 Z3 集成测试 | 仍有失败 待修复 |
| 未知服务器完整 64 位 Seed | 未证明 仍在研究 |
| 双刷怪笼真实世界对账 | 尚未完成有效候选验证 |

当前单人模拟测试已取得真实神殿与岩层观测证据 但尚未产出可用于 `/seed` 对账的有效种子候选。测试中的辅助导航只用于受控环境布置 不代表普通客户端无辅助跑图已经验收。

## 构建

需要 **JDK 25** 和 **Gradle 9.9.0**。

```bash
gradle -PmcVersion=26.2 clean build
gradle -PmcVersion=26.3 clean build
```

正式 Mod JAR 输出位置：

```text
build/libs/WorldSeedLab-26.2-0.1.0.jar
build/libs/WorldSeedLab-26.3-0.1.0.jar
```

普通安装者不需要安装 Z3。Z3 只用于显式执行的离线研究测试。

## 离线回归

```bash
python3 scripts/wsl_p51_accuracy_boost_suite.py
python3 scripts/wsl_p53_deepslate_triangular_spawner_suite.py
python3 scripts/solve_server_field_run.py
```

部分 Python 脚本需要 NumPy。Python 离线回归与 Java JUnit 测试是不同验证层 不能用一组通过结果覆盖另一组失败。

## 单人测试数据包

生成脚本：

```bash
python3 scripts/build_singleplayer_3dim_test_datapack.py
```

数据包使用 `min_format` 和 `max_format` 声明 26.2 / 26.3 兼容范围 并保留旧版 `supported_formats` 过渡字段。创建单人世界时需显式启用数据包 才能验证自定义结构集合规则。

## 研究流程

```text
已加载的真实客户端区块
          │
          ▼
  群系 地形 结构证据
          │
          ▼
  世界与维度严格隔离
          │
          ▼
  参数与生成器显式假设
          │
          ▼
  离线候选求解
          │
          ▼
  独立 FIT / HOLDOUT 复核
          │
          ▼
  候选结果与未确认边界
```

## 证据边界

- 观察不是证明 客户端看到建筑不等于确认其自然生成来源
- 候选不是答案 候选必须经过未参与求解的独立证据复核
- 材料指纹不是结构起点 玩家站位也不是 StructureStart
- 自定义 Salt 未知时 有效结构键不能直接当作世界 Seed
- 生成器未知时 不强行套用原版 MultiNoise 或矿物生成模型
- 受控已知 Seed 成功不等于未知服务器已被破解
- 搜索超时或有界无解不等于服务器不存在 Seed

## 隐私与工程约束

项目默认在本机处理证据 不主动上传服务器地址 原始坐标 世界数据或 Seed。公开分享前应由用户审核并脱敏。

WorldSeedLab 是独立原创实现 不读取 不复制 不依赖任何私有业务项目。离线算法与客户端采集分层 不在 GUI 渲染或游戏 Tick 中运行大型种子搜索。

## 文档导航

- [开发习惯与工程约定](%E5%BC%80%E5%8F%91%E4%B9%A0%E6%83%AF.md)
- [软件分层与数据边界](docs/ARCHITECTURE.md)
- [开发和构建说明](docs/DEVELOPMENT.md)
- [研究验证原则](docs/RESEARCH_PROTOCOL.md)
- [真实群系采集](docs/P1_OBSERVATION.md)
- [结构几何逆推](docs/P29_GEOMETRY_INVERSION.md)
- [真实客户端种子恢复](docs/P39_REAL_CLIENT_SEED_RECOVERY.md)
- [自定义生成器可辨识性](docs/P42_GENERATOR_IDENTIFIABILITY.md)
- [26.3 版本适配](docs/P45_MINECRAFT_26_3.md)
- [P46 自研算法增强](docs/P46_SELF_DEVELOPED_ALGORITHM_ENHANCEMENTS.md)
- [P51 抗噪容错研究](docs/P51_HIGH_PRECISION_FAULT_TOLERANT_UPGRADE.md)
- [P52 实战取证流程](docs/P52_SERVER_FIELD_RUN_PLAYBOOK.md)
- [P53 深板岩与刷怪笼研究](docs/P53_DEEPSLATE_TRIANGULAR_PILLAR_AND_SPAWNER_RADAR.md)

## 参与开发

欢迎提交可公开复核的规则分析 正反测试 失败案例和文档修正。不要提交私人服务器地址 原始坐标 世界 HMAC 身份密钥或未经授权的世界证据。

项目仍在开发中 功能和结论以最新源码 测试记录与阶段文档为准。

---

<div align="center">

<sub>WORLDSEEDLAB · OBSERVE THE WORLD · VERIFY THE SEED</sub>

<sub>Independent research · Built for understanding, not guessing.</sub>

</div>
