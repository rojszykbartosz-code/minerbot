package pl.minerbot;

import net.minecraft.block.Block;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import org.lwjgl.glfw.GLFW;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.Team;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Bot {
    private static final Set<Item> TRASH = Set.of(Items.COBBLESTONE, Items.STONE, Items.DEEPSLATE,
            Items.COBBLED_DEEPSLATE, Items.DIRT, Items.GRAVEL, Items.GRANITE, Items.DIORITE, Items.ANDESITE,
            Items.TUFF, Items.NETHERRACK, Items.BLACKSTONE);
    private static final Pattern BAL = Pattern.compile("Stan konta\\D*?([0-9][0-9 .,]*)");
    private static final String[] MOD_NAMES = {"AutoEat", "Kosz", "Wyrzucanie śmieci", "Auto-wylog", "Wylog przy graczu"};

    public boolean running;
    public String status = "Zatrzymano";
    public double sessionEarned;
    public double balance = -1;
    public int sellLeft, giftLeft, koszLeft; // ticks

    private double lastBalance = -1;
    private int tickCount;

    // sekwencer (komendy, kosz, gift)
    private record Step(Consumer<MinecraftClient> act, int after) {}
    private final ArrayDeque<Step> queue = new ArrayDeque<>();
    private int cooldown;

    // kopanie
    private int miningSlot;
    private BlockPos goal;
    private boolean collecting;
    private int goalTicks, scanCooldown, mismatch, dropTimer;
    private final Map<BlockPos, Integer> blacklist = new HashMap<>();
    private Direction exploreDir = Direction.NORTH;
    private boolean eating;
    private final boolean[] prevKey = new boolean[5];

    // ===================== START / STOP =====================

    public void start(MinecraftClient mc) {
        if (mc.player == null) return;
        Cfg c = MinerBotMod.cfg;
        running = true;
        miningSlot = mc.player.getInventory().selectedSlot;
        sellLeft = c.sellSeconds * 20;
        giftLeft = c.giftMinutes * 1200;
        koszLeft = 24000;
        sessionEarned = 0;
        goal = null;
        collecting = false;
        exploreDir = mc.player.getHorizontalFacing();
        status = "Kopanie";
    }

    public void stop(MinecraftClient mc, String msg) {
        running = false;
        status = msg;
        releaseKeys(mc);
        MinerBotMod.cfg.save();
    }

    private void releaseKeys(MinecraftClient mc) {
        mc.options.forwardKey.setPressed(false);
        mc.options.attackKey.setPressed(false);
        mc.options.useKey.setPressed(false);
    }

    // ===================== GŁÓWNY TICK =====================

    public void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p == null || w == null) {
            running = false;
            queue.clear();
            return;
        }
        tickCount++;
        if (tickCount % 20 == 0) updateBalance(mc);
        if (tickCount % 1200 == 0) MinerBotMod.cfg.save();
        runQueue(mc);
        if (!running) return;

        Cfg c = MinerBotMod.cfg;
        hotkeys(mc);

        // zegary
        if (queue.isEmpty()) {
            if (sellLeft > 0) sellLeft--;
            if (giftLeft > 0) giftLeft--;
            if (c.kosz && koszLeft > 0) koszLeft--;
            if (sellLeft <= 0) {
                sellLeft = c.sellSeconds * 20;
                queueSell();
            }
            if (giftLeft <= 0) {
                giftLeft = c.giftMinutes * 1200;
                queueGift();
            }
            if (c.kosz && koszLeft <= 0) {
                koszLeft = 24000;
                queueKosz();
            }
        }

        // auto-wylog
        if (c.autoLogout && p.getHealth() < 3.0f) {
            stop(mc, "Auto-wylog (HP)");
            if (mc.getNetworkHandler() != null) {
                mc.getNetworkHandler().getConnection().disconnect(Text.literal("MinerBot: niskie zdrowie"));
            }
            return;
        }

        // wylog, gdy obcy gracz (nie friend) jest w zasięgu
        if (c.playerLogout) {
            for (AbstractClientPlayerEntity o : w.getPlayers()) {
                if (o == p) continue;
                String who = o.getName().getString();
                if (c.isFriend(who)) continue;
                if (p.distanceTo(o) <= c.playerRange) {
                    stop(mc, "Wylog: gracz " + who);
                    if (mc.getNetworkHandler() != null) {
                        mc.getNetworkHandler().getConnection()
                                .disconnect(Text.literal("MinerBot: gracz " + who + " w zasięgu"));
                    }
                    return;
                }
            }
        }

        if (!queue.isEmpty() || mc.currentScreen != null) {
            releaseKeys(mc);
            return;
        }

        // AutoEat (z drugiej ręki)
        if (c.autoEat) {
            int food = p.getHungerManager().getFoodLevel();
            boolean hasFood = p.getOffHandStack().contains(DataComponentTypes.FOOD);
            if (eating && (food >= 18 || !hasFood)) eating = false;
            if (!eating && food <= 6 && hasFood) eating = true;
            if (eating) {
                mc.options.forwardKey.setPressed(false);
                mc.options.attackKey.setPressed(false);
                mc.options.useKey.setPressed(true);
                status = "Jem";
                return;
            }
            mc.options.useKey.setPressed(false);
        }

        // wyrzucanie śmieci co 5 s
        if (c.dropTrash && ++dropTimer >= 100) {
            dropTimer = 0;
            dropTrash(mc);
        }

        if (p.getInventory().selectedSlot != miningSlot) p.getInventory().selectedSlot = miningSlot;
        mineStep(mc, p, w);
    }

    // ===================== KOPANIE =====================

    private void mineStep(MinecraftClient mc, ClientPlayerEntity p, ClientWorld w) {
        boolean fwd = false, atk = false;
        BlockPos feet = p.getBlockPos();
        Vec3d eye = p.getEyePos();

        // walidacja celu
        if (goal != null) {
            goalTicks++;
            if (!collecting && !MinerBotMod.cfg.oreBlocks().contains(w.getBlockState(goal).getBlock())) {
                collecting = true; // wykopane -> zbierz drop
                goalTicks = 0;
            }
            if (collecting && (goalTicks > 80 || p.getPos().distanceTo(Vec3d.ofCenter(goal)) < 1.7)) {
                goal = null;
                collecting = false;
            } else if (!collecting && goalTicks > 500) {
                blacklist.put(goal, tickCount + 6000);
                goal = null;
            }
        }
        if (goal == null && --scanCooldown <= 0) {
            scanCooldown = 10;
            goal = findOre(p, w);
            collecting = false;
            goalTicks = 0;
        }

        Vec3d aim;
        BlockPos breakTarget = null;
        boolean walk = false;
        Direction dir = exploreDir;

        if (goal != null) {
            Vec3d gc = Vec3d.ofCenter(goal);
            int dx = goal.getX() - feet.getX();
            int dy = goal.getY() - feet.getY();
            int dz = goal.getZ() - feet.getZ();
            boolean reachable = !collecting && gc.distanceTo(eye) <= 4.3 && clearLine(w, p, eye, goal);

            if (reachable) {
                aim = gc;
                breakTarget = goal;
                status = "Kopię rudę";
            } else if (!collecting && dx == 0 && dz == 0 && dy <= -2) {
                breakTarget = feet.down();
                aim = Vec3d.ofCenter(breakTarget);
                status = "Kopię w dół";
            } else if (!collecting && dx == 0 && dz == 0) {
                blacklist.put(goal, tickCount + 6000);
                goal = null;
                return;
            } else {
                dir = Math.abs(dx) >= Math.abs(dz)
                        ? (dx > 0 ? Direction.EAST : Direction.WEST)
                        : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
                BlockPos bp = bodyPath(w, feet, dir);
                if (bp != null) {
                    breakTarget = bp;
                    aim = Vec3d.ofCenter(bp);
                } else {
                    walk = true;
                    aim = eye.add(dir.getOffsetX() * 3.0, 0, dir.getOffsetZ() * 3.0);
                }
                status = collecting ? "Zbieram" : "Idę do rudy";
            }
        } else {
            BlockPos bp = bodyPath(w, feet, dir);
            if (bp != null) {
                breakTarget = bp;
                aim = Vec3d.ofCenter(bp);
            } else {
                walk = true;
                aim = eye.add(dir.getOffsetX() * 3.0, 0, dir.getOffsetZ() * 3.0);
            }
            status = "Szukam rudy";
        }

        // bezpieczeństwo
        if (walk) {
            BlockPos foot = feet.offset(dir);
            if (danger(w, foot) || danger(w, foot.up()) || hole(w, foot)) {
                avoid();
                releaseKeys(mc);
                return;
            }
        }
        if (breakTarget != null && danger(w, breakTarget)) {
            avoid();
            releaseKeys(mc);
            return;
        }

        boolean aimed = aimAt(p, aim);

        if (breakTarget != null && aimed) {
            HitResult hr = mc.crosshairTarget;
            if (hr instanceof BlockHitResult bh && hr.getType() == HitResult.Type.BLOCK) {
                BlockPos hp = bh.getBlockPos();
                if (hp.equals(breakTarget)) {
                    atk = true;
                    mismatch = 0;
                } else if (++mismatch > 15 && !w.getBlockState(hp).isAir() && !danger(w, hp)
                        && Vec3d.ofCenter(hp).distanceTo(eye) <= 4.5) {
                    atk = true;
                }
            }
        }
        if (walk && aimed) fwd = true;

        mc.options.forwardKey.setPressed(fwd);
        mc.options.attackKey.setPressed(atk);
    }

    private void avoid() {
        status = "Omijam zagrożenie";
        if (goal != null) {
            blacklist.put(goal, tickCount + 6000);
            goal = null;
        }
        exploreDir = exploreDir.rotateYClockwise();
    }

    private BlockPos bodyPath(ClientWorld w, BlockPos feet, Direction dir) {
        BlockPos head = feet.up().offset(dir);
        BlockPos foot = feet.offset(dir);
        if (blocksMove(w, head)) return head;
        if (blocksMove(w, foot)) return foot;
        return null;
    }

    private boolean blocksMove(ClientWorld w, BlockPos pos) {
        return !w.getBlockState(pos).getCollisionShape(w, pos).isEmpty();
    }

    private boolean hole(ClientWorld w, BlockPos foot) {
        BlockPos g = foot.down();
        return !blocksMove(w, g) && !blocksMove(w, g.down());
    }

    private boolean danger(ClientWorld w, BlockPos pos) {
        if (!w.getFluidState(pos).isEmpty()) return true;
        for (Direction d : Direction.values()) {
            if (!w.getFluidState(pos.offset(d)).isEmpty()) return true;
        }
        return false;
    }

    private boolean clearLine(ClientWorld w, ClientPlayerEntity p, Vec3d eye, BlockPos target) {
        BlockHitResult r = w.raycast(new RaycastContext(eye, Vec3d.ofCenter(target),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, p));
        return r.getType() == HitResult.Type.MISS || r.getBlockPos().equals(target);
    }

    private BlockPos findOre(ClientPlayerEntity p, ClientWorld w) {
        Set<Block> set = MinerBotMod.cfg.oreBlocks();
        if (set.isEmpty()) return null;
        BlockPos c = p.getBlockPos();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        int R = 12;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int x = -R; x <= R; x++) {
            for (int y = -4; y <= 1; y++) {
                for (int z = -R; z <= R; z++) {
                    m.set(c.getX() + x, c.getY() + y, c.getZ() + z);
                    if (!set.contains(w.getBlockState(m).getBlock())) continue;
                    Integer ex = blacklist.get(m);
                    if (ex != null && ex > tickCount) continue;
                    double d = x * x + z * z + y * y * 2.0;
                    if (d < bd) {
                        bd = d;
                        best = m.toImmutable();
                    }
                }
            }
        }
        return best;
    }

    /** Płynny obrót kamery. Zwraca true, jeśli już celujemy. */
    private boolean aimAt(ClientPlayerEntity p, Vec3d point) {
        Vec3d d = point.subtract(p.getEyePos());
        double yawT = MathHelper.wrapDegrees(Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0);
        double pitchT = -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        float dyaw = MathHelper.wrapDegrees((float) (yawT - p.getYaw()));
        float dpitch = (float) pitchT - p.getPitch();
        boolean aimed = Math.abs(dyaw) < 3f && Math.abs(dpitch) < 3f;
        float step = 30f;
        p.setYaw(p.getYaw() + MathHelper.clamp(dyaw, -step, step));
        p.setPitch(MathHelper.clamp(p.getPitch() + MathHelper.clamp(dpitch, -step, step), -90f, 90f));
        return aimed;
    }

    // ===================== EKWIPUNEK =====================

    public static boolean isTrash(ItemStack s) {
        return !s.isEmpty() && TRASH.contains(s.getItem());
    }

    private void dropTrash(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.interactionManager == null) return;
        for (int slot = 9; slot <= 44; slot++) {
            ItemStack st = p.playerScreenHandler.getSlot(slot).getStack();
            if (isTrash(st)) {
                mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, slot, 1, SlotActionType.THROW, p);
            }
        }
    }

    // ===================== SEKWENCER =====================

    private void add(Consumer<MinecraftClient> act, int after) {
        queue.add(new Step(act, after));
    }

    private void runQueue(MinecraftClient mc) {
        if (queue.isEmpty()) return;
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        Step s = queue.poll();
        try {
            s.act().accept(mc);
        } catch (Exception ignored) {
        }
        cooldown = s.after();
    }

    public void queueSell() {
        String cmd = MinerBotMod.cfg.sellCommand;
        if (cmd == null || cmd.isBlank()) return;
        add(mc -> mc.player.networkHandler.sendChatCommand(cmd), 15);
        add(this::clickSellButton, 8);
        add(mc -> {
            if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) mc.player.closeHandledScreen();
        }, 5);
    }

    /** Klika przycisk sprzedaży (czerwony blok) w otwartym GUI /sklep. */
    private void clickSellButton(MinecraftClient mc) {
        Cfg c = MinerBotMod.cfg;
        if (!(mc.player.currentScreenHandler instanceof GenericContainerScreenHandler h)) {
            status = "Sklep się nie otworzył";
            return;
        }
        String kw = c.sellButtonName == null ? "" : c.sellButtonName.toLowerCase();
        for (Slot s : h.slots) {
            if (s.inventory instanceof PlayerInventory) continue;
            ItemStack st = s.getStack();
            if (st.isEmpty()) continue;
            String id = Registries.ITEM.getId(st.getItem()).toString();
            boolean byId = c.sellButtonItems.contains(id);
            boolean byName = !kw.isBlank() && st.getName().getString().toLowerCase().contains(kw);
            if (byId || byName) {
                mc.interactionManager.clickSlot(h.syncId, s.id, 0, SlotActionType.PICKUP, mc.player);
                status = "Sprzedaż";
                return;
            }
        }
        status = "Brak przycisku sprzedaży";
    }

    public void queueKosz() {
        add(mc -> mc.player.networkHandler.sendChatCommand("kosz"), 15);
        add(mc -> {
            if (mc.player.currentScreenHandler instanceof GenericContainerScreenHandler h) {
                for (Slot s : h.slots) {
                    if (s.inventory instanceof PlayerInventory && isTrash(s.getStack())) {
                        mc.interactionManager.clickSlot(h.syncId, s.id, 0, SlotActionType.QUICK_MOVE, mc.player);
                    }
                }
            }
        }, 8);
        add(mc -> {
            if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) mc.player.closeHandledScreen();
        }, 5);
    }

    public void queueGift() {
        Cfg c = MinerBotMod.cfg;
        if (c.recipient == null || c.recipient.isBlank()) {
            status = "Brak odbiorcy gifta";
            return;
        }
        if (balance >= 0 && balance < c.minGift) {
            giftLeft = 1200; // za mało na czek - spróbuj ponownie za minutę
            status = "Za mało na czek (min " + Cfg.money(c.minGift) + ")";
            return;
        }
        if (c.checkCommand != null && !c.checkCommand.isBlank()) {
            add(mc -> mc.player.networkHandler.sendChatCommand(
                    c.checkCommand.replace("{amount}", String.valueOf((long) Math.floor(Math.max(balance, 0))))), 25);
        }
        add(this::selectCheck, 6);
        add(mc -> {
            signTries = 0;
            String cmd = c.giftNickInSign
                    ? c.giftCommand.replace("{player}", "").trim()
                    : c.giftCommand.replace("{player}", c.recipient);
            mc.player.networkHandler.sendChatCommand(cmd);
        }, 20);
        if (c.giftNickInSign) add(this::fillSign, 20);
        add(mc -> status = "Wysłano gift do " + c.recipient, 1);
        add(mc -> mc.player.getInventory().selectedSlot = miningSlot, 2);
    }

    private int signTries;

    /** Wpisuje nick odbiorcy w oknie tabliczki i zatwierdza (zamknięcie okna wysyła tekst do serwera). */
    private void fillSign(MinecraftClient mc) {
        if (!(mc.currentScreen instanceof AbstractSignEditScreen sign)) {
            if (++signTries <= 10) queue.addFirst(new Step(this::fillSign, 5));
            else status = "Brak okna tabliczki";
            return;
        }
        Cfg c = MinerBotMod.cfg;
        for (int i = 0; i < c.giftSignLine; i++) sign.keyPressed(GLFW.GLFW_KEY_DOWN, 0, 0);
        for (int i = 0; i < 24; i++) sign.keyPressed(GLFW.GLFW_KEY_BACKSPACE, 0, 0); // czyści linię
        for (char ch : c.recipient.toCharArray()) sign.charTyped(ch, 0);
        sign.close();
    }

    /** Znajduje przedmiot-czek i wsuwa go do ręki. */
    private void selectCheck(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        PlayerInventory inv = p.getInventory();
        String kw = MinerBotMod.cfg.checkKeyword == null ? "" : MinerBotMod.cfg.checkKeyword.toLowerCase();
        if (kw.isBlank()) return;
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || !st.getName().getString().toLowerCase().contains(kw)) continue;
            if (i < 9) {
                inv.selectedSlot = i;
            } else {
                int tmp = (miningSlot + 1) % 9;
                mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, i, tmp, SlotActionType.SWAP, p);
                inv.selectedSlot = tmp;
            }
            return;
        }
    }

    // ===================== SKRÓTY KLAWISZY MODUŁÓW =====================

    private void hotkeys(MinecraftClient mc) {
        if (mc.currentScreen != null) return;
        Cfg c = MinerBotMod.cfg;
        long h = mc.getWindow().getHandle();
        for (int i = 0; i < 5; i++) {
            int k = c.binds[i];
            boolean down = k >= 0 && InputUtil.isKeyPressed(h, k);
            if (down && !prevKey[i]) {
                c.setMod(i, !c.mod(i));
                mc.player.sendMessage(Text.literal("MinerBot: " + MOD_NAMES[i] + " " + (c.mod(i) ? "ON" : "OFF")), true);
            }
            prevKey[i] = down;
        }
    }

    // ===================== SALDO / ZAROBKI =====================

    private void updateBalance(MinecraftClient mc) {
        double v = readBalance(mc);
        if (v < 0) return;
        if (lastBalance >= 0 && v > lastBalance && running) {
            double d = v - lastBalance;
            sessionEarned += d;
            MinerBotMod.cfg.earnings.merge(Cfg.today(), d, Double::sum);
        }
        lastBalance = v;
        balance = v;
    }

    private double readBalance(MinecraftClient mc) {
        try {
            Scoreboard sb = mc.world.getScoreboard();
            ScoreboardObjective obj = sb.getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
            if (obj == null) return -1;
            for (ScoreboardEntry e : sb.getScoreboardEntries(obj)) {
                Team team = sb.getScoreHolderTeam(e.owner());
                String line = Team.decorateName(team, e.name()).getString();
                Matcher m = BAL.matcher(line);
                if (m.find()) {
                    String n = m.group(1).replace(" ", "").replaceAll("[.,]+$", "");
                    if (n.contains(",") && n.contains(".")) n = n.replace(",", "");
                    else n = n.replace(',', '.');
                    return Double.parseDouble(n);
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }
}
