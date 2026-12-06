package io.github.fxjcangku.worldseedlab.client.ui;

import io.github.fxjcangku.worldseedlab.client.PlatformScreens;
import io.github.fxjcangku.worldseedlab.client.probe.AutoDesertFootprintController;
import io.github.fxjcangku.worldseedlab.client.probe.ClientStrataGradientProbe;
import io.github.fxjcangku.worldseedlab.client.probe.WorldProbeController;
import io.github.fxjcangku.worldseedlab.client.web.LocalLoopbackWebBridge;
import io.github.fxjcangku.worldseedlab.core.evidence.AgentForensicRecorder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Self-developed F9 Chinese visual command and structure pinning screen for Minecraft 26.2 and 26.3
 */
public final class WslCommandCenterScreen extends Screen {

    private static final String[] QUICK_PIN_LABELS = {
            "村庄", "神殿", "前哨站", "沉船", "传送门", "试炼", "古城", "堡垒", "末地城", "末地柱"
    };

    private final WorldProbeController probe;
    private final AutoDesertFootprintController automatic;
    private final ClientStrataGradientProbe strataProbe;
    private final LocalLoopbackWebBridge webBridge;
    private final AgentForensicRecorder forensicRecorder;

    private int activeCategory = 0;
    private String lastExecutionBanner = "按 F9 直接点击上方遗迹按钮即可打点 点击完成导出即可打包";

    private record CardSpec(
            int category,
            String badge,
            String commandSyntax,
            String desc,
            Supplier<String> liveState,
            int accentColor,
            Supplier<String> onTrigger
    ) {}

    public WslCommandCenterScreen(
            WorldProbeController probe,
            AutoDesertFootprintController automatic,
            ClientStrataGradientProbe strataProbe,
            LocalLoopbackWebBridge webBridge
    ) {
        this(probe, automatic, strataProbe, webBridge, null);
    }

    public WslCommandCenterScreen(
            WorldProbeController probe,
            AutoDesertFootprintController automatic,
            ClientStrataGradientProbe strataProbe,
            LocalLoopbackWebBridge webBridge,
            AgentForensicRecorder forensicRecorder
    ) {
        super(Component.literal("WorldSeedLab F9 中文取证中枢"));
        this.probe = probe;
        this.automatic = automatic;
        this.strataProbe = strataProbe;
        this.webBridge = webBridge;
        this.forensicRecorder = forensicRecorder;
    }

    private String triggerQuickPin(String label) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return "请先进入世界后再打点";
        if (forensicRecorder == null) return "取证记录器未挂载 请使用 /wsl 记 " + label;
        boolean sp = mc.hasSingleplayerServer();
        var optAcc = probe.mapAccess(mc);
        String dim = optAcc.map(WorldProbeController.MapAccess::dimension).orElse("unknown");
        String wf = optAcc.map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");

