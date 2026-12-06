package io.github.fxjcangku.worldseedlab.client.ui;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.List;
import java.util.function.Consumer;

/**
 * Self-developed 24-bit color chat command display for Minecraft 26.2 and 26.3
 */
public final class WslAuroraCommandDisplay {

    private static final int RGB_CYAN   = 0x67E8F9;
    private static final int RGB_MINT   = 0x5EEAD4;
    private static final int RGB_AMBER  = 0xFCD34D;
    private static final int RGB_VIOLET = 0xC084FC;
    private static final int RGB_MUTED  = 0x94A3B8;
    private static final int RGB_TEXT   = 0xF1F5F9;

    private WslAuroraCommandDisplay() {}

    public record CommandEntry(String syntax, String category, String summary, int accentRgb) {}

    public static final List<CommandEntry> COMMAND_CATALOG = List.of(
            new CommandEntry("F9 或 /wsl 面板", "零打字面板", "弹出按钮面板 点击即可开始跑图 记遗迹 导出结果", RGB_MINT),
            new CommandEntry("/wsl 开始 或 /wsl ks", "一键开跑", "开启全自动跑图 后台每4秒自动静默同采基岩与深板岩", RGB_MINT),
            new CommandEntry("/wsl 记 遗迹名 或 /wsl j", "遗迹打点", "支持中文补全 村庄 神殿 前哨站 沉船 传送门 试炼 古城 堡垒 末地城 末地柱", RGB_CYAN),
            new CommandEntry("/wsl 导出 或 /wsl dc", "完成导出", "封存全维度多通道岩层与遗迹坐标 生成脱敏数据供脚本推演总值与多刷怪笼", RGB_MINT),
            new CommandEntry("/wsl 采样 或 /wsl cy", "手动补采", "一键同时采满当前维度基岩与裸露深板岩 多通道互不覆盖", RGB_AMBER),
            new CommandEntry("/wsl 诊断 或 /wsl zd", "核心自检", "自动识别服务端核心 地形数据包与平坦基岩状态", RGB_VIOLET),
            new CommandEntry("/wsl 副屏 或 /wsl fp", "实时副屏", "启停本机浏览器三维度实时交互地图", RGB_CYAN),
            new CommandEntry("/种子 开始 记 导出", "纯中文根", "无需切换英文输入法 直接输入中文根命令即可调用全套取证功能", RGB_AMBER)
    );

    public static MutableComponent gradientText(String text, int startRgb, int endRgb, boolean bold) {
        MutableComponent out = Component.empty();
        int len = text.length();
        if (len == 0) return out;
        int r1 = (startRgb >> 16) & 0xFF, g1 = (startRgb >> 8) & 0xFF, b1 = startRgb & 0xFF;
        int r2 = (endRgb >> 16) & 0xFF,   g2 = (endRgb >> 8) & 0xFF,   b2 = endRgb & 0xFF;

        for (int i = 0; i < len; i++) {
            float t = len == 1 ? 0.0f : (i / (float) (len - 1));
            int r = Math.round(r1 + (r2 - r1) * t);
            int g = Math.round(g1 + (g2 - g1) * t);
            int b = Math.round(b1 + (b2 - b1) * t);
            int rgb = (r << 16) | (g << 8) | b;
            Style style = Style.EMPTY.withColor(TextColor.fromRgb(rgb)).withBold(bold);
            out.append(Component.literal(String.valueOf(text.charAt(i))).withStyle(style));
        }
        return out;
    }

    public static MutableComponent pillTag(String label, int rgb) {
        return Component.literal(label + " ")
                .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb)).withBold(true));
    }

    public static void sendStyledHelp(Consumer<Component> send) {
        send.accept(Component.empty());
        send.accept(gradientText("WorldSeedLab 全核心中文取证与 F9 一键中枢", RGB_CYAN, RGB_MINT, true));
        for (CommandEntry e : COMMAND_CATALOG) {
            MutableComponent row = Component.literal("  ")
                    .append(pillTag(e.category(), e.accentRgb()))
                    .append(Component.literal(e.syntax() + " ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(RGB_TEXT)).withBold(true)))
                    .append(Component.literal(e.summary()).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(RGB_MUTED))));
            send.accept(row);
        }
        send.accept(Component.literal("  进服按 F9 点击一键开跑 路过遗迹按 F9 点击对应遗迹按钮 跑完按 F9 点击完成导出")
                .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(RGB_AMBER))));
    }

    public static void sendEntropyMeter(Consumer<Component> send, String title, double currentBits, double targetBits) {
        int pct = (int) Math.clamp(Math.round((currentBits / Math.max(1.0, targetBits)) * 100.0), 0, 100);
        MutableComponent msg = pillTag("WorldSeedLab", RGB_CYAN)
                .append(Component.literal(title + " ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(RGB_TEXT)).withBold(true)))
                .append(Component.literal("进度 " + pct + " 熵值 " + Math.round(currentBits) + " 目标 " + Math.round(targetBits))
                        .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(currentBits >= targetBits ? RGB_MINT : RGB_AMBER)).withBold(true)));
        send.accept(msg);
    }
}
