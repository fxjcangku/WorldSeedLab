<div align="center">

<img src="assets/worldseedlab-hero-motion-v2.webp" alt="WorldSeedLab — Minecraft 世界生成研究动态横幅" width="100%" />

<br />

# WorldSeedLab

**Minecraft 世界生成研究与可验证种子反演框架**

<sub>OBSERVE THE WORLD · MODEL THE GENERATOR · VERIFY THE SEED</sub>

<br /><br />

![Development status](https://img.shields.io/badge/ACTIVE_DEVELOPMENT-持续开发中-D99024?style=for-the-badge&labelColor=0B1220)
![Minecraft](https://img.shields.io/badge/MINECRAFT-26.2%20%2B%2026.3-3978B8?style=for-the-badge&labelColor=0B1220)
![Java](https://img.shields.io/badge/JAVA-25%2B-3978B8?style=for-the-badge&labelColor=0B1220)
![Privacy](https://img.shields.io/badge/LOCAL-FIRST%20EVIDENCE-16859B?style=for-the-badge&labelColor=0B1220)

<br />

[项目概览](#项目概览) · [研究能力](#研究能力) · [开发状态](#开发状态) · [构建与测试](#构建与测试) · [证据边界](#证据边界) · [文档导航](#文档导航)

</div>

---

## 项目概览

**WorldSeedLab** 是一个独立、开放的 Minecraft Java 世界生成研究项目。项目仅依据普通客户端已经加载且正常可见的世界证据，研究结构放置、地形生成和种子候选验证。

我们关注的不只是得到一个种子数字，而是它能否被独立证据复核，适用于哪个世界、维度、生成器和生成阶段。

> [!IMPORTANT]
> **项目仍在积极开发中，当前不是稳定版。** 新功能和求解算法持续接受真实客户端与离线正反测试。受控世界成功不代表未知自定义服务器已被破解；结构候选不等于完整 64 位世界 Seed；条件匹配不等于生成器身份已确认。

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>研究目标</h3>
      <ul>
        <li>真实客户端世界观测</li>
        <li>原版与自定义结构放置研究</li>
        <li>低 48 位与条件完整 64 位候选验证</li>
        <li>独立 FIT / HOLDOUT 证据复核</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>工程基线</h3>
      <ul>
        <li>Minecraft Java <b>26.2 / 26.3</b></li>
        <li>Fabric 客户端与 Mojang Mojmap</li>
        <li>Java <b>25 或更高版本</b></li>
        <li>本机证据存储与世界维度隔离</li>
      </ul>
    </td>
  </tr>
</table>

既有 Release 仅对应其发布时的版本范围，不包含当前全部源码能力和 26.3 构建。**26.1.2 已停止支持。**

## 研究能力

### 真实客户端观测

| 模块 | 当前实现 |
| :--- | :--- |
| 群系与地形 | 已加载 FULL 区块的群系、地形高度、方块状态和地下稀疏剖面 |
| 结构证据 | 材料候选、人工观察点、完整可见轮廓分层保存 |
| 世界隔离 | 世界指纹、维度、版本和世界纪元严格隔离 |
| 已探索地图 | 只显示真实采样区域，不使用候选 Seed 补全未知地形 |
| 失败保护 | 默认关闭采集，离开世界或切换维度时停止 |
| 隐私边界 | 不主动请求额外区块，不默认上传原始坐标和服务器信息 |

### 中文研究工作台

- **F8** 打开研究与地图控制台
- **F9** 打开中文跑图与遗迹记录面板
- `/wsl 开始` 启动一次显式授权的联合采集
- `/wsl 采样` 采集基岩和可见深板岩渐变证据
- `/wsl 导出` 封存本机观测证据
- `/wsl 状态` 查看采集状态与失败诊断
- `/wsl 帮助` 查看完整中文命令

结构材料候选、玩家观察位置、完整可见轮廓和服务端 StructureStart 是不同层级的证据，不会混为同一种真值。

### 离线求解研究

```text
RandomSpread 前向模型
        │
        ├─ Hensel / CRT 低 48 位候选
        ├─ 可选本机 Z3 位向量约束
        ├─ FIT 训练与独立 HOLDOUT 复核
        ├─ 条件高 16 位与完整 64 位研究
        └─ 基岩 深板岩 末地柱 刷怪笼算法研究
```

**低 48 位候选不是完整世界 Seed，完整 64 位候选也不是服务器真实身份的证明。**

## 开发状态

<table>
  <tr>
    <th align="left">验证范围</th>
    <th align="left">当前状态</th>
  </tr>
  <tr><td>26.2 / 26.3 Mod JAR</td><td><b>已分别编译产出并通过 CI 验证</b></td></tr>
  <tr><td>P51 / P53 / P54 Python 离线回归</td><td><b>已通过</b></td></tr>
  <tr><td>F9 中文面板与真实单人世界采集</td><td>已实际运行并导出证据</td></tr>
  <tr><td>自定义三维测试数据包</td><td>已修正格式并由 26.2 客户端实际启用</td></tr>
  <tr><td>P51 Java 容错求解测试</td><td><b>已通过</b></td></tr>
  <tr><td>P28 三角分布 Z3 集成测试</td><td><b>已通过</b></td></tr>
  <tr><td>未知服务器完整 64 位 Seed</td><td><b>未证明 仍在研究</b></td></tr>
  <tr><td>双刷怪笼真实世界对账</td><td>尚未完成有效候选验证</td></tr>
</table>

当前单人模拟测试已取得真实神殿与岩层观测证据，但尚未产出可用于 `/seed` 对账的有效种子候选。测试中的辅助导航只用于受控环境布置，不代表普通客户端无辅助跑图已经验收。

## 构建与测试

### 双版本构建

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

### 离线回归

```bash
python3 scripts/wsl_p51_accuracy_boost_suite.py
python3 scripts/wsl_p53_deepslate_triangular_spawner_suite.py
python3 scripts/solve_server_field_run.py
```

单元测试已内置标准库回退，部分独立大数据基准脚本可选使用 NumPy 加速。Python 离线回归与 Java JUnit 测试是不同验证层，不能用一组通过结果覆盖另一组失败。

### 单人测试数据包

```bash
python3 scripts/build_singleplayer_3dim_test_datapack.py
```

数据包使用 `min_format` 和 `max_format` 声明 26.2 / 26.3 兼容范围，并保留旧版 `supported_formats` 过渡字段。创建单人世界时需显式启用数据包，才能验证自定义结构集合规则。

## 证据边界

| 原则 | 约束 |
| :--- | :--- |
| 观察不是证明 | 客户端看到建筑不等于确认其自然生成来源 |
| 候选不是答案 | 候选必须经过未参与求解的独立证据复核 |
| 材料不是起点 | 材料指纹和玩家站位不能冒充 StructureStart |
| 有效键不是 Seed | 自定义 Salt 未知时，有效结构键不能直接当作世界 Seed |
| 模型不能强套 | 生成器未知时，不强行套用原版 MultiNoise 或矿物模型 |
| 受控不等于实战 | 已知 Seed 受控成功不等于未知服务器已被破解 |
| 有界不等于全域 | 搜索超时或有界无解不等于服务器不存在 Seed |

## 隐私与工程约束

项目默认在本机处理证据，不主动上传服务器地址、原始坐标、世界数据或 Seed。公开分享前应由用户审核并脱敏。

WorldSeedLab 是独立原创实现，不读取、不复制、不依赖任何私有业务项目。离线算法与客户端采集分层，不在 GUI 渲染或游戏 Tick 中运行大型种子搜索。

## 文档导航

| 文档 | 内容 |
| :--- | :--- |
| [开发习惯与工程约定](%E5%BC%80%E5%8F%91%E4%B9%A0%E6%83%AF.md) | 项目工程规范与版本基线 |
| [软件分层与数据边界](docs/ARCHITECTURE.md) | 核心架构、数据流和隐私边界 |
| [开发和构建说明](docs/DEVELOPMENT.md) | 本地构建与开发环境 |
| [研究验证原则](docs/RESEARCH_PROTOCOL.md) | 独立验证和测试口径 |
| [真实群系采集](docs/P1_OBSERVATION.md) | P1 客户端群系证据 |
| [结构几何逆推](docs/P29_GEOMETRY_INVERSION.md) | 完整轮廓与离散起点研究 |
| [真实客户端种子恢复](docs/P39_REAL_CLIENT_SEED_RECOVERY.md) | 真实证据恢复入口与限制 |
| [自定义生成器可辨识性](docs/P42_GENERATOR_IDENTIFIABILITY.md) | 生成器假设与模型证伪 |
| [26.3 版本适配](docs/P45_MINECRAFT_26_3.md) | 26.3 独立适配与验证 |
| [P46 自研算法增强](docs/P46_SELF_DEVELOPED_ALGORITHM_ENHANCEMENTS.md) | 自研数学与识别算法 |
| [P51 抗噪容错研究](docs/P51_HIGH_PRECISION_FAULT_TOLERANT_UPGRADE.md) | 容错与高精度求解 |
| [P52 实战取证流程](docs/P52_SERVER_FIELD_RUN_PLAYBOOK.md) | 跑图记录与离线输入 |
| [P53 深板岩与刷怪笼研究](docs/P53_DEEPSLATE_TRIANGULAR_PILLAR_AND_SPAWNER_RADAR.md) | 岩层反演与离线刷怪笼雷达 |

## 参与开发

欢迎提交可公开复核的规则分析、正反测试、失败案例和文档修正。不要提交私人服务器地址、原始坐标、世界 HMAC、身份密钥或未经授权的世界证据。

**项目仍在开发中，功能和结论以最新源码、测试记录与阶段文档为准。**

---

<div align="center">

<sub><b>WORLDSEEDLAB</b> · INDEPENDENT MINECRAFT WORLD GENERATION RESEARCH</sub>

<sub>Built for understanding, not guessing.</sub>

</div>
