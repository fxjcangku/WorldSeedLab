# 安装与启动指南

## 1. 环境核对

安装前请确认您的客户端满足以下版本要求：

| 项目 | Minecraft 26.2 | Minecraft 26.3 |
| :--- | :--- | :--- |
| Minecraft Java | `26.2` | `26.3` |
| Java 运行时 | Java 25+（64 位） | Java 25+（64 位） |
| Fabric Loader | `0.19.5` 及以上 | `0.20.1` 及以上 |
| Fabric API | 匹配 `26.2` 的最新正式版 | 匹配 `26.3` 的最新正式版 |

## 2. 安装步骤

1. 在 [Releases 页面](https://github.com/fxjcangku/WorldSeedLab/releases) 选择与您的游戏版本一致的 JAR 文件：
   - 26.2 客户端使用 `WorldSeedLab-26.2-*.jar`
   - 26.3 客户端使用 `WorldSeedLab-26.3-*.jar`
2. 打开游戏实例目录下的 `mods` 文件夹，将下载的 JAR 与对应版本的 Fabric API 一并放入。
3. 请勿同时放入 26.2 与 26.3 两个版本的 WorldSeedLab JAR。
4. 启动客户端进入世界，确认按 `F9` 可以正常呼出工作台。

## 3. 常见问题排查

- **启动提示 Java 版本不足**：请在启动器设置中将游戏运行时切换为 JDK / JRE 25。
- **按键冲突**：可在 Minecraft「选项 → 控制 → 按键绑定」中的 `WorldSeedLab` 分类下重新绑定 `F8` 与 `F9`。
- **界面缩放过小或拥挤**：F9 工作台已适配常见分辨率与界面缩放比例，建议在标准界面尺寸（GUI Scale 2 或 3）下使用以获得最佳阅读体验。
