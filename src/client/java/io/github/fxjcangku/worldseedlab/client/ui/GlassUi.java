package io.github.fxjcangku.worldseedlab.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

/**
 * Lumina Studio 曜石极光（Obsidian-Aurora）视觉原语与独立高清中文字体渲染器。
 */
public final class GlassUi {
    public static final int TEXT = 0xFFF4F6FC;
    public static final int MUTED = 0xFF9AA5BE;
    public static final int CYAN = 0xFF7DD3FC;
    public static final int MINT = 0xFF6EE7B7;
    public static final int AMBER = 0xFFFCD34D;
    public static final int ROSE = 0xFFFDA4AF;
    public static final int VIOLET = 0xFFC4B5FD;
    public static final int LINE = 0x26CBD5E1;

    public static final int BG_STUDIO = 0xEC0B101D;
    public static final int BG_RAIL = 0xF2080C17;
    public static final int BG_CARD = 0xB8131B2E;
    public static final int BG_WELL = 0x9E070B14;
    public static final int BORDER_GLASS = 0x4894A3B8;
    public static final int BORDER_SUBTLE = 0x2494A3B8;

    public static final int FONT_HEIGHT = 14;
    private static final FontDescription UI_FONT = new FontDescription.Resource(
            Identifier.fromNamespaceAndPath("worldseedlab", "ui"));
    private static final FontDescription TITLE_FONT = new FontDescription.Resource(
            Identifier.fromNamespaceAndPath("worldseedlab", "title"));

    private GlassUi() {}

    public static void rounded(GuiGraphicsExtractor g, int x, int y, int w, int h,
                               int radius, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int r = Math.min(Math.max(0, radius), Math.min(w, h) / 2);
        if (r == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        g.fill(x, y + r, x + w, y + h - r, color);
        for (int row = 0; row < r; row++) {
            double dy = r - row - 0.5;
            double exactInset = r - Math.sqrt(Math.max(0.0, r * r - dy * dy));
            int inset = (int) Math.ceil(exactInset);
            double edgeCoverage = inset - exactInset;
            int innerLeft = x + inset;
            int innerRight = x + w - inset;
            if (innerLeft < innerRight) {
                g.fill(innerLeft, y + row, innerRight, y + row + 1, color);
                g.fill(innerLeft, y + h - row - 1, innerRight, y + h - row, color);
            }
            if (inset > 0 && edgeCoverage > 0.08) {
                int fringe = LuminaLayout.scaleAlpha(color, (float) edgeCoverage);
                g.fill(innerLeft - 1, y + row, innerLeft, y + row + 1, fringe);
                g.fill(innerRight, y + row, innerRight + 1, y + row + 1, fringe);
                g.fill(innerLeft - 1, y + h - row - 1, innerLeft, y + h - row, fringe);
                g.fill(innerRight, y + h - row - 1, innerRight + 1, y + h - row, fringe);
            }
        }
    }

    public static void glass(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean vivid) {
        if (w <= 0 || h <= 0) return;
        if (vivid) {
            studioPanel(g, x, y, w, h, 12, BG_STUDIO, BORDER_GLASS, true);
        } else {
            well(g, x, y, w, h, 9);
        }
    }

    public static void studioPanel(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                   int radius, int fillArgb, int borderArgb, boolean dropShadow) {
        if (w <= 0 || h <= 0) return;
        if (dropShadow) {
            for (int spread = 4; spread >= 1; spread--) {
                int alpha = (5 - spread) * 9;
                outline(g, x - spread, y - spread + 1, w + spread * 2, h + spread * 2,
                        radius + spread, (alpha << 24));
            }
        }
        rounded(g, x, y, w, h, radius, fillArgb);
        int glowRows = Math.min(36, h / 2);
        for (int row = 1; row < glowRows; row++) {
            int inset = row < radius ? radius : 1;
            if (w <= inset * 2) continue;
            int alpha = Math.max(0, 14 - (row * 14) / glowRows);
            g.fill(x + inset, y + row, x + w - inset, y + row + 1, (alpha << 24) | 0xA5D8FF);
        }
        outline(g, x, y, w, h, radius, borderArgb);
        if (w > radius * 2 + 4) {
            g.fill(x + radius, y, x + w - radius, y + 1, 0x54E2E8F0);
        }
    }

    public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int accentArgb) {
        if (w <= 0 || h <= 0) return;
        rounded(g, x, y, w, h, 9, BG_CARD);
        outline(g, x, y, w, h, 9, BORDER_SUBTLE);
        if (w > 20) {
            g.fill(x + 9, y, x + w - 9, y + 1, LuminaLayout.scaleAlpha(accentArgb, 0.34f));
        }
    }

