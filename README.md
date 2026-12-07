<div align="center">

<img src="assets/worldseedlab-hero-motion-v2.webp" alt="WorldSeedLab — Minecraft 世界生成研究与种子验证发布页" width="100%" />

<br />

# WorldSeedLab

**Minecraft 26.2 / 26.3 Fabric 世界生成研究与多刷怪笼挂机工作台**

<sub>OBSERVE · DIAGNOSE · RECOVER · VERIFY</sub>

<br /><br />

[![Releases](https://img.shields.io/github/v/release/fxjcangku/WorldSeedLab?include_prereleases&style=for-the-badge&label=RELEASES&color=16859B&labelColor=0B1220)](https://github.com/fxjcangku/WorldSeedLab/releases)
![Minecraft](https://img.shields.io/badge/MINECRAFT-26.2%20%2B%2026.3-3978B8?style=for-the-badge&labelColor=0B1220)
![Java](https://img.shields.io/badge/JAVA-25%2B-3978B8?style=for-the-badge&labelColor=0B1220)
![Fabric](https://img.shields.io/badge/PLATFORM-FABRIC-16859B?style=for-the-badge&labelColor=0B1220)

<br />

[下载与安装](#下载与安装) · [核心特性](#核心特性) · [快捷热键与命令](#快捷热键与命令) · [兼容环境](#兼容环境) · [隐私与使用边界](#隐私与使用边界) · [问题反馈](#问题反馈)

</div>

---

> [!NOTE]
> 本仓库为 **WorldSeedLab 公开展示、下载发布与问题反馈页面**。安装包请在 [GitHub Releases](https://github.com/fxjcangku/WorldSeedLab/releases) 获取；核心源码由独立的私有源码仓库维护，不在此仓库公开。

## 下载与安装

### 运行环境要求

| 依赖项 | 26.2 版本 | 26.3 版本 |
| --- | --- | --- |
| Minecraft Java | `26.2` | `26.3` |
| Java 运行时 | Java 25+ | Java 25+ |
| 模组加载器 | Fabric Loader `0.19.5+` | Fabric Loader `0.20.1+` |
| 前置依赖 | Fabric API（对应版本） | Fabric API（对应版本） |

### 安装步骤

1. 前往 [Releases 页面](https://github.com/fxjcangku/WorldSeedLab/releases) 下载对应版本的正式模组 JAR：
   - `WorldSeedLab-26.2-<version>.jar`
   - `WorldSeedLab-26.3-<version>.jar`
2. 将 JAR 文件放入客户端 `.minecraft/mods` 目录。
3. 启动 Fabric 客户端进入单人世界或已获授权的多人服务器即可使用。

---

## 核心特性

### F9 一键破译与多刷怪笼挂机工作台
- 液态玻璃中文工作台，实时展示主世界基岩、主世界深板岩、下界稀有基岩、末地黑曜石柱、地牢苔石地板与结构轮廓各通道采集进度与自动最优路线。
- 内置独立后台守护线程「一键求解 / 取消求解」，不阻塞游戏渲染帧率；切世界或断开连接时自动安全中断。
- 破译完成后直接在面板与本地聊天栏展示 64 位十进制/十六进制总种子、反推自定义结构盐（若有）以及按 16 格激活球交集排序的前 5 组双笼、三笼、四笼精确挂机坐标，支持一键复制种子与挂机坐标。

### 零发包被动服务端与地形指纹诊断
- 严守零主动发包原则，仅读取客户端已同步内存信息与已加载区块，绝不发送探测包或命令补全请求。
- 自动识别服务端核心、代理层、地形数据包命名空间与各随机通道存活状态（自动检测单层平坦基岩并无缝切换深板岩通道），支持一键导出不含地址与隐私信息的脱敏诊断摘要。

### 三界全自动无感采集与跨子服隔离
- 按严格单 Tick 低方块读取预算后台无感增补采集主世界、下界与末地证据。
- 严格按世界指纹与维度独立分桶，Velocity / BungeeCord 切子服、换周目或跨维度传送互不污染。

---

## 快捷热键与命令

| 快捷键 / 命令 | 说明 |
| --- | --- |
| **F9** / `/wsl 面板`（`/wsl mb`） | 打开中文一键破译与多刷怪笼挂机工作台 |
| **F8** / `/wsl 地图`（`/wsl dt`） | 打开已探索三维度观测地图与研究控制台 |
| `/wsl 开始`（`/wsl ks`） | 开启三界无感增量采集并打开 F9 工作台 |
| `/wsl 诊断`（`/wsl zd`） | 零发包被动识别服务端核心、地形指纹与存活通道 |
| `/wsl 诊断 导出`（`/wsl zd dc`） | 导出脱敏本地诊断摘要文件 |
| `/wsl 求解`（`/wsl qj`） | 启动后台一键求解并计算前 5 组精确多笼挂机坐标 |
| `/wsl 取消`（`/wsl qx`） | 安全取消正在运行的后台求解任务 |
| `/wsl 采样`（`/wsl cy`） | 对当前维度执行一次集中岩层与刷怪笼采样 |
| `/wsl 记 <结构名>`（`/wsl j`） | 快速记录当前位置的遗迹或末地柱观测 |
| `/wsl 导出`（`/wsl dc`） | 封存全维度证据并生成本地脱敏分析包 |
| `/wsl 纪元`（`/wsl jy`） | 服务器换周目或切子服时新建隔离档案 |

---

## 兼容环境

- **服务端核心与代理**：Vanilla、Fabric、Quilt、NeoForge、Spigot、Paper、Purpur、Folia、Pufferfish、Leaves、Leaf、Arclight、Velocity、BungeeCord
- **常见地形数据包指纹识别**：Terralith、Tectonic、Iris、Lithosphere、Incendium、Nullscape、Stellaris、Terra 及自定义数据包命名空间
- **自适应防投毒机制**：自动兼容单层平坦基岩（`generate-flat-bedrock: true`）、Purpur 独立局部种子覆写、Velocity 三界独立子服及大型模组服高装饰索引漂移

---

## 隐私与使用边界

- **仅用于单人研究与已获服务器所有者明确授权的环境**。
- 默认关闭采集，不主动加载未加载区块，不发送任何额外网络探测包。
- 不上传服务器 IP 地址、玩家账号信息或原始世界坐标，所有证据与诊断文件仅保存在玩家本机。

---

## 问题反馈

遇到兼容性问题、崩溃或新地形包适配需求，欢迎在 [Issues](https://github.com/fxjcangku/WorldSeedLab/issues) 提交反馈，并附上 `/wsl 诊断 导出` 生成的脱敏摘要（请勿粘贴服务器 IP 或私人坐标）。
