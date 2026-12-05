package pl.minerbot;

import net.minecraft.block.Block;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tracery rud rysowane na ekranie (widać je przez ściany):
 *  - tryb 1: czerwona linia + ramka do celu bota (albo najlepszej rudy w pobliżu),
 *  - tryb 2: dodatkowo zielone ramki wokół pozostałych rud i dropów oraz linie do najbliższych rud.
 */
public class Tracer {
    private static final int RED = 0xFFEF4444, GREEN = 0xFF22C55E, LIME = 0xFF84CC16, GREEN_LINE = 0xAA22C55E;

    public static BlockPos target;
    private static List<BlockPos> ores = List.of();
    private static List<ItemEntity> drops = List.of();
    private static int timer, dropTimer;

    public static void tick(MinecraftClient mc) {
        Cfg c = MinerBotMod.cfg;
        if (c.tracerMode <= 0 || mc.player == null || mc.world == null) {
            target = null;
            ores = List.of();
            drops = List.of();
            return;
        }
        ClientWorld w = mc.world;
        PlayerEntity p = mc.player;

        // gdy bot kopie, linia prowadzi do dokładnie tej rudy, którą bot wybrał
        BlockPos goal = MinerBotMod.bot.currentGoal();
        if (goal != null) {
            target = goal;
        } else if (target != null && !c.oreBlocks().contains(w.getBlockState(target).getBlock())) {
            target = null; // wykopana
        }

        // dropy rud leżące w pobliżu (do zebrania)
        if (c.tracerMode >= 2 && --dropTimer <= 0) {
            dropTimer = 5;
            Set<Item> items = c.oreItems();
            drops = items.isEmpty() ? List.of()
                    : w.getEntitiesByClass(ItemEntity.class, p.getBoundingBox().expand(24),
                    e -> items.contains(e.getStack().getItem()));
        }

        if (--timer > 0) return;
        timer = 20;
        Map<Block, Integer> wts = c.oreWeights();
        int range = Math.min(32, c.oreRange + 8);
        if (goal == null) {
            OreScan.Hit h = OreScan.scan(w, p.getBlockPos(), p.getEyePos(), range, wts, null);
            target = h == null ? null : h.pos();
        }
        ores = c.tracerMode >= 2 ? OreScan.list(w, p.getBlockPos(), range, Math.min(range, 20), wts, 40) : List.of();
    }

    // ===================== RYSOWANIE =====================

    public static void render(DrawContext ctx, RenderTickCounter rtc) {
        MinecraftClient mc = MinecraftClient.getInstance();
        Cfg c = MinerBotMod.cfg;
        if (c.tracerMode <= 0 || mc.player == null || mc.world == null || mc.options.hudHidden
                || mc.currentScreen != null) return;

        View v = new View(mc, mc.gameRenderer.getCamera());
        double sf = mc.getWindow().getScaleFactor();
        int[] end = null;

        ctx.getMatrices().push();
        ctx.getMatrices().scale((float) (1.0 / sf), (float) (1.0 / sf), 1f);

        if (c.tracerMode >= 2) {
            Set<Block> valid = c.oreBlocks();
            int lines = 0;
            for (BlockPos pos : ores) {
                if (pos.equals(target)) continue;
                if (!valid.contains(mc.world.getBlockState(pos).getBlock())) continue; // już wykopana
                v.box(ctx, new Box(pos), GREEN, 1);
                if (lines < c.tracerLines) {
                    v.tracerTo(ctx, Vec3d.ofCenter(pos), GREEN_LINE, 1, false);
                    lines++;
                }
            }
            for (ItemEntity e : drops) {
                if (!e.isRemoved()) v.box(ctx, e.getBoundingBox().expand(0.05), LIME, 1);
            }
        }
        if (target != null) {
            v.box(ctx, new Box(target).expand(0.02), RED, 2);
            end = v.tracerTo(ctx, Vec3d.ofCenter(target), RED, 2, true);
        }
        ctx.getMatrices().pop();

        if (target != null && end != null) {
            String label = String.format("%.0fm", Vec3d.ofCenter(target).distanceTo(v.pos));
            int lx = (int) (end[0] / sf) + 6, ly = (int) (end[1] / sf) - 4;
            lx = Math.max(2, Math.min(lx, mc.getWindow().getScaledWidth() - mc.textRenderer.getWidth(label) - 2));
            ly = Math.max(2, Math.min(ly, mc.getWindow().getScaledHeight() - 10));
            ctx.drawText(mc.textRenderer, label, lx, ly, 0xFFFFFFFF, true);
        }
    }

    /** Rzutowanie świata na ekran (w pikselach framebuffera) + proste rysowanie linii i ramek. */
    private static final class View {
        final Vec3d pos, fwd, right, up;
        final double cx, cy, pw, ph, tanHalf, aspect;

        View(MinecraftClient mc, Camera cam) {
            pos = cam.getPos();
            double yaw = Math.toRadians(cam.getYaw());
            double pitch = Math.toRadians(cam.getPitch());
            double sy = Math.sin(yaw), cyw = Math.cos(yaw), sp = Math.sin(pitch), cp = Math.cos(pitch);
            fwd = new Vec3d(-sy * cp, -sp, cyw * cp);
            right = new Vec3d(-cyw, 0, -sy);
            up = new Vec3d(-sy * sp, cp, cyw * sp);
            pw = mc.getWindow().getFramebufferWidth();
            ph = mc.getWindow().getFramebufferHeight();
            cx = pw / 2.0;
            cy = ph / 2.0;
            aspect = pw / ph;
            tanHalf = Math.tan(Math.toRadians(mc.options.getFov().getValue()) / 2.0);
        }

