<div align="center">

<img src="assets/worldseedlab-hero-motion-v2.webp" alt="WorldSeedLab — Minecraft 世界生成研究动态横幅" width="100%" />

<br />

# WorldSeedLab

**Minecraft 世界生成研究与种子验证工具**

<sub>OBSERVE · ANALYZE · VERIFY</sub>

<br /><br />

![Status](https://img.shields.io/badge/STATUS-持续开发中-D99024?style=for-the-badge&labelColor=0B1220)
![Minecraft](https://img.shields.io/badge/MINECRAFT-26.2%20%2B%2026.3-3978B8?style=for-the-badge&labelColor=0B1220)
![Java](https://img.shields.io/badge/JAVA-25%2B-3978B8?style=for-the-badge&labelColor=0B1220)
![Fabric](https://img.shields.io/badge/PLATFORM-FABRIC-16859B?style=for-the-badge&labelColor=0B1220)

<br />

[项目功能](#项目功能) · [当前状态](#当前状态) · [安装与构建](#安装与构建) · [使用方式](#使用方式) · [研究边界](#研究边界) · [开发文档](#开发文档)

</div>

---

## 项目简介

WorldSeedLab 是一个独立、开放的 Minecraft Java 世界生成研究项目。

它使用普通客户端已经加载且正常可见的世界证据，研究群系、地形、结构放置和种子候选验证。所有观测与求解过程都区分真实证据、模型假设和未确认结果。

> [!IMPORTANT]
> **项目仍在开发中，当前不是稳定版。** 功能、界面和算法可能继续调整。受控测试成功不代表未知服务器已被破解，也不保证能够恢复任意世界的完整 64 位 Seed。

## 项目功能

### 客户端观测

- 读取已加载 FULL 区块的群系、地形和方块状态
- 采集结构材料、建筑观察位置与地下岩层证据
- 世界、维度、版本和世界纪元严格隔离
- 已探索地图只显示真实采样区域
- 默认关闭采集，不主动请求额外区块
- 原始证据仅保存在本机

### 中文工作台

- **F8** 打开研究与地图控制台
- **F9** 打开中文跑图与遗迹记录面板
- 支持群系、地形、结构和岩层联合采集
- 支持本地证据导出与状态诊断

### 离线研究

- 结构随机放置前向计算
- 低 48 位候选求解与独立留出复核
- 可选本机 Z3 位向量约束
- 条件高 16 位与完整 64 位候选研究
- 基岩、深板岩、末地柱和刷怪笼算法研究

## 当前状态

| 项目 | 状态 |
| :--- | :--- |
| Minecraft 26.2 Mod JAR | 已编译产出 |
| Minecraft 26.3 Mod JAR | 已编译产出 |
| Python 离线核心回归 | 已通过 |
| 中文面板与单人世界采集 | 已实际运行 |
| 自定义三维测试数据包 | 已由 26.2 客户端实际启用 |
| Java 容错求解测试 | 双版本 CI 已通过 |
| 三角分布 Z3 集成测试 | 双版本 CI 已通过 |
| 未知服务器完整 64 位 Seed | 未证明，仍在研究 |
| 双刷怪笼真实世界对账 | 尚未完成 |

当前单人模拟测试已取得真实结构及岩层证据，但尚未获得可用于 `/seed` 对账的有效种子候选。

## 安装与构建

### 环境要求

- **JDK 25 或更高版本**
- **Gradle 9.9.0**
- Minecraft Java **26.2 或 26.3**
- 对应版本的 Fabric Loader 和 Fabric API

### 分别构建

```bash
gradle -PmcVersion=26.2 clean build
gradle -PmcVersion=26.3 clean build
```

输出位置：

```text
build/libs/WorldSeedLab-26.2-0.1.0.jar
build/libs/WorldSeedLab-26.3-0.1.0.jar
```

普通安装者不需要安装 Z3。Z3 仅用于显式执行的离线研究。

## 使用方式

1. 将目标版本的 Mod JAR 放入客户端 `mods` 目录。
2. 启动对应版本的 Fabric 客户端并进入世界。
3. 按 **F8** 打开地图控制台，或按 **F9** 打开中文跑图面板。
4. 显式启动采集后正常探索世界。
5. 完成采样后，在本机导出观测证据。

### 常用命令

```text
/wsl 开始
/wsl 采样
/wsl 导出
/wsl 状态
/wsl 帮助
```

### 离线回归

```bash
python3 scripts/wsl_p51_accuracy_boost_suite.py
python3 scripts/wsl_p53_deepslate_triangular_spawner_suite.py
python3 scripts/solve_server_field_run.py
```

部分 Python 脚本需要 NumPy。Python 回归与 Java 测试是不同验证层，不能互相替代。

## 研究边界

- 观察到的建筑不等于已确认自然生成来源。
- 材料候选和玩家站位不等于真实 StructureStart。
- 低 48 位候选不等于完整 64 位世界 Seed。
- 完整 64 位候选不等于服务器真实身份已确认。
- 自定义 Salt 和生成器未知时，不强行套用原版模型。
- 受控已知 Seed 成功不等于未知服务器已被破解。
- 有界搜索无结果不等于服务器不存在 Seed。

项目默认在本机处理证据，不主动上传服务器地址、原始坐标、世界数据或 Seed。公开分享前应由用户审核并脱敏。

## 开发文档

- [开发习惯与工程约定](%E5%BC%80%E5%8F%91%E4%B9%A0%E6%83%AF.md)
- [软件架构与数据边界](docs/ARCHITECTURE.md)
- [开发和构建说明](docs/DEVELOPMENT.md)
- [研究验证原则](docs/RESEARCH_PROTOCOL.md)
- [研究路线图](docs/ROADMAP.md)

欢迎提交可公开复核的规则分析、正反测试和文档修正。不要提交私人服务器信息、原始坐标、身份密钥或未经授权的世界证据。

---

<div align="center">

<sub><b>WORLDSEEDLAB</b> · INDEPENDENT MINECRAFT WORLD GENERATION RESEARCH</sub>

<sub>Built for understanding, not guessing.</sub>

</div>