    public static void well(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius) {
        if (w <= 0 || h <= 0) return;
        rounded(g, x, y, w, h, radius, BG_WELL);
        outline(g, x, y, w, h, radius, 0x2294A3B8);
        if (w > radius * 2) {
            g.fill(x + radius, y, x + w - radius, y + 1, 0x38000000);
        }
    }

    public static void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int radius, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int r = Math.min(Math.max(0, radius), Math.min(w, h) / 2);
        for (int row = 0; row < h; row++) {
            int edge = Math.min(row, h - row - 1);
            double dy = r - edge - 0.5;
            int inset = edge >= r ? 0 : (int) Math.ceil(r - Math.sqrt(Math.max(0.0, r * r - dy * dy)));
            if (row == 0 || row == h - 1) {
                if (x + inset < x + w - inset) {
                    g.fill(x + inset, y + row, x + w - inset, y + row + 1, color);
                }
            } else {
                g.fill(x + inset, y + row, x + inset + 1, y + row + 1, color);
                g.fill(x + w - inset - 1, y + row, x + w - inset, y + row + 1, color);
            }
        }
    }

    public static void badge(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        rounded(g, x, y, w, h, h / 2, color);
    }

    public static int pill(GuiGraphicsExtractor g, Font font, String label, int x, int y, int h, int accentArgb) {
        int tw = width(font, label);
        int w = tw + 16;
        int bg = LuminaLayout.scaleAlpha(accentArgb, 0.16f);
        int border = LuminaLayout.scaleAlpha(accentArgb, 0.48f);
        rounded(g, x, y, w, h, h / 2, bg);
        outline(g, x, y, w, h, h / 2, border);
        text(g, font, label, x + 8, y + (h - FONT_HEIGHT) / 2 - 1, tw + 4, accentArgb);
        return w;
    }

    public static void statusDot(GuiGraphicsExtractor g, int cx, int cy, int color, boolean glowing) {
        if (glowing) {
            rounded(g, cx - 5, cy - 5, 10, 10, 5, LuminaLayout.scaleAlpha(color, 0.22f));
        }
        rounded(g, cx - 3, cy - 3, 6, 6, 3, color);
    }

    public static void progressBar(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                   float progress01, int startColor, int endColor) {
        if (w <= 0 || h <= 0) return;
        int r = h / 2;
        rounded(g, x, y, w, h, r, 0x88090D16);
        outline(g, x, y, w, h, r, 0x2694A3B8);
        float p = Math.clamp(progress01, 0f, 1f);
        int fillW = Math.round(w * p);
        if (fillW >= 2) {
            int blended = LuminaLayout.lerpArgb(startColor, endColor, p);
            rounded(g, x, y, Math.max(h, fillW), h, r, blended);
            if (fillW > r * 2 && h >= 5) {
                g.fill(x + r, y + 1, x + fillW - r, y + 2, 0x48FFFFFF);
            }
        }
    }

    public static String fit(Font font, String value, int width) {
        if (value == null || width <= 0) return "";
        if (width(font, value) <= width) return value;
        if (width(font, "...") > width) return "";
        int end = value.length();
        while (end > 0 && width(font, value.substring(0, end) + "...") > width)
            end = value.offsetByCodePoints(end, -1);
        return value.substring(0, end) + "...";
    }

    public static Component styled(String value) {
        return Component.literal(value).withStyle(style -> style.withFont(UI_FONT));
    }

    public static int width(Font font, String value) { return font.width(styled(value)); }

    public static void text(GuiGraphicsExtractor g, Font font, String value,
                            int x, int y, int width, int color) {
        g.text(font, styled(fit(font, value, width)), x, y + 6, color, false);
    }

    public static void title(GuiGraphicsExtractor g, Font font, String value, int x, int y, int color) {
        g.text(font, Component.literal(value).withStyle(style -> style.withFont(TITLE_FONT)), x, y + 11, color, false);
    }

    public static int wrap(GuiGraphicsExtractor g, Font font, String value, int x, int y,
                           int width, int color, int maxLines) {
        var wrapped = font.split(styled(value), width);
        int count = Math.min(maxLines, wrapped.size());
        for (int index = 0; index < count; index++) {
            var line = wrapped.get(index);
            if (index == count - 1 && wrapped.size() > count) {
                StringBuilder tail = new StringBuilder();
                line.accept((position, style, codePoint) -> { tail.appendCodePoint(codePoint); return true; });
                text(g, font, tail + "...", x, y + index * 19, width, color);
            } else {
                g.text(font, line, x, y + 6 + index * 19, color, false);
            }
        }
        return count * 19;
    }
}
