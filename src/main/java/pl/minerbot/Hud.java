package pl.minerbot;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

public class Hud {
    private static String time(int ticks) {
        int s = Math.max(0, ticks / 20);
        return String.format("%02d:%02d", s / 60, s % 60);
    }

    public static void render(DrawContext ctx, RenderTickCounter rtc) {
        MinecraftClient mc = MinecraftClient.getInstance();
        Bot b = MinerBotMod.bot;
        Cfg c = MinerBotMod.cfg;
        if (!b.running || mc.player == null || mc.options.hudHidden) return;

        float s = c.hudScale;
        int W = 122, H = 96;
        int x = (int) (mc.getWindow().getScaledWidth() / s) - W - 4;
        int y = 4;
        int acc = 0xFF000000 | Cfg.PALETTE[c.hudColor];
        int al = ((int) (c.hudOpacity * 255)) << 24;
        var tr = mc.textRenderer;

        ctx.getMatrices().push();
        ctx.getMatrices().scale(s, s, 1f);
        ctx.fill(x, y, x + W, y + H, al | 0x0D0D12);
        ctx.fill(x, y, x + 2, y + H, acc);

        ctx.drawText(tr, "MINERBOT", x + 6, y + 4, 0xFFFFFFFF, false);

        int sellTotal = Math.max(1, c.sellSeconds * 20);
        int giftTotal = Math.max(1, c.giftMinutes * 1200);
        bar(ctx, tr, x, y + 16, W, "Sprzedaż", time(b.sellLeft), b.sellLeft / (double) sellTotal, acc);
        bar(ctx, tr, x, y + 32, W, "Gift", time(b.giftLeft), b.giftLeft / (double) giftTotal, acc);
        String kosz = c.kosz ? time(b.koszLeft) : "OFF";
        ctx.drawText(tr, "Kosz", x + 6, y + 48, 0xFFB8B8C2, false);
        ctx.drawText(tr, kosz, x + W - 6 - tr.getWidth(kosz), y + 48, 0xFFE6E6EA, false);

        row(ctx, tr, x, y + 62, W, "Sesja", Cfg.money(b.sessionEarned));
        row(ctx, tr, x, y + 73, W, "24h (konto)", Cfg.money(c.todayEarned()));
        String st = b.status.length() > 22 ? b.status.substring(0, 22) : b.status;
        ctx.drawText(tr, st, x + 6, y + 85, 0xFF8A8A94, false);
        ctx.getMatrices().pop();
    }

    private static void bar(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, int x, int y, int W,
                            String label, String time, double frac, int acc) {
        ctx.drawText(tr, label, x + 6, y, 0xFFB8B8C2, false);
        ctx.drawText(tr, time, x + W - 6 - tr.getWidth(time), y, 0xFFE6E6EA, false);
        ctx.fill(x + 6, y + 10, x + W - 6, y + 12, 0xFF2A2A33);
        int w = (int) ((W - 12) * Math.max(0, Math.min(1, frac)));
        ctx.fill(x + 6, y + 10, x + 6 + w, y + 12, acc);
    }

    private static void row(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, int x, int y, int W,
                            String label, String val) {
        ctx.drawText(tr, label, x + 6, y, 0xFF8A8A94, false);
        ctx.drawText(tr, val, x + W - 6 - tr.getWidth(val), y, 0xFFE6E6EA, false);
    }
}
