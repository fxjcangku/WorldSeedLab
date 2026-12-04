package io.github.fxjcangku.worldseedlab.client.ui;

import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Lumina Studio 弹簧微交互按钮与侧边导航栏项组件。
 */
public final class GlassAction extends AbstractWidget {
    private final Font font;
    private final Supplier<String> text;
    private final Runnable action;
    private final boolean primary;
    private final int logicalWidth;
    private final int logicalHeight;
    private final float contentScale;
    private boolean tab;
    private boolean navRail;
    private final LuminaLayout.SpringFloat hoverSpring = new LuminaLayout.SpringFloat(18f);
    private long lastFrameNanos = System.nanoTime();

    public GlassAction(int x, int y, int width, int height, Font font,
                       Supplier<String> text, Runnable action, boolean primary) {
        this(x, y, width, height, font, text, action, primary, 1f);
    }

    public GlassAction asTab() {
        this.tab = true;
        return this;
    }

    public GlassAction asNavRail() {
        this.navRail = true;
        return this;
    }

    public GlassAction(int x, int y, int width, int height, Font font,
                       Supplier<String> text, Runnable action, boolean primary, float contentScale) {
        super(x, y, Math.max(1, Math.round(width * contentScale)),
                Math.max(1, Math.round(height * contentScale)), Component.literal(text.get()));
        this.font = font;
        this.text = text;
        this.action = action;
        this.primary = primary;
        this.logicalWidth = width;
        this.logicalHeight = height;
        this.contentScale = contentScale;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX,
                                            int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = (now - lastFrameNanos) * 1e-9f;
        lastFrameNanos = now;
        float hoverT = hoverSpring.update((active && (isHovered() || isFocused())) ? 1f : 0f, dt);

        g.pose().pushMatrix();
        try {
            g.pose().translate(getX(), getY());
            g.pose().scale(contentScale, contentScale);
            extractSurface(g, hoverT);
        } finally {
            g.pose().popMatrix();
        }
    }

    private void extractSurface(GuiGraphicsExtractor g, float hoverT) {
        int x = 0, y = 0, w = logicalWidth, h = logicalHeight;
        String raw = text.get();

        if (navRail) {
            if (hoverT > 0.02f && !primary) {
                GlassUi.rounded(g, x, y, w, h, 8, LuminaLayout.scaleAlpha(0x287DD3FC, hoverT));
            }
            int textColor = !active ? 0xFF64748B
                    : primary ? GlassUi.TEXT
                    : LuminaLayout.lerpArgb(GlassUi.MUTED, GlassUi.TEXT, hoverT);
            GlassUi.text(g, font, raw, x + 12, y + (h - GlassUi.FONT_HEIGHT) / 2 - 1, w - 20, textColor);
            return;
        }

        if (tab) {
            int bg = primary ? 0x3638BDF8 : LuminaLayout.scaleAlpha(0x2894A3B8, hoverT);
            if ((bg >>> 24) > 0) {
                GlassUi.rounded(g, x, y, w, h, 7, bg);
            }
            if (primary) {
                GlassUi.outline(g, x, y, w, h, 7, 0x707DD3FC);
                GlassUi.rounded(g, x + 12, h - 3, Math.max(8, w - 24), 2, 1, GlassUi.CYAN);
            }
            String label = GlassUi.fit(font, raw, w - 12);
            int tx = x + (w - GlassUi.width(font, label)) / 2;
            int tc = !active ? 0xFF64748B : primary ? GlassUi.CYAN : LuminaLayout.lerpArgb(GlassUi.MUTED, GlassUi.TEXT, hoverT);
            GlassUi.text(g, font, label, tx, y + (h - GlassUi.FONT_HEIGHT) / 2 - 1, w - 12, tc);
            return;
        }

        int radius = Math.min(8, h / 2);
        int surface;
        int edge;
        int textColor;

        if (!active) {
            surface = 0x241E293B;
            edge = 0x1E94A3B8;
            textColor = 0xFF64748B;
        } else if (primary) {
            surface = LuminaLayout.lerpArgb(0x520EA5E9, 0x7A22D3EE, hoverT);
            edge = LuminaLayout.lerpArgb(0x8838BDF8, 0xCCBAE6FD, hoverT);
            textColor = 0xFFF8FAFC;
        } else {
            surface = LuminaLayout.lerpArgb(0x361E293B, 0x5C334155, hoverT);
            edge = LuminaLayout.lerpArgb(0x3894A3B8, 0x80CBD5E1, hoverT);
            textColor = LuminaLayout.lerpArgb(0xFFE2E8F0, 0xFFFFFFFF, hoverT);
        }

        GlassUi.rounded(g, x, y, w, h, radius, surface);
        GlassUi.outline(g, x, y, w, h, radius, edge);
        if (active && w > radius * 2 + 4) {
            int glossAlpha = primary ? 0x44 : (int) (0x18 + 0x20 * hoverT);
            g.fill(x + radius, y + 1, x + w - radius, y + 2, (glossAlpha << 24) | 0xFFFFFF);
        }

        String label = GlassUi.fit(font, raw, w - 12);
        int textX = x + (w - GlassUi.width(font, label)) / 2;
        GlassUi.text(g, font, label, textX, y + (h - GlassUi.FONT_HEIGHT) / 2 - 1, w - 12, textColor);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (this.active) {
            action.run();
            setMessage(Component.literal(text.get()));
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!active || !isFocused() || !event.isConfirmation()) return false;
        action.run();
        setMessage(Component.literal(text.get()));
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        this.defaultButtonNarrationText(output);
    }
}
