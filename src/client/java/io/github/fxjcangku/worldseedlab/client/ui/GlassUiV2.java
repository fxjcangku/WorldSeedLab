package io.github.fxjcangku.worldseedlab.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Self-developed Liquid-Glass 2.0 rendering primitives for Minecraft 26.2 and 26.3
 */
public final class GlassUiV2 {

    public static final int TEXT_PRIMARY  = 0xFFF0F8FF;
    public static final int TEXT_MUTED    = 0xFF94B2CA;
    public static final int ACCENT_CYAN   = 0xFF67E8F9;
    public static final int ACCENT_MINT   = 0xFF5EEAD4;
    public static final int ACCENT_AMBER  = 0xFFFCD34D;
    public static final int ACCENT_ROSE   = 0xFFFB7185;
    public static final int ACCENT_VIOLET = 0xFFC084FC;

    private GlassUiV2() {}

    public static String compact(String text, int maxChars) {
        if (text == null) return "";
        int limit = Math.max(6, maxChars);
        if (text.length() <= limit) return text;
        return text.substring(0, limit);
    }

    public static void auroraPanel(
            GuiGraphicsExtractor g, int x, int y, int w, int h, int accentArgb, boolean elevated
    ) {
        if (w < 14 || h < 14) return;
        int topBg = elevated ? 0xE6162438 : 0xCC0F1A2B;
        int botBg = elevated ? 0xEC08101E : 0xD6070D19;

        g.fillGradient(x + 3, y, x + w - 3, y + h, topBg, botBg);
        g.fillGradient(x + 1, y + 1, x + 3, y + h - 1, topBg, botBg);
        g.fillGradient(x + w - 3, y + 1, x + w - 1, y + h - 1, topBg, botBg);
        g.fillGradient(x, y + 3, x + 1, y + h - 3, topBg, botBg);
        g.fillGradient(x + w - 1, y + 3, x + w, y + h - 3, topBg, botBg);

        int sheenH = Math.min(22, h / 3);
        g.fillGradient(x + 3, y + 1, x + w - 3, y + 1 + sheenH, 0x1EFFFFFF, 0x00FFFFFF);

        int rimTop = (accentArgb & 0x00FFFFFF) | 0x78000000;
        int rimSub = (accentArgb & 0x00FFFFFF) | 0x2E000000;
        g.fill(x + 3, y, x + w - 3, y + 1, rimTop);
        g.fill(x + 3, y + h - 1, x + w - 3, y + h, rimSub);
        g.fill(x, y + 3, x + 1, y + h - 3, 0x28FFFFFF);
        g.fill(x + w - 1, y + 3, x + w, y + h - 3, 0x22FFFFFF);
    }

    public static void pill(
            GuiGraphicsExtractor g, Font font, int x, int y, String label, int accentColor
    ) {
        int textW = font.width(label);
        int pw = textW + 12;
        int ph = 14;
        int fillBg = (accentColor & 0x00FFFFFF) | 0x2A000000;
        int border = (accentColor & 0x00FFFFFF) | 0x70000000;

        g.fill(x + 2, y, x + pw - 2, y + ph, fillBg);
        g.fill(x + 1, y + 1, x + pw - 1, y + ph - 1, fillBg);
        g.fill(x + 2, y, x + pw - 2, y + 1, border);
        g.fill(x + 2, y + ph - 1, x + pw - 2, y + ph, 0x24000000);
        g.text(font, label, x + 6, y + 3, accentColor, false);
    }

    public static void progressTrack(
            GuiGraphicsExtractor g, int x, int y, int w, int h, float ratio, int colorStart, int colorEnd
    ) {
        float clamped = Math.clamp(ratio, 0.0f, 1.0f);
        g.fill(x, y, x + w, y + h, 0xAA060B14);
        g.fill(x, y, x + w, y + 1, 0x22FFFFFF);
        int fillW = Math.round(w * clamped);
        if (fillW > 0) {
            g.fillGradient(x, y, x + fillW, y + h, colorStart, colorEnd);
            g.fill(Math.max(x, x + fillW - 2), y, x + fillW, y + h, 0xCCFFFFFF);
        }
    }

    public static void sparkStrip16(
            GuiGraphicsExtractor g, int x, int y, int w, int h, int[] heights16, int barColor
    ) {
        g.fill(x, y, x + w, y + h, 0x99050912);
        if (heights16 == null || heights16.length == 0) return;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int v : heights16) {
            if (v < min) min = v;
            if (v > max) max = v;
        }
        int span = Math.max(1, max - min);
        int count = Math.min(16, heights16.length);
        int step = Math.max(2, w / count);
        for (int i = 0; i < count; i++) {
            float norm = 0.2f + 0.8f * ((heights16[i] - min) / (float) span);
            int bh = Math.max(2, Math.round((h - 4) * norm));
            int bx0 = x + 2 + i * step;
            int bx1 = Math.min(x + w - 2, bx0 + step - 1);
            g.fillGradient(bx0, y + h - 2 - bh, bx1, y + h - 2, barColor, 0xAA0284C7);
        }
    }
}
