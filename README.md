<div align="center">

<img src="assets/worldseedlab-hero-motion-v2.webp" alt="WorldSeedLab — Minecraft 世界生成分析与多刷怪笼挂机工作台" width="100%" />

<br />

# WorldSeedLab

**面向 Minecraft 26.2 / 26.3 的 Fabric 世界生成分析与多刷怪笼挂机工作台**

<sub>ZERO PACKET · THREE-DIMENSIONAL · LIQUID GLASS UI · EXACT MINIBALL 3D</sub>

<br /><br />

[![Releases](https://img.shields.io/github/v/release/fxjcangku/WorldSeedLab?include_prereleases&style=for-the-badge&label=DOWNLOAD%20RELEASES&color=16859B&labelColor=0B1220)](https://github.com/fxjcangku/WorldSeedLab/releases)
![Minecraft](https://img.shields.io/badge/MINECRAFT-26.2%20%7C%2026.3-3978B8?style=for-the-badge&labelColor=0B1220)
![Fabric](https://img.shields.io/badge/LOADER-FABRIC-5EEAD4?style=for-the-badge&labelColor=0B1220)
![Java](https://img.shields.io/badge/JAVA-25%2B-C084FC?style=for-the-badge&labelColor=0B1220)
[![Issues](https://img.shields.io/github/issues/fxjcangku/WorldSeedLab?style=for-the-badge&label=FEEDBACK&color=D99024&labelColor=0B1220)](https://github.com/fxjcangku/WorldSeedLab/issues)

<br />

[快速下载](#-下载与安装) · [功能亮点](#-核心特性) · [界面预览](#-界面与流程预览) · [指令速查](#-快捷键与指令速查) · [兼容矩阵](#-服务端与地形兼容矩阵) · [使用文档](#-文档导航) · [问题反馈](#-问题反馈)

</div>

---

## ✨ 项目简介

**WorldSeedLab** 是一款专为现代 **Minecraft Java 26.2 / 26.3（Fabric）** 打造的客户端世界生成观测、服务端环境被动诊断与多刷怪笼精确挂机定位工作台。

它采用透明液态玻璃中文界面，全程仅读取客户端已加载区块与本地同步状态，不发送任何额外探测包，适合单人世界与已获授权的多人服务器环境进行地形结构分析与双/三/四刷怪笼最优挂机点规划。

---

## 🎬 界面与流程预览

<p align="center">
  <img src="assets/workflow-overview.svg" alt="WorldSeedLab 客户端全链路使用流程" width="100%" />
</p>

<p align="center">
  <img src="assets/workbench-preview.svg" alt="WorldSeedLab F9 一键破译与多笼挂机工作台预览" width="100%" />
</p>

---

## 🚀 核心特性

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>🧭 零发包被动环境指纹体检</h3>
      <p>输入 <code>/wsl 诊断</code>（<code>/wsl zd</code>）即可只读分析客户端已同步内存信息，自动识别服务端核心、代理层、地形数据包命名空间以及各随机通道存活状态，并支持一键导出脱敏诊断摘要。</p>
    </td>
    <td width="50%" valign="top">
      <h3>🌐 三界低预算无感采样</h3>
      <p>用户手动开启后，按严格单 Tick 方块读取上限在后台静默采集主世界岩层与地牢地板、下界稀有基岩以及末地十柱与末地城线索，零帧率卡顿，跨子服与跨维度严格独立分桶。</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>⚡ F9 中文一键工作台</h3>
      <p>实时展示全维度通道进度与自动最优路线；后台守护线程非阻塞执行并支持随时一键取消；完成后直显 64 位十进制/十六进制种子、自定义盐及前 5 组多笼挂机坐标，支持一键复制。</p>
    </td>
    <td width="50%" valign="top">
      <h3>🎯 ExactMiniball3D 多笼精确挂机点</h3>
      <p>严格对齐原版 <code>BaseSpawner</code> 激活中心与 16 格激活球半径，解析求解双笼、三笼与四笼最小包围球（彻底解决钝角与偏置三笼漏解），同步输出交集可站立格数与最佳挂机坐标。</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>🛡️ 复杂服务端自适应与防投毒</h3>
      <p>自动检测单层平坦基岩（无缝切换深板岩或地牢苔石地板通道）、自动隔离跨维度独立种子覆写、支持大型模组服高装饰索引自校准，并内置观测地图与本机液态玻璃副屏。</p>
    </td>
    <td width="50%" valign="top">
      <h3>🔒 严格本机隐私边界</h3>
      <p>默认关闭一切采集，不主动加载未加载区块，不向任何外部服务器上传数据；所有诊断导出自动剔除服务器 IP 地址、玩家账号与敏感坐标信息。</p>
    </td>
  </tr>
</table>

---

## 📦 下载与安装

### 环境要求

| 组件 | Minecraft 26.2 | Minecraft 26.3 |
| :--- | :--- | :--- |
| **Minecraft Java** | `26.2` | `26.3` |
| **Java 运行时** | Java 25 或更高 | Java 25 或更高 |
| **Fabric Loader** | `0.19.5+` | `0.20.1+` |
| **Fabric API** | 对应 26.2 版本 | 对应 26.3 版本 |

### 三步启用

1. 前往 [**Releases 页面**](https://github.com/fxjcangku/WorldSeedLab/releases) 下载对应游戏版本的正式安装包（`WorldSeedLab-26.2-*.jar` 或 `WorldSeedLab-26.3-*.jar`）。
2. 将 JAR 文件放入 `.minecraft/mods` 目录，确认已安装对应版本的 Fabric API。
3. 启动游戏进入世界，按 **`F9`** 打开中文工作台或输入 `/wsl 诊断` 开始体验。

> 详细安装排查步骤请参阅 [安装指南](docs/INSTALLATION.md)。

---

## ⌨️ 快捷键与指令速查

| 快捷键 / 指令 | 简写别名 | 功能说明 |
| :--- | :--- | :--- |
| **`F9`** / `/wsl 面板` | `/wsl mb` | 打开 F9 中文一键工作台与多笼挂机坐标面板 |
| **`F8`** / `/wsl 地图` | `/wsl dt` | 打开已探索三维度真实观测地图与总控台 |
| `/wsl 开始` | `/wsl ks` | 开启三界无感增量采集并打开 F9 工作台 |
| `/wsl 诊断` | `/wsl zd` | 零发包被动识别核心类型、地形指纹与通道状态 |
| `/wsl 诊断 导出` | `/wsl zd dc` | 导出脱敏本地环境诊断文件 |
| `/wsl 求解` | `/wsl qj` | 启动后台一键求解并计算前 5 组精确多笼挂机坐标 |
| `/wsl 取消` | `/wsl qx` | 安全中断当前正在运行的后台求解任务 |
| `/wsl 采样` | `/wsl cy` | 对当前维度执行一次集中岩层与刷怪笼采样 |
| `/wsl 记 <结构名>` | `/wsl j` | 快速记录当前位置的遗迹或末地黑曜石柱 |
| `/wsl 导出` | `/wsl dc` | 封存全维度证据并生成本地脱敏分析包 |
| `/wsl 副屏` | `/wsl fp` | 启停本机浏览器液态玻璃实时交互副屏地图 |
| `/wsl 纪元` | `/wsl jy` | 服务器换周目或切子服时一键新建隔离档案 |

> 完整面板说明与全部中文指令列表请参阅 [界面与指令手册](docs/COMMANDS_AND_UI.md)。

---

## 🧩 服务端与地形兼容矩阵

<details open>
<summary><b>点击展开 / 收起：全主流服务端核心与代理兼容列表</b></summary>

| 类别 | 已适配支持 | 自适应处理能力 |
| :--- | :--- | :--- |
| **原生与模组端** | Vanilla、Fabric、Quilt、NeoForge、Arclight | 支持大型模组服高地下装饰索引（`0..127`）自动校准 |
| **插件与高性能端** | Spigot、Paper、Purpur、Folia、Pufferfish、Leaves、Leaf | 自动识别单层平坦基岩并无缝切换深板岩通道；支持自定义 32 位结构盐及独立局部种子防投毒隔离 |
| **跨服群组代理** | Velocity、BungeeCord | 切子服、跨维度与重生严格按作用域独立分桶，防止不同子服数据混染 |

</details>

<details>
<summary><b>点击展开 / 收起：已内建识别指纹的主流地形数据包与引擎</b></summary>

- **主流地形包**：`Terralith`、`Tectonic`、`Iris`、`Lithosphere`、`Incendium`、`Nullscape`、`Stellaris`、`Terra`
- **未知自定义包**：自动扫描客户端同步群系注册表命名空间与维度高度范围（`minY`、`height`、`logicalHeight`），无须手工配置即可生成针对性采集路线。

</details>

> 更多服务端特性适配与排查细节请参阅 [兼容性说明](docs/COMPATIBILITY.md)。

---

## 📚 文档导航

| 文档 | 内容摘要 |
| :--- | :--- |
| [📦 安装与启动指南](docs/INSTALLATION.md) | Java 25、Fabric Loader、双版本 JAR 安装与常见启动问题排查 |
| [🎛️ 界面与指令手册](docs/COMMANDS_AND_UI.md) | F9 工作台、F8 地图、本机副屏及全部 `/wsl` 与 `/种子` 中文命令详解 |
| [🧩 服务端与地形兼容性](docs/COMPATIBILITY.md) | 平坦基岩、自定义结构盐、Purpur / Leaf 特性与 Velocity 跨子服隔离说明 |
| [❓ 常见问题解答](docs/FAQ.md) | 性能占用、多笼挂机半径、通道起算阈值与隐私脱敏说明 |
| [📝 更新日志](CHANGELOG.md) | 各版本功能演进与发布记录 |
| [🔒 安全与隐私声明](SECURITY.md) | 零发包原则、本机数据边界与合规使用约定 |

---

## 💬 问题反馈

如果您在特定服务端核心、模组整合包或地形数据包中遇到兼容异常、显示问题或有新功能建议：

1. 先在游戏内执行 `/wsl 诊断 导出` 获取脱敏环境摘要。
2. 前往 [**Issues 页面**](https://github.com/fxjcangku/WorldSeedLab/issues) 选择对应模板提交反馈。
3. 反馈时请勿附带服务器 IP、玩家账号或私人世界坐标。

---

<div align="center">
  <sub>WorldSeedLab · Crafted for Minecraft 26.2 &amp; 26.3 Fabric · 仅用于单人研究与已获授权环境</sub>
</div>
