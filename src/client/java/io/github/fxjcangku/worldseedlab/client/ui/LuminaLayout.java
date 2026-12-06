package io.github.fxjcangku.worldseedlab.client.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Lumina Studio 声明式弹性盒子（FlexBox）排版引擎与二阶临界阻尼弹簧动画器。
 */
public final class LuminaLayout {
    private LuminaLayout() {}

    public enum Direction { ROW, COLUMN }
    public enum Justify { START, CENTER, END, SPACE_BETWEEN }
    public enum Align { START, CENTER, STRETCH }

    public record Rect(int x, int y, int w, int h) {
        public int right() { return x + w; }
        public int bottom() { return y + h; }
        public int centerX() { return x + w / 2; }
        public int centerY() { return y + h / 2; }

        public Rect inset(int pad) {
            return inset(pad, pad, pad, pad);
        }

        public Rect inset(int top, int right, int bottom, int left) {
            return new Rect(
                    x + left, y + top,
                    Math.max(0, w - left - right),
                    Math.max(0, h - top - bottom));
        }

        public boolean contains(int px, int py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private record ItemSpec(int basis, float grow, int crossSize) {}

    public static final class FlexBox {
        private final Direction direction;
        private int gap;
        private int padTop, padRight, padBottom, padLeft;
        private Justify justify = Justify.START;
        private Align align = Align.STRETCH;
        private final List<ItemSpec> items = new ArrayList<>();

        private FlexBox(Direction direction) { this.direction = direction; }

        public static FlexBox row() { return new FlexBox(Direction.ROW); }
        public static FlexBox column() { return new FlexBox(Direction.COLUMN); }

        public FlexBox gap(int gap) { this.gap = Math.max(0, gap); return this; }

        public FlexBox padding(int all) {
            this.padTop = this.padRight = this.padBottom = this.padLeft = Math.max(0, all);
            return this;
        }

        public FlexBox padding(int vertical, int horizontal) {
            this.padTop = this.padBottom = Math.max(0, vertical);
            this.padLeft = this.padRight = Math.max(0, horizontal);
            return this;
        }

        public FlexBox justify(Justify justify) { this.justify = justify; return this; }
        public FlexBox align(Align align) { this.align = align; return this; }

        public FlexBox addFixed(int mainSize) {
            items.add(new ItemSpec(Math.max(0, mainSize), 0f, -1));
            return this;
        }

        public FlexBox addFixed(int mainSize, int crossSize) {
            items.add(new ItemSpec(Math.max(0, mainSize), 0f, crossSize));
            return this;
        }

        public FlexBox addGrow(float weight) {
            items.add(new ItemSpec(0, Math.max(0.01f, weight), -1));
            return this;
        }

        public FlexBox addFlex(int minBasis, float weight, int crossSize) {
            items.add(new ItemSpec(Math.max(0, minBasis), Math.max(0f, weight), crossSize));
            return this;
        }

        public List<Rect> compute(Rect bounds) {
            Rect inner = bounds.inset(padTop, padRight, padBottom, padLeft);
            int n = items.size();
            if (n == 0) return List.of();

            int mainTotal = direction == Direction.ROW ? inner.w() : inner.h();
            int crossTotal = direction == Direction.ROW ? inner.h() : inner.w();
            int totalGap = gap * Math.max(0, n - 1);

            int fixedSum = 0;
            float growSum = 0f;
            for (ItemSpec s : items) {
                fixedSum += s.basis();
                growSum += s.grow();
            }

            int freeMain = Math.max(0, mainTotal - fixedSum - totalGap);
            int[] sizes = new int[n];
            int allocatedGrow = 0;
            int lastGrowIdx = -1;
            for (int i = 0; i < n; i++) {
                ItemSpec s = items.get(i);
                if (s.grow() > 0f && growSum > 0f) {
                    int extra = Math.round(freeMain * (s.grow() / growSum));
                    sizes[i] = s.basis() + extra;
                    allocatedGrow += extra;
                    lastGrowIdx = i;
                } else {
                    sizes[i] = s.basis();
                }
            }
            if (lastGrowIdx >= 0 && freeMain > 0) {
                sizes[lastGrowIdx] = Math.max(0, sizes[lastGrowIdx] + (freeMain - allocatedGrow));
            }

            int leftover = growSum > 0f ? 0 : Math.max(0, mainTotal - fixedSum - totalGap);
            int cursor = 0;
            int extraBetween = 0;
            switch (justify) {
                case CENTER -> cursor = leftover / 2;
                case END -> cursor = leftover;
                case SPACE_BETWEEN -> extraBetween = n > 1 ? leftover / (n - 1) : 0;
                case START -> cursor = 0;
            }

            List<Rect> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                ItemSpec s = items.get(i);
                int mSize = sizes[i];
                int cSize = (align == Align.STRETCH || s.crossSize() < 0)
                        ? crossTotal
                        : Math.min(crossTotal, s.crossSize());
                int cOffset = switch (align) {
                    case CENTER -> (crossTotal - cSize) / 2;
                    case STRETCH, START -> 0;
                };
                if (direction == Direction.ROW) {
                    out.add(new Rect(inner.x() + cursor, inner.y() + cOffset, mSize, cSize));
                } else {
                    out.add(new Rect(inner.x() + cOffset, inner.y() + cursor, cSize, mSize));
                }
                cursor += mSize + gap + extraBetween;
            }
            return List.copyOf(out);
        }
    }

    public static final class SpringFloat {
        private float value;
        private float velocity;
        private boolean initialized;
        private final float omega;

        public SpringFloat(float angularFrequency) {
            this.omega = Math.max(1f, angularFrequency);
        }

        public void snap(float target) {
            this.value = target;
            this.velocity = 0f;
            this.initialized = true;
        }

        public float update(float target, float dtSeconds) {
            if (!initialized) {
                snap(target);
                return value;
            }
            float dt = Math.clamp(dtSeconds, 0.001f, 0.05f);
            float diff = value - target;
            if (Math.abs(diff) < 0.05f && Math.abs(velocity) < 0.05f) {
                value = target;
                velocity = 0f;
                return value;
            }
            float exp = (float) Math.exp(-omega * dt);
            float c1 = diff;
            float c2 = velocity + omega * diff;
            value = target + (c1 + c2 * dt) * exp;
            velocity = (c2 - omega * (c1 + c2 * dt)) * exp;
            return value;
        }

        public float value() { return value; }
    }

    public static int lerpArgb(int fromArgb, int toArgb, float t) {
        float k = Math.clamp(t, 0f, 1f);
        int a1 = (fromArgb >>> 24) & 0xFF, r1 = (fromArgb >>> 16) & 0xFF, g1 = (fromArgb >>> 8) & 0xFF, b1 = fromArgb & 0xFF;
        int a2 = (toArgb >>> 24) & 0xFF, r2 = (toArgb >>> 16) & 0xFF, g2 = (toArgb >>> 8) & 0xFF, b2 = toArgb & 0xFF;
        int a = Math.round(a1 + (a2 - a1) * k);
        int r = Math.round(r1 + (r2 - r1) * k);
        int g = Math.round(g1 + (g2 - g1) * k);
        int b = Math.round(b1 + (b2 - b1) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static int scaleAlpha(int argb, float factor) {
        int a = Math.clamp(Math.round(((argb >>> 24) & 0xFF) * factor), 0, 255);
        return (a << 24) | (argb & 0x00FF_FFFF);
    }
}