        /** Punkt świata -> przestrzeń kamery {x w prawo, y w górę, z do przodu}. */
        double[] cs(Vec3d w) {
            Vec3d d = w.subtract(pos);
            return new double[]{d.dotProduct(right), d.dotProduct(up), d.dotProduct(fwd)};
        }

        double sx(double x, double z) {
            return cx + x / (z * tanHalf * aspect) * cx;
        }

        double sy(double y, double z) {
            return cy - y / (z * tanHalf) * cy;
        }

        /** Ramka (12 krawędzi) wokół boxa. */
        void box(DrawContext ctx, Box b, int color, int th) {
            double[][] p = new double[8][];
            for (int i = 0; i < 8; i++) {
                double x = (i == 1 || i == 2 || i == 5 || i == 6) ? b.maxX : b.minX;
                double y = i >= 4 ? b.maxY : b.minY;
                double z = (i == 2 || i == 3 || i == 6 || i == 7) ? b.maxZ : b.minZ;
                p[i] = cs(new Vec3d(x, y, z));
            }
            int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4},
                    {0, 4}, {1, 5}, {2, 6}, {3, 7}};
            for (int[] e : edges) seg3(ctx, p[e[0]], p[e[1]], th, color);
        }

        /** Krawędź w przestrzeni kamery, przycięta do płaszczyzny przed kamerą. */
        void seg3(DrawContext ctx, double[] a, double[] b, int th, int color) {
            final double near = 0.05;
            if (a[2] < near && b[2] < near) return;
            double[] p = a, q = b;
            if (p[2] < near) {
                double t = (near - p[2]) / (q[2] - p[2]);
                p = new double[]{p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t, near};
            } else if (q[2] < near) {
                double t = (near - q[2]) / (p[2] - q[2]);
                q = new double[]{q[0] + (p[0] - q[0]) * t, q[1] + (p[1] - q[1]) * t, near};
            }
            seg2(ctx, sx(p[0], p[2]), sy(p[1], p[2]), sx(q[0], q[2]), sy(q[1], q[2]), th, color);
        }

        /** Linia 2D przycięta do ekranu (Liang-Barsky), rysowana kwadratami th x th. */
        void seg2(DrawContext ctx, double x0, double y0, double x1, double y1, int th, int color) {
            double dx = x1 - x0, dy = y1 - y0, t0 = 0, t1 = 1;
            double[] pp = {-dx, dx, -dy, dy};
            double[] qq = {x0, pw - x0, y0, ph - y0};
            for (int i = 0; i < 4; i++) {
                if (pp[i] == 0) {
                    if (qq[i] < 0) return;
                } else {
                    double r = qq[i] / pp[i];
                    if (pp[i] < 0) {
                        if (r > t1) return;
                        if (r > t0) t0 = r;
                    } else {
                        if (r < t0) return;
                        if (r < t1) t1 = r;
                    }
                }
            }
            double ax = x0 + t0 * dx, ay = y0 + t0 * dy, bx = x1 - (1 - t1) * dx, by = y1 - (1 - t1) * dy;
            int n = Math.max(1, (int) (Math.max(Math.abs(bx - ax), Math.abs(by - ay)) / th));
            for (int i = 0; i <= n; i++) {
                int px = (int) Math.round(ax + (bx - ax) * i / n);
                int py = (int) Math.round(ay + (by - ay) * i / n);
                ctx.fill(px, py, px + th, py + th, color);
            }
        }

        /**
         * Linia od celownika do punktu. Gdy punkt jest poza ekranem/za plecami, kończy się na krawędzi
         * ekranu. Zwraca {x, y} końca linii (piksele) albo null, gdy nic nie narysowano.
         */
        int[] tracerTo(DrawContext ctx, Vec3d point, int color, int th, boolean marker) {
            double[] c3 = cs(point);
            double x = c3[0], y = c3[1], z = c3[2];
            double dx, dy;
            boolean behind = z <= 0.05;
            if (!marker && behind) return null; // dodatkowe linie tylko do rud przed nami
            if (!behind) {
                dx = (x / (z * tanHalf * aspect)) * cx;
                dy = -(y / (z * tanHalf)) * cy;
            } else {
                double len = Math.max(1e-6, Math.sqrt(x * x + y * y));
                dx = x / len * 100000.0;
                dy = -y / len * 100000.0;
            }
            double margin = 12;
            double sc = Math.min(1.0, Math.min((cx - margin) / Math.max(1e-6, Math.abs(dx)),
                    (cy - margin) / Math.max(1e-6, Math.abs(dy))));
            boolean onScreen = !behind && sc >= 1.0;
            dx *= sc;
            dy *= sc;

            int steps = (int) Math.max(Math.abs(dx), Math.abs(dy));
            int from = 6;
            for (int i = from; i <= steps; i += th) {
                int px = (int) Math.round(cx + dx * i / steps);
                int py = (int) Math.round(cy + dy * i / steps);
                ctx.fill(px - th / 2, py - th / 2, px - th / 2 + th, py - th / 2 + th, color);
            }
            int ex = (int) Math.round(cx + dx), ey = (int) Math.round(cy + dy);
            if (marker) {
                int r = onScreen ? 6 : 4;
                ctx.fill(ex - r, ey - r, ex + r, ey + r, 0xAA000000 | (color & 0xFFFFFF));
            }
            return new int[]{ex, ey};
        }
    }
}