        if ("末地柱".equals(label)) {
            if (optAcc.isEmpty()) return "请先进入末地主岛";
            return strataProbe.scanEndPillarsIfLoaded(mc, optAcc.get())
                    .map(h -> forensicRecorder.recordEndPillars(wf, sp, h))
                    .orElse("请靠近末地主岛中心加载全部 10 根黑曜石柱后再点击末地柱");
        }
        String topBiome = probe.topBiomes(1).stream().findFirst().map(Map.Entry::getKey).orElse("unknown");
        return forensicRecorder.recordFieldStructurePin(
                label, dim, wf, sp,
                mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ(),
                topBiome
        );
    }

    private String triggerFullExport() {
        Minecraft mc = Minecraft.getInstance();
        if (forensicRecorder == null) return "请在聊天栏执行 /wsl 导出";
        boolean sp = mc.hasSingleplayerServer();
        String dim = probe.mapAccess(mc).map(WorldProbeController.MapAccess::dimension).orElse("unknown");
        String wf = probe.mapAccess(mc).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
        var cov = probe.coverageStats();
        String biomes = probe.topBiomes(12).stream()
                .map(e -> e.getKey() + ":" + e.getValue())
                .reduce((a, b) -> a + "," + b).orElse("");
        forensicRecorder.recordCoverageSnapshot(dim, wf, sp,
                cov.uniqueAcceptedChunks(), cov.uniqueMacroRegions(),
                cov.acceptedQuartSamples(), cov.abandonedUnloadedChunks(), cov.diskBackpressureCount(),
                strataProbe.totalSamplesCount(), biomes);

        int totalBatches = 0;
        for (var entry : strataProbe.allChannelSnapshots().entrySet()) {
            var ch = entry.getKey();
            totalBatches += forensicRecorder.recordStrataSamples(
                    ch.dimension(), wf, sp, ch.gradientId(), ch.anchorFullY(), ch.anchorZeroY(), entry.getValue()
            );
        }
        automatic.stop("面板一键完成导出");
        return "已封存 " + totalBatches + " 批多通道岩层 " + forensicRecorder.exportAgentBundle();
    }

    private List<CardSpec> buildCatalog() {
        Minecraft mc = Minecraft.getInstance();
        return List.of(
                new CardSpec(1, "一键开跑", "/wsl 开始 或 /wsl ks",
                        "开启跑图录制 自动扫描建筑 后台静默同采基岩与裸露深板岩",
                        () -> probe.active() ? "采集中 已记 " + (forensicRecorder == null ? 0 : forensicRecorder.pinnedCount()) + " 处" : "待命",
                        GlassUiV2.ACCENT_MINT,
                        () -> {
                            if (forensicRecorder != null && !forensicRecorder.isRecording()) {
                                String dim = probe.mapAccess(mc).map(WorldProbeController.MapAccess::dimension).orElse("unknown");
                                String wf = probe.mapAccess(mc).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
                                forensicRecorder.start(mc.hasSingleplayerServer(), dim, wf);
                            }
                            probe.setStructureScanning(true);
                            probe.mapAccess(mc).ifPresent(acc -> strataProbe.autoTickSample(mc, acc));
                            return probe.active() ? automatic.stop("面板手动暂停") : automatic.start(mc);
                        }),
                new CardSpec(1, "完成导出", "/wsl 导出 或 /wsl dc",
                        "封存全维度基岩 深板岩 黑曜石柱与遗迹坐标 一键生成脱敏破译包",
                        () -> forensicRecorder == null ? "就绪" : ("事件 " + forensicRecorder.bufferedCount() + " 条"),
                        GlassUiV2.ACCENT_CYAN,
                        this::triggerFullExport),
                new CardSpec(2, "智能采样", "/wsl 采样 或 /wsl cy",
                        "一键同时采满基岩与洞穴裸露深板岩 多维度互不覆盖",
                        () -> "累计 " + strataProbe.totalSamplesCount() + " 点 " + strataProbe.allChannelSnapshots().size() + " 通道",
                        GlassUiV2.ACCENT_AMBER,
                        () -> probe.mapAccess(mc)
                                .map(acc -> strataProbe.smartSampleAroundPlayer(mc, acc))
                                .orElse("请先进入世界")),
                new CardSpec(3, "实时副屏", "/wsl 副屏 或 /wsl fp",
                        "启停本机浏览器液态玻璃三维度实时交互大地图",
                        () -> webBridge.url().isEmpty() ? "未启动" : "本机运行中",
                        GlassUiV2.ACCENT_MINT,
                        () -> {
                            if (webBridge.url().isEmpty()) {
                                webBridge.updateAccessSnapshot(probe.mapAccess(mc));
                                return webBridge.start(28765);
                            }
                            return webBridge.stop();
                        }),
                new CardSpec(3, "观测地图", "/wsl 地图 或 /wsl dt",
                        "打开游戏内真实已探索三维度群系与地表高度视口",
                        () -> "已录 " + probe.writtenChunks() + " 区块",
                        GlassUiV2.ACCENT_CYAN,
                        () -> {
                            PlatformScreens.openMap(mc, probe);
                            return "已切换至游戏内真实观测地图";
                        }),
                new CardSpec(2, "切换周目", "/wsl 纪元 或 /wsl jy",
                        "服务器换周目或切子服时一键新建隔离档案防串档",
                        () -> "隔离保护已启用",
                        GlassUiV2.ACCENT_ROSE,
                        () -> {
                            strataProbe.clear();
                            return probe.newWorldEpoch(mc);
                        })
        );
    }

    @Override
    protected void init() {
        clearWidgets();
        int panelW = Math.clamp(this.width - 40, 430, 900);
        int panelH = Math.clamp(this.height - 32, 320, 520);
        int px = (this.width - panelW) / 2;
        int py = (this.height - panelH) / 2;

        List<CardSpec> filtered = new ArrayList<>();
        for (CardSpec c : buildCatalog()) {
            if (activeCategory == 0 || c.category() == activeCategory) {
                filtered.add(c);
            }
        }

        addRenderableWidget(new CommandBackdrop(px, py, panelW, panelH, this.font, filtered));

        int pinX = px + 18;
        int pinY = py + 38;
        int maxBtnRight = px + panelW - 18;
        for (String label : QUICK_PIN_LABELS) {
            String btnText = "记 " + label;
            int bw = Math.max(42, this.font.width(btnText) + 12);
            if (pinX + bw > maxBtnRight) {
                break;
            }
            final String pinTarget = label;
            addRenderableWidget(Button.builder(Component.literal(btnText), btn -> {
                this.lastExecutionBanner = triggerQuickPin(pinTarget);
                this.init();
            }).bounds(pinX, pinY, bw, 18).build());
            pinX += bw + 4;
        }

        String[] tabs = {"全部功能", "跑图核心", "岩层周目", "地图副屏"};
        int tabX = px + 18;
        for (int i = 0; i < tabs.length; i++) {
            final int catIdx = i;
            int tw = 86;
            String title = (activeCategory == catIdx ? "当前 " : "") + tabs[catIdx];
            addRenderableWidget(Button.builder(Component.literal(title), btn -> {
                this.activeCategory = catIdx;
                this.init();
            }).bounds(tabX, py + 62, tw, 18).build());
            tabX += tw + 8;
        }

        addRenderableWidget(Button.builder(Component.literal("F8 总控台"), btn ->
                PlatformScreens.open(Minecraft.getInstance(), probe, automatic)
        ).bounds(px + panelW - 92, py + 12, 74, 18).build());

        int cols = panelW >= 680 ? 2 : 1;
        int gap = 12;
        int cardW = (panelW - 36 - (cols - 1) * gap) / cols;
        int cardH = 60;
        int startY = py + 88;

        for (int idx = 0; idx < filtered.size(); idx++) {
            int col = idx % cols;
            int row = idx / cols;
            int cx = px + 18 + col * (cardW + gap);
            int cy = startY + row * (cardH + 8);
            if (cy + cardH > py + panelH - 36) break;

            CardSpec spec = filtered.get(idx);
            addRenderableWidget(Button.builder(Component.literal("一键执行"), btn -> {
                this.lastExecutionBanner = spec.onTrigger().get();
                this.init();
            }).bounds(cx + cardW - 72, cy + 34, 62, 18).build());
        }
    }

    private final class CommandBackdrop extends AbstractWidget {
        private final int px, py, pw, ph;
        private final Font textFont;
        private final List<CardSpec> cards;

        private CommandBackdrop(int px, int py, int pw, int ph, Font textFont, List<CardSpec> cards) {
            super(0, 0, WslCommandCenterScreen.this.width, WslCommandCenterScreen.this.height, Component.empty());
            this.px = px; this.py = py; this.pw = pw; this.ph = ph;
            this.textFont = textFont;
            this.cards = cards;
            this.active = false;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
            g.fillGradient(0, 0, this.width, this.height, 0xB8040812, 0xD402050B);

            GlassUiV2.auroraPanel(g, px, py, pw, ph, GlassUiV2.ACCENT_CYAN, true);
            g.text(textFont, "WorldSeedLab F9 中文取证与遗迹秒记面板", px + 18, py + 15, GlassUiV2.TEXT_PRIMARY, false);

            int cols = pw >= 680 ? 2 : 1;
            int gap = 12;
            int cardW = (pw - 36 - (cols - 1) * gap) / cols;
            int cardH = 60;
            int startY = py + 88;

            for (int idx = 0; idx < cards.size(); idx++) {
                int col = idx % cols;
                int row = idx / cols;
                int cx = px + 18 + col * (cardW + gap);
                int cy = startY + row * (cardH + 8);
                if (cy + cardH > py + ph - 36) break;

                CardSpec c = cards.get(idx);
                GlassUiV2.auroraPanel(g, cx, cy, cardW, cardH, c.accentColor(), false);
                GlassUiV2.pill(g, textFont, cx + 10, cy + 7, c.badge(), c.accentColor());
                g.text(textFont, c.commandSyntax(), cx + 72, cy + 10, GlassUiV2.TEXT_PRIMARY, false);
                g.text(textFont, GlassUiV2.compact(c.desc(), (cardW - 20) / 6), cx + 10, cy + 25, GlassUiV2.TEXT_MUTED, false);
                g.text(textFont, "状态 " + c.liveState().get(), cx + 10, cy + 40, c.accentColor(), false);
            }

            GlassUiV2.auroraPanel(g, px + 18, py + ph - 30, pw - 36, 20, GlassUiV2.ACCENT_MINT, false);
            g.text(textFont, GlassUiV2.compact(lastExecutionBanner, (pw - 56) / 6), px + 26, py + ph - 24, GlassUiV2.ACCENT_MINT, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {}
    }
}
