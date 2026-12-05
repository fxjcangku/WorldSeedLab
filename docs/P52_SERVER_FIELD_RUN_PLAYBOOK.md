# WorldSeedLab P52：今晚进服跑图实战取证速查手册（仅支持 MC 26.2 / 26.3）

> 专为**多人自定义地形服务器首次进服摸底与录包破译**设计：只需 4 条 `/wsl field` 指令，跑完导出的 `.jsonl` + `.md` 文件完全脱敏（绝不含服务器 IP、游戏 ID、系统路径与 `identity.key`），发回对话框或运行 `python3 scripts/solve_server_field_run.py` 即可全自动解算！

## 一、进服跑图黄金四步（全程纯客户端只读，零违规发包）

1. **一进服先敲**：
   ```text
   /wsl field start
   ```
   自动同时打开：AI 智体黑匣子录制（1024 条缓冲）+ 区块三维自定义群系增量采样 + 贝叶斯建筑材料扫描。如果想开双屏看实时地形，顺手再敲一句 `/wsl web on`。

2. **跑图遇到遗迹/自定义建筑中心时敲**：
   ```text
   /wsl field mark 村庄
   /wsl field mark 试炼密室
   /wsl field mark 下界堡垒
   /wsl field mark 疑似自定义浮空塔
   ```
   - **关键技巧**：**同一种建筑尽量打点 8～10 处**（不同方向多飞几个区域）！
   - 哪怕服主在 `spigot.yml` 里把旧版村庄/神殿的 `salt` 改了，很多服主经常忘了改 **`试炼密室 (trial_chambers)`**、**`古迹废墟 (trail_ruins)`** 或 **`远古城市 (ancient_cities)`**！同时录 2 种以上建筑，我们的 P52 `Salt-Delta` 引擎能自动交叉对账、揪出被改盐的项并剥离出真 `worldSeed48`！
   - 遇到奇怪地形特征（比如平坦基岩、特殊维度传送门）可随时敲 `/wsl trace note <现象描述>`。

3. **下潜到基岩过渡层时敲 1～2 次**：
   - **主世界**：下到 `Y = -60` 附近（如果在 Tectonic 等扩展高度服，下到世界最低层上方 4 格 `minY + 4`），敲：
     ```text
     /wsl field bedrock
     ```
   - **下界**：到下界顶板 `Y = 123` 附近或底板 `Y = 4` 附近，换两个相距 50 格的位置各敲一次 `/wsl field bedrock`（自动采满最多 320 个四层原生围岩守卫点，自动跳过洞穴空气、岩浆与黑曜石）。

4. **跑完准备下线前敲**：
   ```text
   /wsl field finish
   ```
   一键封存当前维度群系画像与全部基岩批次，在 `.minecraft/config/worldseedlab/agent-traces/` 目录下生成：
   - `wsl-agent-brief-<时间戳>.md`
   - `wsl-agent-trace-<时间戳>.jsonl`

## 二、可选大招：遇到已知开源数据包服怎么一键提取全部自定义 Salt？

如果进服按 `F3`（或执行 `/wsl intel`）看到群系/建筑前缀是 `terralith:`、`incendium:`、`nova_structures:`（Dungeons and Taverns）、`towns_and_towers:`、`structory:` 等公开包：
- 直接去 Modrinth 下载同款 `.zip` 数据包或 `.jar` 模组，丢进 `.minecraft/config/worldseedlab/preset-packs/` 目录（或传给 `solve_server_field_run.py --presets-dir`）；
- `CustomDatapackPresetCatalog` 会自动扫描压缩包内的 `data/*/worldgen/structure_set/*.json`，无需手动查表即可全自动完成跨结构解盐！
