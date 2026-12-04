package io.github.fxjcangku.worldseedlab.client.ui;

import io.github.fxjcangku.worldseedlab.client.probe.AutoDesertFootprintController;
import io.github.fxjcangku.worldseedlab.client.probe.WorldProbeController;
import io.github.fxjcangku.worldseedlab.core.map.MapLayer;
import io.github.fxjcangku.worldseedlab.core.map.MapPalette;
import io.github.fxjcangku.worldseedlab.core.map.MapQuery;
import io.github.fxjcangku.worldseedlab.core.map.MapView;
import io.github.fxjcangku.worldseedlab.core.map.ObservedMapLoader;
import io.github.fxjcangku.worldseedlab.core.probe.ProbeSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * WorldSeedLab · Lumina Studio 三栏曜石极光研究工作台。
 */
public final class GlassDashboard extends Screen {
    enum Page {
        MAP("◈ 探索海图", "只读浏览实测地表、群系切片与结构标记"),
        EVIDENCE("❖ 取证遥测", "监控多维探针进度、群系谱系与16类结构线索"),
        RESEARCH("⚡ 推算中枢", "双引擎(Z3+纯Java位剪枝)异步种子恢复工作台"),
        SETTINGS("⚙ 采样精调", "调节本机只读采样半径、步长、预算与剖面档位");

        final String title;
        final String subtitle;

