# P48 三维全自定义地形服务器破译方案与灵动实时地图双端架构（仅面向 MC 26.2 / 26.3）

## 1. 核心宗旨（Project Charter）
`WorldSeedLab` 的核心使命不是复刻传统原版世界种子破解器，而是**专攻主世界（Overworld）、下界（Nether）、末地（The End）均已被数据包或服务端重写为自定义地形的主流多人服务器**（如 Terralith、Tectonic、Incendium、Nullscape、自定义 NoiseGeneratorSettings、修改结构 Salt 或开启 Paper 种子混淆），且**仅支持 Minecraft Java `26.2` 与 `26.3`**。

## 2. 四大跨自定义地形引擎不变量（`CustomWorldgenSeedCracker.java` / `wsl_p48_custom_worldgen_suite.py`）
1. **未知网格与未知 Salt 盲解卷积（全维度通用）**：
   - 从观测遗迹坐标通过禁区空隙似然自动反推数据包未知的 `(spacing, separation)`。
   - 利用 `(worldSeed48 + customSalt) mod 2^48 = effectiveSeed48` 先恢复有效键，再通过跨结构差值 `K_A - K_B = salt_A - salt_B` 匹配数据包预设或直接预测同类自定义遗迹。
2. **零 JSON 自定义群系 6D 气候超盒对数体积盲聚类（主世界 / 下界）**：
   - 无需获取服务端私有群系 JSON 文件，利用同名自定义群系在真实 `high16` 种子下的 6D 气候轴方差坍缩（MDL 压缩比峰值 `> 8σ`）直接盲破高 16 位。
3. **Xoroshiro128++ 位置随机数基岩与深板岩梯度针（主世界 `y=-60` / 下界 `y=123, y=4`）**：
   - 完全独立于地表高度与自定义群系，精确复刻 `Stafford13 + MD5(gradientId)`，并通过留出集自动证伪平坦基岩插件。
4. **末地 `TRIANGULAR` 三角分布末地城与虚空环几何（末地 Nullscape 等）**：
   - 精确建模 4 次 LCG 抽样的 `(nextInt(9) + nextInt(9)) / 2` 三角偏移。

## 3. 灵动实时地图双端 UI 架构
- **游戏内 Fabric 26.2 / 26.3 原生层**：`FluidMapViewportController.java` 配合原生 Blaze3D `DynamicTexture (NativeImage)` 异步脏瓦片队列（规避第三方 `owo-lib` 在 26.3 的适配滞后与 26.2 按键事件断触问题）。
- **本机液态玻璃网页工作台**：`ui/worldseedlab-live-workbench.html`，可通过 Java 25 标准库 `HttpServer` 绑定 `127.0.0.1` 实时推送区块流（零外部网络请求）。
