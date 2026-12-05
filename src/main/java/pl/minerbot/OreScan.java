package pl.minerbot;

import net.minecraft.block.Block;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Wspólne wykrywanie rud dla bota i tracera (żeby linia pokazywała dokładnie tę rudę, którą bot kopie).
 *
 * Wynik (im niższy, tym lepiej) uwzględnia:
 *  - odległość poziomą i pionową (schodzenie w dół jest tańsze niż wspinanie się),
 *  - ile pełnych bloków trzeba przekopać po prostej do rudy (ruda odkryta > ruda głęboko w skale),
 *  - priorytet rudy w % (z menu),
 *  - wielkość żyły (ruda otoczona innymi rudami = więcej zysku za jedno dojście).
 * Pomija rudy przy wodzie/lawie.
 */
public final class OreScan {
    private OreScan() {
    }

    public record Hit(BlockPos pos, double score) {
    }

    public static Hit scan(ClientWorld w, BlockPos feet, Vec3d eye, int range,
                           Map<Block, Integer> wts, Predicate<BlockPos> skip) {
        if (wts.isEmpty()) return null;
        int down = Math.max(6, range * 3 / 4);
        int up = 3;
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int x = -range; x <= range; x++) {
            for (int z = -range; z <= range; z++) {
                for (int y = -down; y <= up; y++) {
                    m.set(feet.getX() + x, feet.getY() + y, feet.getZ() + z);
                    Integer wt = wts.get(w.getBlockState(m).getBlock());
                    if (wt == null) continue;
                    if (skip != null && skip.test(m)) continue;
                    if (danger(w, m)) continue;
                    double sc = score(w, m, feet, eye, wt, wts);
                    if (sc < bd) {
                        bd = sc;
                        best = m.toImmutable();
                    }
                }
            }
        }
        return best == null ? null : new Hit(best, bd);
    }

    /** Wszystkie wybrane rudy w pobliżu (do ramek ESP), od najbliższej, maksymalnie max sztuk. */
    public static List<BlockPos> list(ClientWorld w, BlockPos feet, int range, int vertical,
                                      Map<Block, Integer> wts, int max) {
        List<BlockPos> out = new ArrayList<>();
        if (wts.isEmpty()) return out;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int x = -range; x <= range; x++) {
            for (int z = -range; z <= range; z++) {
                for (int y = -vertical; y <= vertical; y++) {
                    m.set(feet.getX() + x, feet.getY() + y, feet.getZ() + z);
                    if (wts.containsKey(w.getBlockState(m).getBlock())) out.add(m.toImmutable());
                }
            }
        }
        out.sort(Comparator.comparingDouble((BlockPos pos) -> pos.getSquaredDistance(feet)));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    /** Wynik pojedynczej rudy; Double.MAX_VALUE, jeśli w tym miejscu nie ma już wybranej rudy. */
    public static double scoreAt(ClientWorld w, BlockPos pos, BlockPos feet, Vec3d eye, Map<Block, Integer> wts) {
        Integer wt = wts.get(w.getBlockState(pos).getBlock());
        if (wt == null) return Double.MAX_VALUE;
        return score(w, pos, feet, eye, wt, wts);
    }

    private static double score(ClientWorld w, BlockPos pos, BlockPos feet, Vec3d eye, int wt,
                                Map<Block, Integer> wts) {
        double dx = pos.getX() - feet.getX();
        double dz = pos.getZ() - feet.getZ();
        double dy = pos.getY() - feet.getY();
        double dist = Math.sqrt(dx * dx + dz * dz) + (dy < 0 ? -dy * 1.3 : dy * 2.0);

        // ile pełnych bloków leży po drodze (próbkowanie co ~1 kratkę, bez powtórzeń)
        Vec3d to = Vec3d.ofCenter(pos);
        Vec3d d = to.subtract(eye);
        int steps = (int) Math.ceil(d.length());
        int solid = 0;
        int lx = Integer.MIN_VALUE, ly = 0, lz = 0;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int i = 1; i < steps; i++) {
            double t = i / (double) steps;
            int bx = MathHelper.floor(eye.x + d.x * t);
            int by = MathHelper.floor(eye.y + d.y * t);
            int bz = MathHelper.floor(eye.z + d.z * t);
            if (bx == lx && by == ly && bz == lz) continue;
            lx = bx;
            ly = by;
            lz = bz;
            if (bx == pos.getX() && by == pos.getY() && bz == pos.getZ()) continue;
            m.set(bx, by, bz);
            if (!w.getBlockState(m).getCollisionShape(w, m).isEmpty()) solid++;
        }

        // wielkość żyły: ile innych wybranych rud w sąsiedztwie 3x3x3
        int vein = 0;
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (x == 0 && y == 0 && z == 0) continue;
                    m.set(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
                    if (wts.containsKey(w.getBlockState(m).getBlock())) vein++;
                }
            }
        }

        return (dist + solid * 0.5 + 1.0) * 100.0 / wt / (1.0 + 0.15 * Math.min(vein, 6));
    }

    /** Woda / lawa w bloku lub tuż obok. */
    public static boolean danger(ClientWorld w, BlockPos pos) {
        if (!w.getFluidState(pos).isEmpty()) return true;
        for (Direction dir : Direction.values()) {
            if (!w.getFluidState(pos.offset(dir)).isEmpty()) return true;
        }
        return false;
    }
}