        Page(String title, String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private static final AsyncSeedWorkbench WORKBENCH = new AsyncSeedWorkbench();

    private final WorldProbeController controller;
    private final AutoDesertFootprintController automatic;
    private final List<GlassAction> settingsActions = new ArrayList<>();
    private final LuminaLayout.SpringFloat navSpringY = new LuminaLayout.SpringFloat(20f);
    private final LuminaLayout.SpringFloat progressSpring = new LuminaLayout.SpringFloat(12f);
    private long lastRenderNanos = System.nanoTime();

    private PanelViewport viewport;
    private LuminaLayout.Rect railRect;
    private LuminaLayout.Rect stageRect;
    private LuminaLayout.Rect inspectorRect;
    private boolean showInspector;

    private Page page = Page.MAP;
    private MapLayer layer = MapLayer.SURFACE_COLOR;
    private ObservedMapLoader loader;
    private WorldProbeController.MapAccess access;
    private Object openedLevel;

    private int centerX;
    private int centerZ;
    private int selectedY = 64;
    private int zoom = 8;
    private int mapX, mapY, mapW, mapH;
    private long observedRevision = -1L;
    private long nextRefresh;
    private String hoveredDetail = "拖动平移 · 滚轮缩放";

    public GlassDashboard(WorldProbeController controller, AutoDesertFootprintController automatic) {
        super(Component.literal("WorldSeedLab · 世界研究工作台"));
        this.controller = controller;
        this.automatic = automatic;
    }

    @Override
    protected void init() {
        viewport = PanelViewport.fit(width, height);
        settingsActions.clear();

        showInspector = viewport.width() >= 760;
        LuminaLayout.FlexBox rootColumns = LuminaLayout.FlexBox.row().gap(10);
        rootColumns.addFixed(166);
        rootColumns.addGrow(1f);
        if (showInspector) {
            rootColumns.addFixed(188);
        }
        List<LuminaLayout.Rect> cols = rootColumns.compute(
                new LuminaLayout.Rect(0, 0, viewport.width(), viewport.height()));
        railRect = cols.get(0);
        stageRect = cols.get(1);
        inspectorRect = showInspector ? cols.get(2) : new LuminaLayout.Rect(0, 0, 0, 0);

        if (loader == null) loader = new ObservedMapLoader();
        Minecraft client = Minecraft.getInstance();
        var next = controller.mapAccess(client).orElse(null);
        if (next != null && (access == null || !access.folder().equals(next.folder()))) {
            centerX = next.x();
            centerZ = next.z();
            selectedY = next.y();
        }
        access = next;
        selectedY = clampAltitude(selectedY);
        openedLevel = client.level;

        addRenderableWidget(new StudioBackdrop());

        int navStartY = railRect.y() + 82;
        Page[] pages = Page.values();
        for (int i = 0; i < pages.length; i++) {
            Page item = pages[i];
            int itemY = navStartY + i * 36;
            button(railRect.x() + 10, itemY, railRect.w() - 20, 30,
                    () -> item.title, () -> changePage(item), item == page).asNavRail();
        }
        navSpringY.snap(navStartY + page.ordinal() * 36);

        button(railRect.x() + 10, railRect.bottom() - 78, railRect.w() - 20, 30,
                () -> automatic.running() ? "■ 停止联合取证" : "▶ 开始联合取证",
                this::toggleAutomatic, true);
        button(railRect.x() + 10, railRect.bottom() - 42, railRect.w() - 20, 28,
                () -> "导出研究报告", controller::exportReport, false);

        button(stageRect.right() - 40, stageRect.y() + 12, 28, 28, () -> "×", this::onClose, false);

        switch (page) {
            case MAP -> createMapStage();
            case EVIDENCE -> createEvidenceStage();
            case RESEARCH -> createResearchStage();
            case SETTINGS -> createSettingsStage();
        }
        updateSettingsAvailability();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
        extractBlurredBackground(g);
    }

    private void changePage(Page target) {
        if (target == page) return;
        page = target;
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        init();
    }

    private void toggleAutomatic() {
        if (automatic.running()) {
            automatic.stop("用户通过面板停止联合取证，已接受文件继续落盘");
        } else {
            automatic.start(Minecraft.getInstance());
        }
        updateSettingsAvailability();
    }

    private void createMapStage() {
        LuminaLayout.Rect body = stageBodyRect();
        List<LuminaLayout.Rect> layerTabs = LuminaLayout.FlexBox.row().gap(6)
                .addGrow(1f).addGrow(1f).addGrow(1f).addGrow(1f)
                .compute(new LuminaLayout.Rect(body.x(), body.y(), body.w(), 26));
        MapLayer[] layers = MapLayer.values();
        for (int i = 0; i < layers.length; i++) {
            MapLayer candidate = layers[i];
            LuminaLayout.Rect r = layerTabs.get(i);
            button(r.x(), r.y(), r.w(), r.h(), candidate::label,
                    () -> { layer = candidate; rebuild(); }, layer == candidate).asTab();
        }

        mapX = body.x();
        mapY = body.y() + 34;
        mapW = body.w();
        mapH = Math.max(120, body.h() - 72);
        addRenderableWidget(new MapCanvas());

        int ctrlY = body.bottom() - 28;
        button(body.x(), ctrlY, 74, 26, () -> "回到玩家", this::recenter, false);
        button(body.x() + 80, ctrlY, 74, 26, () -> "刷新地图", this::requestMap, false);
        button(body.x() + 162, ctrlY, 26, 26, () -> "-", () -> zoom(-1), false);
        button(body.x() + 258, ctrlY, 26, 26, () -> "+", () -> zoom(1), false);
        button(body.x() + 290, ctrlY, 56, 26, () -> "重置", () -> {
            zoom = 8;
            selectedY = clampAltitude(access == null ? 64 : access.y());
            recenter();
        }, false);

        if (layer == MapLayer.ALTITUDE_BIOME) {
            button(body.right() - 122, ctrlY, 28, 26, () -> "Y-", () -> altitude(-16), false);
            button(body.right() - 28, ctrlY, 28, 26, () -> "Y+", () -> altitude(16), false);
        }
        requestMap();
    }

    private void createEvidenceStage() {
        LuminaLayout.Rect body = stageBodyRect();
        int btnY = body.bottom() - 30;
        button(body.x(), btnY, 168, 28,
                () -> controller.active() ? "停止基础采集" : "仅采集群系与地形", () -> {
                    if (automatic.running()) automatic.stop("用户通过概览停止联合采集");
                    else if (controller.active()) controller.stop("用户通过概览停止基础采集");
                    else controller.start(Minecraft.getInstance());
                }, controller.active());
        button(body.x() + 176, btnY, 176, 28,
                () -> controller.structureScanEnabled() ? "16类结构侦测：已开启" : "16类结构侦测：已关闭",
                () -> controller.setStructureScanning(!controller.structureScanEnabled()),
                controller.structureScanEnabled());
    }

    private void createResearchStage() {
        LuminaLayout.Rect body = stageBodyRect();
        int btnY = body.bottom() - 30;
        List<LuminaLayout.Rect> bar = LuminaLayout.FlexBox.row().gap(6)
                .addGrow(1.25f)
                .addGrow(1.15f)
                .addFixed(122)
                .addFixed(62)
                .compute(new LuminaLayout.Rect(body.x(), btnY, body.w(), 28));

        button(bar.get(0).x(), bar.get(0).y(), bar.get(0).w(), bar.get(0).h(),
                () -> WORKBENCH.engineMode().label(), WORKBENCH::cycleEngineMode, false);
        button(bar.get(1).x(), bar.get(1).y(), bar.get(1).w(), bar.get(1).h(),
                () -> WORKBENCH.saltMode().label(), WORKBENCH::cycleSaltMode, false);
        button(bar.get(2).x(), bar.get(2).y(), bar.get(2).w(), bar.get(2).h(),
                () -> WORKBENCH.isRunning() ? "■ 中止推算" : "▶ 启动推算",
                () -> {
                    if (WORKBENCH.isRunning()) {
                        WORKBENCH.cancel();
                    } else {
                        WORKBENCH.startAsync(access == null ? null : access.folder(), controller.gameVersion());
                    }
                }, true);
        button(bar.get(3).x(), bar.get(3).y(), bar.get(3).w(), bar.get(3).h(),
                () -> "清空", WORKBENCH::clear, false);
    }

    private void createSettingsStage() {
        LuminaLayout.Rect body = stageBodyRect();
        int startY = body.y() + 40;
        int rowGap = 58;
        int ctrlRight = body.right() - 12;

        for (int row = 0; row < 3; row++) {
            int field = row;
            int y = startY + row * rowGap + 12;
            settingsActions.add(button(ctrlRight - 178, y, 28, 26,
                    () -> "-", () -> adjustSetting(field, -1), false));
            settingsActions.add(button(ctrlRight - 88, y, 28, 26,
                    () -> "+", () -> adjustSetting(field, 1), false));
            settingsActions.add(button(ctrlRight - 52, y, 52, 26,
                    () -> "重置", () -> resetSetting(field), false));
        }

        int detailY = startY + 3 * rowGap + 12;
        settingsActions.add(button(ctrlRight - 178, detailY, 118, 26,
                () -> controller.settings().detailMode().chineseLabel(),
                () -> updateSettings(controller.settings().nextDetailMode()), false));
        settingsActions.add(button(ctrlRight - 52, detailY, 52, 26, () -> "重置", () -> {
            var s = controller.settings();
            updateSettings(new ProbeSettings(
                    s.radiusChunks(), s.verticalStride(), s.samplesPerTick(), ProbeSettings.DEFAULT.detailMode()));
        }, false));

        settingsActions.add(button(body.x(), body.bottom() - 30, 168, 28,
                () -> "恢复全部采集设置", () -> updateSettings(ProbeSettings.DEFAULT), false));
    }

    private LuminaLayout.Rect stageBodyRect() {
        return new LuminaLayout.Rect(
                stageRect.x() + 16, stageRect.y() + 60,
                stageRect.w() - 32, stageRect.h() - 74);
    }

    private void adjustSetting(int field, int direction) {
        var s = controller.settings();
        updateSettings(switch (field) {
            case 0 -> s.withRadius(Math.clamp(s.radiusChunks() + direction, 1, 6));
            case 1 -> new ProbeSettings(
                    s.radiusChunks(),
                    Math.clamp(direction > 0 ? s.verticalStride() * 2 : s.verticalStride() / 2, 4, 16),
                    s.samplesPerTick(), s.detailMode());
            default -> new ProbeSettings(
                    s.radiusChunks(), s.verticalStride(),
                    Math.clamp(s.samplesPerTick() + direction * 32, 32, 256), s.detailMode());
        });
    }

    private void resetSetting(int field) {
        var s = controller.settings();
        var d = ProbeSettings.DEFAULT;
        updateSettings(new ProbeSettings(
                field == 0 ? d.radiusChunks() : s.radiusChunks(),
                field == 1 ? d.verticalStride() : s.verticalStride(),
                field == 2 ? d.samplesPerTick() : s.samplesPerTick(),
                s.detailMode()));
    }

    private void updateSettings(ProbeSettings next) {
        controller.changeSettings(next);
        updateSettingsAvailability();
    }

    private int pendingWrites() {
        return controller.pendingWrites() + automatic.pendingFiles();
    }

    private void updateSettingsAvailability() {
        boolean unlocked = !controller.active() && !automatic.running() && pendingWrites() == 0;
        for (GlassAction action : settingsActions) {
            action.active = unlocked;
        }
    }

    private GlassAction button(int x, int y, int w, int h,
                               Supplier<String> title, Runnable callback, boolean primary) {
        return addRenderableWidget(new GlassAction(
                viewport.screenX(x), viewport.screenY(y),
                w, h, font, title, callback, primary, viewport.scale()));
    }

    private MapQuery mapQuery() {
        return new MapQuery(
                centerX, centerZ,
                Math.max(1, Math.min(128, mapW / zoom)),
                Math.max(1, Math.min(96, mapH / zoom)),
                layer, clampAltitude(selectedY), controller.gameVersion());
    }

    private int clampAltitude(int y) {
        return Math.clamp(y,
                access == null ? -4096 : Math.max(-4096, access.minY()),
                access == null ? 8192 : Math.min(8192, access.maxYExclusive() - 1));
    }

    private void requestMap() {
        if (access != null && loader != null && page == Page.MAP) {
            loader.request(access.folder(), mapQuery());
        }
        nextRefresh = System.nanoTime() + 2_000_000_000L;
    }

    private void pan(int x, int z) {
        centerX = (int) Math.clamp((long) centerX + x, -30_000_000, 30_000_000);
        centerZ = (int) Math.clamp((long) centerZ + z, -30_000_000, 30_000_000);
        requestMap();
    }

    private void zoom(int delta) {
        zoom = Math.clamp(zoom + delta * 4, 8, 32);
        requestMap();
    }

    private void altitude(int delta) {
        if (access != null) {
            selectedY = clampAltitude(selectedY + delta);
            requestMap();
        }
    }

    private void recenter() {
        if (access == null) return;
        var client = Minecraft.getInstance();
        centerX = client.level == openedLevel && client.player != null
                ? client.player.blockPosition().getX() : access.x();
        centerZ = client.level == openedLevel && client.player != null
                ? client.player.blockPosition().getZ() : access.z();
        requestMap();
    }

    @Override
    public void tick() {
        updateSettingsAvailability();
        if (Minecraft.getInstance().level != openedLevel) {
            if (loader != null) loader.close();
            loader = null;
            access = null;
            rebuild();
            return;
        }
        long revision = controller.writtenSamples() + controller.terrainChunksWritten()
                + controller.writtenManualMarks() + controller.surfaceChunksWritten();
        if (page == Page.MAP && access != null && loader != null && revision != observedRevision
                && System.nanoTime() >= nextRefresh && !loader.result().loading()) {
            observedRevision = revision;
            requestMap();
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void removed() {
        if (loader != null) {
            loader.close();
            loader = null;
        }
    }

    private void line(GuiGraphicsExtractor g, String text, int x, int y, int w, int color) {
        GlassUi.text(g, font, text, x, y, w, color);
    }

    private int paragraph(GuiGraphicsExtractor g, String text, int x, int y, int w, int color, int maxLines) {
        return GlassUi.wrap(g, font, text, x, y, w, color, maxLines);
    }

    private static String friendlyDimension(String id) {
        if (id == null) return "未进入维度";
        return switch (id) {
            case "minecraft:overworld" -> "主世界 Overworld";
            case "minecraft:the_nether" -> "下界 Nether";
            case "minecraft:the_end" -> "末地 The End";
            default -> id;
        };
    }

    private final class StudioBackdrop extends AbstractWidget {
        StudioBackdrop() {
            super(0, 0, GlassDashboard.this.width, GlassDashboard.this.height, Component.empty());
            active = false;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            long now = System.nanoTime();
            float dt = (now - lastRenderNanos) * 1e-9f;
            lastRenderNanos = now;

            g.fill(0, 0, GlassDashboard.this.width, GlassDashboard.this.height, 0x6A040711);

            g.pose().pushMatrix();
            try {
                g.pose().translate(viewport.x(), viewport.y());
                g.pose().scale(viewport.scale(), viewport.scale());

                drawLeftRail(g, dt);
                drawMainStage(g, dt);
                if (showInspector) {
                    drawRightInspector(g);
                }
            } finally {
                g.pose().popMatrix();
            }
        }

        private void drawLeftRail(GuiGraphicsExtractor g, float dt) {
            GlassUi.studioPanel(g, railRect.x(), railRect.y(), railRect.w(), railRect.h(),
                    12, GlassUi.BG_RAIL, GlassUi.BORDER_GLASS, true);

            int bx = railRect.x() + 14;
            GlassUi.title(g, font, "WorldSeedLab", bx, railRect.y() + 14, GlassUi.TEXT);
            GlassUi.pill(g, font, "STUDIO " + controller.gameVersion(),
                    bx, railRect.y() + 44, 18, GlassUi.CYAN);
            g.fill(railRect.x() + 12, railRect.y() + 72, railRect.right() - 12, railRect.y() + 73, GlassUi.LINE);

            float targetY = (railRect.y() + 82) + page.ordinal() * 36f;
            int animY = Math.round(navSpringY.update(targetY, dt));
            GlassUi.rounded(g, railRect.x() + 10, animY, railRect.w() - 20, 30, 8, 0x360EA5E9);
            GlassUi.outline(g, railRect.x() + 10, animY, railRect.w() - 20, 30, 8, 0x687DD3FC);
            GlassUi.rounded(g, railRect.x() + 10, animY + 6, 3, 18, 1, GlassUi.MINT);

            int scopeY = railRect.bottom() - 148;
            if (scopeY > railRect.y() + 232) {
                GlassUi.well(g, railRect.x() + 10, scopeY, railRect.w() - 20, 60, 8);
                boolean live = automatic.running() || controller.active();
                GlassUi.statusDot(g, railRect.x() + 20, scopeY + 15, live ? GlassUi.MINT : GlassUi.AMBER, live);
                line(g, live ? "探针采集中" : "探针待机中",
                        railRect.x() + 30, scopeY + 7, railRect.w() - 44, live ? GlassUi.MINT : GlassUi.MUTED);
                line(g, access == null ? "未挂载世界" : friendlyDimension(access.dimension()),
                        railRect.x() + 16, scopeY + 26, railRect.w() - 32, GlassUi.TEXT);
                line(g, "待落盘队列: " + pendingWrites(),
                        railRect.x() + 16, scopeY + 42, railRect.w() - 32, GlassUi.MUTED);
            }
        }

        private void drawMainStage(GuiGraphicsExtractor g, float dt) {
            GlassUi.studioPanel(g, stageRect.x(), stageRect.y(), stageRect.w(), stageRect.h(),
                    12, GlassUi.BG_STUDIO, GlassUi.BORDER_GLASS, true);

            int hx = stageRect.x() + 18;
            line(g, page.title, hx, stageRect.y() + 12, 220, GlassUi.TEXT);
            line(g, page.subtitle, hx, stageRect.y() + 30, Math.max(120, stageRect.w() - 250), GlassUi.MUTED);

            int pillRight = stageRect.right() - 50;
            String ioTag = "神殿轮廓 " + automatic.persistedFootprints();
            int pw1 = GlassUi.width(font, ioTag) + 16;
            if (pillRight - pw1 > hx + 190) {
                GlassUi.pill(g, font, ioTag, pillRight - pw1, stageRect.y() + 17, 20, GlassUi.MINT);
            }
            g.fill(stageRect.x() + 16, stageRect.y() + 52, stageRect.right() - 16, stageRect.y() + 53, GlassUi.LINE);

            LuminaLayout.Rect body = stageBodyRect();
            switch (page) {
                case MAP -> drawMapFooter(g, body);
                case EVIDENCE -> drawEvidenceStage(g, body);
                case RESEARCH -> drawResearchStage(g, body, dt);
                case SETTINGS -> drawSettingsStage(g, body);
            }
        }

        private void drawMapFooter(GuiGraphicsExtractor g, LuminaLayout.Rect body) {
            int ctrlY = body.bottom() - 28;
            String scaleText = (zoom / 4) + " px/格";
            line(g, scaleText, body.x() + 193, ctrlY + 5, 62, GlassUi.CYAN);
            if (layer == MapLayer.ALTITUDE_BIOME) {
                line(g, "Y=" + selectedY, body.right() - 90, ctrlY + 5, 60, GlassUi.AMBER);
            } else {
                line(g, "北 ↑", body.right() - 38, ctrlY + 5, 38, GlassUi.MUTED);
            }
        }

        private void drawEvidenceStage(GuiGraphicsExtractor g, LuminaLayout.Rect body) {
            List<LuminaLayout.Rect> kpis = LuminaLayout.FlexBox.row().gap(8)
                    .addGrow(1f).addGrow(1f).addGrow(1f).addGrow(1f)
                    .compute(new LuminaLayout.Rect(body.x(), body.y(), body.w(), 68));
            drawKpiCard(g, kpis.get(0), "地表地图区块", String.valueOf(controller.surfaceChunksWritten()),
                    "逐方块真彩归档", GlassUi.CYAN);
            drawKpiCard(g, kpis.get(1), "三维群系样本", String.valueOf(controller.writtenSamples()),
                    "已采观察 " + controller.observedSamples(), GlassUi.MINT);
            drawKpiCard(g, kpis.get(2), "材料特征候选", String.valueOf(controller.structureCandidateGroups()),
                    "16类指纹+防误报", GlassUi.AMBER);
            drawKpiCard(g, kpis.get(3), "神殿完整轮廓", String.valueOf(automatic.persistedFootprints()),
                    "地形区块 " + controller.terrainChunksWritten(), GlassUi.VIOLET);

            int chartY = body.y() + 78;
            int chartH = Math.max(90, body.h() - 118);
            GlassUi.card(g, body.x(), chartY, body.w(), chartH, GlassUi.CYAN);
            line(g, "已观测群系频谱分布 (Top Biomes)", body.x() + 14, chartY + 10, body.w() - 140, GlassUi.TEXT);
            GlassUi.pill(g, font, "手动标记 " + controller.writtenManualMarks(),
                    body.right() - 108, chartY + 9, 18, GlassUi.MUTED);

            List<Map.Entry<String, Long>> top = controller.topBiomes(5);
            if (top.isEmpty()) {
                line(g, "暂无已落盘群系样本。点击左下角「开始联合取证」或下方「仅采集群系与地形」开始记录。",
                        body.x() + 14, chartY + 42, body.w() - 28, GlassUi.MUTED);
            } else {
                long maxVal = Math.max(1L, top.getFirst().getValue());
                int rowY = chartY + 34;
                int rowStep = Math.min(24, Math.max(18, (chartH - 40) / Math.max(1, top.size())));
                for (var entry : top) {
                    if (rowY + 16 > chartY + chartH - 4) break;
                    int swatch = MapPalette.biome(entry.getKey());
                    GlassUi.rounded(g, body.x() + 14, rowY + 4, 10, 10, 3, swatch);
                    String name = entry.getKey().replace("minecraft:", "");
                    line(g, name, body.x() + 30, rowY, 130, GlassUi.TEXT);
                    int barX = body.x() + 168;
                    int barW = Math.max(40, body.w() - 252);
                    float ratio = (float) entry.getValue() / (float) maxVal;
                    GlassUi.progressBar(g, barX, rowY + 5, barW, 8, ratio, swatch, GlassUi.CYAN);
                    line(g, String.valueOf(entry.getValue()), barX + barW + 10, rowY, 64, GlassUi.MUTED);
                    rowY += rowStep;
                }
            }
        }

        private void drawResearchStage(GuiGraphicsExtractor g, LuminaLayout.Rect body, float dt) {
            AsyncSeedWorkbench.Snapshot snap = WORKBENCH.snapshot();
            int footprints = Math.max(automatic.persistedFootprints(), snap.footprintSites());

            List<LuminaLayout.Rect> steps = LuminaLayout.FlexBox.row().gap(8)
                    .addGrow(1f).addGrow(1f).addGrow(1f)
                    .compute(new LuminaLayout.Rect(body.x(), body.y(), body.w(), 62));

            drawStepCard(g, steps.get(0), "01 几何与基岩证据",
                    "已存轮廓: " + footprints + " (需≥3区域)",
                    footprints >= 3 ? GlassUi.MINT : GlassUi.AMBER);
            drawStepCard(g, steps.get(1), "02 低48位双引擎",
                    "Z3符号 + 纯Java位剪枝", GlassUi.CYAN);
            drawStepCard(g, steps.get(2), "03 高16位群系复核",
                    "65,536枚举 · 禁挖矿预测", GlassUi.VIOLET);

            int consoleY = body.y() + 72;
            int consoleH = Math.max(100, body.h() - 112);
            int accent = switch (snap.state()) {
                case RUNNING -> GlassUi.CYAN;
                case COMPLETED -> GlassUi.MINT;
                case BLOCKED, CANCELLED -> GlassUi.AMBER;
                case FAILED -> GlassUi.ROSE;
                case IDLE -> GlassUi.MUTED;
            };
            GlassUi.card(g, body.x(), consoleY, body.w(), consoleH, accent);

            GlassUi.statusDot(g, body.x() + 18, consoleY + 18, accent, snap.state() == AsyncSeedWorkbench.State.RUNNING);
            line(g, snap.phaseTitle(), body.x() + 30, consoleY + 10, body.w() - 180, GlassUi.TEXT);
            String badgeText = snap.activeBackendBadge() + (snap.elapsedMillis() > 0 ? " · " + snap.elapsedMillis() + "ms" : "");
            int bw = Math.min(156, GlassUi.width(font, badgeText) + 16);
            GlassUi.pill(g, font, GlassUi.fit(font, badgeText, 140), body.right() - bw - 12, consoleY + 9, 18, accent);

            float animProg = progressSpring.update(
                    snap.state() == AsyncSeedWorkbench.State.IDLE ? 0f : snap.progress(), dt);
            GlassUi.progressBar(g, body.x() + 14, consoleY + 32, body.w() - 28, 7,
                    animProg, GlassUi.CYAN, GlassUi.MINT);

            line(g, snap.detailMessage(), body.x() + 14, consoleY + 44, body.w() - 28, GlassUi.MUTED);

            int wellY = consoleY + 66;
            int wellH = consoleH - 76;
            if (wellH >= 28) {
                GlassUi.well(g, body.x() + 12, wellY, body.w() - 24, wellH, 7);
                List<String> cands = snap.candidateLines();
                if (cands.isEmpty()) {
                    line(g, "信任声明: " + snap.trustBadge(),
                            body.x() + 22, wellY + (wellH - 18) / 2, body.w() - 44, GlassUi.MUTED);
                } else {
                    int maxRows = Math.max(1, (wellH - 8) / 18);
                    for (int i = 0; i < Math.min(maxRows, cands.size()); i++) {
                        line(g, "✦ " + cands.get(i),
                                body.x() + 20, wellY + 4 + i * 18, body.w() - 40, GlassUi.MINT);
                    }
                }
            }
        }

        private void drawSettingsStage(GuiGraphicsExtractor g, LuminaLayout.Rect body) {
            boolean locked = controller.active() || automatic.running() || pendingWrites() > 0;
            GlassUi.rounded(g, body.x(), body.y(), body.w(), 30, 8,
                    locked ? 0x2EEAB308 : 0x2410B981);
            GlassUi.outline(g, body.x(), body.y(), body.w(), 30, 8,
                    locked ? 0x66FCD34D : 0x526EE7B7);
            line(g, locked
                            ? "🔒 采集或落盘进行中，运行态参数已自动锁定以保证证据一致性"
                            : "✓ 待机可调 · 所有采集配置仅保存在本机世界脱敏目录",
                    body.x() + 12, body.y() + 6, body.w() - 24, locked ? GlassUi.AMBER : GlassUi.MINT);

            var s = controller.settings();
            int startY = body.y() + 40;
            int rowGap = 58;
            drawSettingCard(g, body.x(), startY, body.w(),
                    "采集区块半径", "仅扫描客户端已加载区块，绝不向服务端请求额外区块",
                    s.radiusChunks() + " 区块", (s.radiusChunks() - 1) / 5f, GlassUi.CYAN);
            drawSettingCard(g, body.x(), startY + rowGap, body.w(),
                    "垂直采样间距", "控制三维 Quart 群系在 Y 轴上的抽样密度",
                    s.verticalStride() + " 格", (16 - s.verticalStride()) / 12f, GlassUi.MINT);
            drawSettingCard(g, body.x(), startY + rowGap * 2, body.w(),
                    "每刻采样预算", "限制每游戏 Tick 扫描上限，确保帧率零抖动",
                    s.samplesPerTick() + " /刻", (s.samplesPerTick() - 32) / 224f, GlassUi.VIOLET);
            drawSettingCard(g, body.x(), startY + rowGap * 3, body.w(),
                    "地形剖面档位", "切换地表高度图与地下岩层特征采集粒度",
                    "", s.detailMode().ordinal() / 2f, GlassUi.AMBER);
        }

        private void drawSettingCard(GuiGraphicsExtractor g, int x, int y, int w,
                                     String title, String desc, String valueLabel,
                                     float ratio, int accent) {
            GlassUi.card(g, x, y, w, 50, accent);
            line(g, title, x + 14, y + 6, w - 210, GlassUi.TEXT);
            line(g, desc, x + 14, y + 25, w - 210, GlassUi.MUTED);
            if (!valueLabel.isEmpty()) {
                int vx = x + w - 156;
                int vw = 54;
                int tw = GlassUi.width(font, valueLabel);
                line(g, valueLabel, vx + (vw - tw) / 2, y + 16, vw, accent);
            }
            GlassUi.progressBar(g, x + 14, y + 43, Math.max(60, w - 216), 4, ratio, accent, GlassUi.CYAN);
        }

        private void drawKpiCard(GuiGraphicsExtractor g, LuminaLayout.Rect r,
                                 String label, String value, String sub, int accent) {
            GlassUi.card(g, r.x(), r.y(), r.w(), r.h(), accent);
            line(g, label, r.x() + 10, r.y() + 6, r.w() - 20, GlassUi.MUTED);
            GlassUi.title(g, font, GlassUi.fit(font, value, r.w() - 20), r.x() + 10, r.y() + 21, accent);
            line(g, sub, r.x() + 10, r.y() + 45, r.w() - 20, GlassUi.MUTED);
        }

        private void drawStepCard(GuiGraphicsExtractor g, LuminaLayout.Rect r,
                                  String stepTitle, String desc, int accent) {
            GlassUi.card(g, r.x(), r.y(), r.w(), r.h(), accent);
            line(g, stepTitle, r.x() + 10, r.y() + 9, r.w() - 20, accent);
            line(g, desc, r.x() + 10, r.y() + 31, r.w() - 20, GlassUi.MUTED);
        }

        private void drawRightInspector(GuiGraphicsExtractor g) {
            GlassUi.studioPanel(g, inspectorRect.x(), inspectorRect.y(), inspectorRect.w(), inspectorRect.h(),
                    12, GlassUi.BG_RAIL, GlassUi.BORDER_GLASS, true);
            int ix = inspectorRect.x() + 14;
            int iw = inspectorRect.w() - 28;
            line(g, "状态与图例检视器", ix, inspectorRect.y() + 14, iw, GlassUi.CYAN);
            g.fill(ix, inspectorRect.y() + 38, ix + iw, inspectorRect.y() + 39, GlassUi.LINE);

            if (page == Page.MAP) {
                line(g, "当前图层: " + layer.label(), ix, inspectorRect.y() + 46, iw, GlassUi.TEXT);
                paragraph(g, access == null ? "请先进入世界查看实测瓦片。" : loader.result().message(),
                        ix, inspectorRect.y() + 66, iw, GlassUi.MUTED, 3);

                line(g, "群系图例 (Top 6)", ix, inspectorRect.y() + 132, iw, GlassUi.TEXT);
                List<Map.Entry<String, Long>> top = controller.topBiomes(6);
                int ly = inspectorRect.y() + 154;
                if (top.isEmpty()) {
                    line(g, "暂无群系记录", ix, ly, iw, GlassUi.MUTED);
                } else {
                    for (var e : top) {
                        if (ly > inspectorRect.bottom() - 110) break;
                        GlassUi.rounded(g, ix, ly + 4, 9, 9, 3, MapPalette.biome(e.getKey()));
                        line(g, e.getKey().replace("minecraft:", ""), ix + 14, ly, iw - 14, GlassUi.MUTED);
                        ly += 20;
                    }
                }
            } else {
                line(g, "安全与算法准则", ix, inspectorRect.y() + 46, iw, GlassUi.TEXT);
                paragraph(g, "• 仅扫描客户端已加载区块，零越界发包请求。", ix, inspectorRect.y() + 68, iw, GlassUi.MUTED, 2);
                paragraph(g, "• 覆盖16类原版结构特征，识别信标/漏斗/混凝土自动降级防人工误报。", ix, inspectorRect.y() + 112, iw, GlassUi.MUTED, 3);
                paragraph(g, "• 内置Z3与纯Java位级剪枝双引擎及基岩低48位逆推闭环。", ix, inspectorRect.y() + 174, iw, GlassUi.MUTED, 3);
            }

            int boxH = 74;
            int boxY = inspectorRect.bottom() - boxH - 12;
            GlassUi.well(g, ix - 2, boxY, iw + 4, boxH, 8);
            line(g, "实时探针回执", ix + 6, boxY + 6, iw - 12, GlassUi.MINT);
            paragraph(g, controller.status(), ix + 6, boxY + 26, iw - 12, GlassUi.MUTED, 2);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {}
    }

    private final class MapCanvas extends AbstractWidget {
        private double dragX, dragZ;

        MapCanvas() {
            super(viewport.screenX(mapX), viewport.screenY(mapY),
                    Math.round(mapW * viewport.scale()),
                    Math.round(mapH * viewport.scale()),
                    Component.literal("已探索地图，拖动平移，滚轮缩放"));
        }

        @Override
        protected void onDrag(MouseButtonEvent event, double dx, double dy) {
            dragX -= dx / viewport.scale() * 4.0 / zoom;
            dragZ -= dy / viewport.scale() * 4.0 / zoom;
            int moveX = (int) dragX;
            int moveZ = (int) dragZ;
            if (moveX != 0 || moveZ != 0) {
                dragX -= moveX;
                dragZ -= moveZ;
                pan(moveX, moveZ);
            }
        }

        @Override
        public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
            if (!isMouseOver(x, y) || vertical == 0) return false;
            zoom(vertical > 0 ? 1 : -1);
            return true;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            g.pose().pushMatrix();
            try {
                g.pose().translate(viewport.x(), viewport.y());
                g.pose().scale(viewport.scale(), viewport.scale());
                drawMap(g, viewport.logicalX(mx), viewport.logicalY(my));
            } finally {
                g.pose().popMatrix();
            }
        }

        private void drawMap(GuiGraphicsExtractor g, int mx, int my) {
            GlassUi.well(g, mapX, mapY, mapW, mapH, 10);
            MapQuery q = mapQuery();
            int left = mapX + (mapW - q.widthCells() * zoom) / 2;
            int top = mapY + (mapH - q.heightCells() * zoom) / 2;
            int blockSize = Math.max(1, zoom / 4);

            g.enableScissor(mapX + 1, mapY + 1, mapX + mapW - 1, mapY + mapH - 1);
            try {
                g.fill(mapX + 1, mapY + 1, mapX + mapW - 1, mapY + mapH - 1, 0xCC070B14);
                MapView view = loader.result().view();
                String detail = null;
                if (view != null) {
                    for (MapView.Cell cell : view.cells()) {
                        int x = left + (cell.quartX() - q.leftQuart()) * zoom;
                        int y = top + (cell.quartZ() - q.topQuart()) * zoom;
                        int color = cell.biomeId() == null
                                ? MapPalette.elevation(cell.surfaceY())
                                : MapPalette.biome(cell.biomeId());
                        g.fill(x, y, x + zoom, y + zoom, color);
                        if (mx >= x && mx < x + zoom && my >= y && my < y + zoom) {
                            detail = "Y " + cell.observedY() + (cell.biomeId() == null
                                    ? " · 高程 " + cell.surfaceY()
                                    : " · " + cell.biomeId().replace("minecraft:", ""));
                        }
                    }
                    for (MapView.SurfaceRun run : view.surfaceRuns()) {
                        int x = left + (run.blockX() - q.leftQuart() * 4) * blockSize;
                        int y = top + (run.blockZ() - q.topQuart() * 4) * blockSize;
                        g.fill(x, y, x + run.length() * blockSize, y + blockSize, run.argb());
                    }
                    int hoveredX = q.leftQuart() * 4 + Math.floorDiv(mx - left, blockSize);
                    int hoveredZ = q.topQuart() * 4 + Math.floorDiv(my - top, blockSize);
                    if (isMouseOver(viewport.screenX(mx), viewport.screenY(my))) {
                        for (MapView.SurfaceCell cell : view.surfaceCells()) {
                            if (cell.blockX() == hoveredX && cell.blockZ() == hoveredZ) {
                                detail = "地表 Y=" + cell.observedY();
                                break;
                            }
                        }
                    }
                    for (MapView.Marker marker : view.markers()) {
                        int x = left + (marker.x() - q.leftQuart() * 4) * blockSize;
                        int y = top + (marker.z() - q.topQuart() * 4) * blockSize;
                        int mColor = marker.structureId().contains("monument") ? GlassUi.CYAN : GlassUi.AMBER;
                        GlassUi.rounded(g, x - 6, y - 6, 13, 13, 6, LuminaLayout.scaleAlpha(mColor, 0.28f));
                        GlassUi.rounded(g, x - 3, y - 3, 7, 7, 3, mColor);
                        if (Math.abs(mx - x) <= 7 && Math.abs(my - y) <= 7) {
                            detail = "标记: " + marker.structureId().replace("minecraft:", "");
                        }
                    }
                }

                if (layer != MapLayer.SURFACE_COLOR) {
                    for (int x = 0; x <= q.widthCells(); x++) {
                        if (Math.floorMod(q.leftQuart() + x, 4) == 0) {
                            g.fill(left + x * zoom, top, left + x * zoom + 1, top + q.heightCells() * zoom, 0x1E64748B);
                        }
                    }
                    for (int z = 0; z <= q.heightCells(); z++) {
                        if (Math.floorMod(q.topQuart() + z, 4) == 0) {
                            g.fill(left, top + z * zoom, left + q.widthCells() * zoom, top + z * zoom + 1, 0x1E64748B);
                        }
                    }
                }

                if (access != null) {
                    var player = Minecraft.getInstance().player;
                    int px = player == null ? access.x() : player.blockPosition().getX();
                    int pz = player == null ? access.z() : player.blockPosition().getZ();
                    int x = left + (px - q.leftQuart() * 4) * blockSize + blockSize / 2;
                    int y = top + (pz - q.topQuart() * 4) * blockSize + blockSize / 2;
                    GlassUi.rounded(g, x - 7, y - 7, 15, 15, 7, 0x447DD3FC);
                    GlassUi.rounded(g, x - 4, y - 4, 9, 9, 4, 0xEE0F172A);
                    g.fill(x - 3, y, x + 4, y + 1, GlassUi.CYAN);
                    g.fill(x, y - 3, x + 1, y + 4, GlassUi.CYAN);
                }

                if (view == null || (view.cells().isEmpty() && view.surfaceCells().isEmpty() && view.surfaceRuns().isEmpty())) {
                    drawEmptyOverlay(g);
                }

                hoveredDetail = "中心 (" + centerX + ", " + centerZ + ") · 按住拖动平移 · 滚轮缩放";
                if (mx >= mapX && mx < mapX + mapW && my >= mapY && my < mapY + mapH) {
                    int bx = q.leftQuart() * 4 + Math.floorDiv(mx - left, blockSize);
                    int bz = q.topQuart() * 4 + Math.floorDiv(my - top, blockSize);
                    int cx = bx >> 4, cz = bz >> 4;
                    int rx = Math.floorDiv(cx, 32), rz = Math.floorDiv(cz, 32);
                    hoveredDetail = "坐标 (" + bx + ", " + bz + ") · 区块 [" + cx + ", " + cz
                            + "] · 区域 R(" + rx + ", " + rz + ") · "
                            + (detail == null ? "未采样区" : detail);
                }
                int hudW = Math.min(mapW - 16, Math.max(220, GlassUi.width(font, hoveredDetail) + 24));
                GlassUi.rounded(g, mapX + 8, mapY + mapH - 26, hudW, 20, 6, 0xC8090E1A);
                GlassUi.outline(g, mapX + 8, mapY + mapH - 26, hudW, 20, 6, 0x367DD3FC);
                line(g, hoveredDetail, mapX + 16, mapY + mapH - 24, hudW - 16, GlassUi.TEXT);
            } finally {
                g.disableScissor();
            }
        }

        private void drawEmptyOverlay(GuiGraphicsExtractor g) {
            String title = access == null ? "尚未进入世界作用域"
                    : loader.result().loading() ? "正在异步加载本地瓦片..." : "当前视窗暂无实测地图数据";
            String help = access == null ? "进入单人或多人世界后即可只读浏览历史观测。"
                    : loader.result().loading() ? "单线程后台加载器正在读取本地脱敏快照。"
                    : layer == MapLayer.SURFACE_COLOR
                        ? "点击左下角「开始联合取证」记录逐方块真彩地表，或切换上方群系/高程图层。"
                        : "点击下方「回到玩家」定位当前区域，或开启采集记录新区块。";
            int w = Math.min(390, mapW - 32);
            int x = mapX + (mapW - w) / 2;
            int y = mapY + (mapH - 88) / 2;
            GlassUi.studioPanel(g, x, y, w, 88, 10, 0xDE0F172A, GlassUi.BORDER_GLASS, false);
            line(g, title, x + 16, y + 12, w - 32, GlassUi.CYAN);
            paragraph(g, help, x + 16, y + 36, w - 32, GlassUi.MUTED, 2);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
                                       }
