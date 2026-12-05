package pl.minerbot;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import org.lwjgl.glfw.GLFW;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardEntry;
import net.minecraft.scoreboard.ScoreboardObjective;
import net.minecraft.scoreboard.Team;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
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
    private int goalTicks, scanCooldown, mismatch, dropTimer, rescanTicks;
    private final Map<BlockPos, Integer> blacklist = new HashMap<>();
    private Direction exploreDir = Direction.NORTH;
    private boolean eating;
    private final boolean[] prevKey = new boolean[5];

    // antyblokada
    private Vec3d anchor;
    private int anchorTicks, stuckLevel, jumpTicks, noHitTicks, attackTicks;
    private BlockPos lastAttack;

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
        anchor = null;
        anchorTicks = stuckLevel = jumpTicks = noHitTicks = attackTicks = 0;
        lastAttack = null;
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
        mc.options.jumpKey.setPressed(false);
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

        // kilof na ostatnim użyciu: bez mendingu - stop
        ItemStack pick = p.getInventory().getStack(miningSlot);
        if (lastUse(pick) && !hasMending(pick)) {
            stop(mc, "Kilof na 1 użyciu - stop");
            p.sendMessage(Text.literal("MinerBot: kilof ma 1 użycie i brak mendingu - stop"), true);
            return;
        }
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
            rescanTicks = 0;
        } else if (goal != null && !collecting && ++rescanTicks >= 20) {
            // co sekundę sprawdź, czy nie pojawiła się wyraźnie lepsza ruda (np. po odkryciu żyły)
            rescanTicks = 0;
            if (Vec3d.ofCenter(goal).distanceTo(eye) > 4.3) {
                double cur = OreScan.scoreAt(w, goal, feet, eye, MinerBotMod.cfg.oreWeights());
                BlockPos alt = findOre(p, w);
                if (alt != null && !alt.equals(goal) && lastScore < cur * 0.6) {
                    goal = alt;
                    goalTicks = 0;
                }
            }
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
                    aim = lookAhead(eye, feet, dir);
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
                aim = lookAhead(eye, feet, dir);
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
        if (breakTarget != null && (danger(w, breakTarget) || unbreakable(w, breakTarget))) {
            avoid();
            releaseKeys(mc);
            return;
        }

        boolean aimed = aimAt(p, aim);

        // narzędzie: piasek / żwir -> łopata, reszta -> kilof
        BlockPos toolPos = breakTarget;
        if (mc.crosshairTarget instanceof BlockHitResult cb && cb.getType() == HitResult.Type.BLOCK) {
            toolPos = cb.getBlockPos();
        }
        int want = miningSlot;
        if (toolPos != null) {
            BlockState ts = w.getBlockState(toolPos);
            if (ts.isOf(Blocks.SAND) || ts.isOf(Blocks.RED_SAND) || ts.isOf(Blocks.GRAVEL)) {
                int sh = findShovel(p);
                if (sh >= 0) want = sh;
            }
        }
        if (p.getInventory().selectedSlot != want) p.getInventory().selectedSlot = want;

        if (breakTarget != null && aimed) {
            HitResult hr = mc.crosshairTarget;
            if (hr instanceof BlockHitResult bh && hr.getType() == HitResult.Type.BLOCK) {
                BlockPos hp = bh.getBlockPos();
                if (hp.equals(breakTarget)) {
                    atk = true;
                    mismatch = 0;
                } else if (++mismatch > 15 && !w.getBlockState(hp).isAir() && !danger(w, hp) && !unbreakable(w, hp)
                        && Vec3d.ofCenter(hp).distanceTo(eye) <= 4.5) {
                    atk = true;
                }
            }
        }
        if (walk && aimed) fwd = true;

        // ===== ANTYBLOKADA =====
        BlockPos hitPos = null;
        if (atk && mc.crosshairTarget instanceof BlockHitResult ab && ab.getType() == HitResult.Type.BLOCK) {
            hitPos = ab.getBlockPos();
        }
        // 1) ten sam blok kopany zbyt długo (np. nie do zniszczenia)
        if (hitPos != null && hitPos.equals(lastAttack)) attackTicks++;
        else {
            attackTicks = 0;
            lastAttack = hitPos;
        }
        // 2) jest cel do kopania, ale nie da się w niego trafić (np. stoi coś w celowniku)
        if (breakTarget != null && !atk) noHitTicks++;
        else noHitTicks = 0;
        // 3) idziemy do przodu, ale stoimy w miejscu
        boolean stuck = attackTicks > 300 || noHitTicks > 80;
        if (fwd) {
            if (anchor == null) {
                anchor = p.getPos();
                anchorTicks = 0;
            }
            if (++anchorTicks >= 30) {
                if (p.getPos().squaredDistanceTo(anchor) < 0.16) stuck = true;
                else stuckLevel = 0;
                anchor = p.getPos();
                anchorTicks = 0;
            }
        } else {
            anchor = null;
            anchorTicks = 0;
        }
        if (stuck) {
            unstick();
            attackTicks = 0;
            noHitTicks = 0;
            anchor = null;
            anchorTicks = 0;
        }

        boolean jumping = jumpTicks > 0;
        if (jumping) jumpTicks--;
        mc.options.forwardKey.setPressed(fwd || jumping);
        mc.options.attackKey.setPressed(atk);
        mc.options.jumpKey.setPressed(jumping);
    }

    /** Odblokowanie: 1) skok do przodu, 2) skok + inny kierunek, 3) zawróć. */
    private void unstick() {
        stuckLevel++;
        if (stuckLevel == 1) {
            jumpTicks = 12;
        } else if (stuckLevel == 2) {
            jumpTicks = 12;
            avoid();
        } else {
            avoid();
            avoid();
            stuckLevel = 0;
        }
        status = "Odblokowuję";
    }

    /** Celuje w środek korytarza 3 kratki dalej, żeby hitbox nie zahaczał o rogi. */
    private Vec3d lookAhead(Vec3d eye, BlockPos feet, Direction dir) {
        BlockPos t = feet.offset(dir, 3);
        return new Vec3d(t.getX() + 0.5, eye.y, t.getZ() + 0.5);
    }

    private boolean unbreakable(ClientWorld w, BlockPos pos) {
        BlockState st = w.getBlockState(pos);
        return !st.isAir() && st.getHardness(w, pos) < 0;
    }

    /** Pierwsza łopata z paska skrótów (pomija taką na ostatnim użyciu bez mendingu). */
    private int findShovel(ClientPlayerEntity p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getStack(i);
            if (st.isEmpty() || !st.isIn(ItemTags.SHOVELS)) continue;
            if (lastUse(st) && !hasMending(st)) continue;
            return i;
        }
        return -1;
    }

    /** Narzędzie ma już tylko 1 użycie do zniszczenia. */
    private static boolean lastUse(ItemStack st) {
        return !st.isEmpty() && st.isDamageable() && st.getMaxDamage() - st.getDamage() <= 1;
    }

    private static boolean hasMending(ItemStack st) {
        for (RegistryEntry<Enchantment> e : st.getEnchantments().getEnchantments()) {
            if (e.matchesKey(Enchantments.MENDING)) return true;
        }
        return false;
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

    private double lastScore = Double.MAX_VALUE;

    /** Najlepsza ruda wg wspólnego skanera (patrz OreScan). Zapisuje jej wynik w lastScore. */
    private BlockPos findOre(ClientPlayerEntity p, ClientWorld w) {
        Cfg c = MinerBotMod.cfg;
        OreScan.Hit h = OreScan.scan(w, p.getBlockPos(), p.getEyePos(), c.oreRange, c.oreWeights(), pos -> {
            Integer ex = blacklist.get(pos);
            return ex != null && ex > tickCount;
        });
        lastScore = h == null ? Double.MAX_VALUE : h.score();
        return h == null ? null : h.pos();
    }

    /** Cel, który bot właśnie kopie / do którego idzie (dla tracera). */
    public BlockPos currentGoal() {
        return running && !collecting ? goal : null;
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

    // ---------- SPRZEDAŻ: /sklep -> kompas -> czerwona wełna -> rudy ----------

    private static final String[] SELL_STEPS = {"kompas", "czerwona wełna", "rudy"};

    public void queueSell() {
        String cmd = MinerBotMod.cfg.sellCommand;
        if (cmd == null || cmd.isBlank()) return;
        add(mc -> {
            status = "Sprzedaję w /" + cmd;
            mc.player.networkHandler.sendChatCommand(cmd);
        }, 10);
        add(mc -> sellStep(mc, 0, 0, 0), 4);
        add(mc -> {
            if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) mc.player.closeHandledScreen();
            if (status.startsWith("Sprzedaję")) status = "Kopanie";
        }, 5);
    }

    /**
     * Jeden krok sprzedaży. Jeśli okno jeszcze się nie załadowało / nie zmieniło po poprzednim kliknięciu
     * albo przycisku jeszcze nie ma, ponawia próbę co 4 ticki (aż do sellStepTimeout).
     * stage: 0 = kompas, 1 = czerwona wełna, 2 = rudy.
     */
    private void sellStep(MinecraftClient mc, int stage, int tries, int prevSig) {
        Cfg c = MinerBotMod.cfg;
        if (mc.player == null || mc.interactionManager == null) return;
        ScreenHandler h = mc.player.currentScreenHandler;

        boolean open = h != mc.player.playerScreenHandler;
        boolean stale = stage > 0 && sig(h) == prevSig; // okno jeszcze nie przeskoczyło po kliknięciu
        if (!open || stale) {
            retrySell(mc, stage, tries, prevSig);
            return;
        }

        if (stage == 0) {
            Slot sl = findSlot(h, c.sellMenuItems, c.sellMenuName);
            if (sl == null) {
                retrySell(mc, stage, tries, prevSig);
                return;
            }
            int sg = sig(h);
            click(mc, h, sl);
            status = "Sklep: kompas";
            queue.addFirst(new Step(m -> sellStep(m, 1, 0, sg), 6));
            return;
        }

        if (stage == 1) {
            Slot sl = findSlot(h, c.sellRedItems, c.sellRedName);
            if (sl == null) {
                retrySell(mc, stage, tries, prevSig);
                return;
            }
            int sg = sig(h);
            click(mc, h, sl);
            status = "Sklep: czerwona wełna";
            queue.addFirst(new Step(m -> sellStep(m, 2, 0, sg), 6));
            return;
        }

        // stage 2: rudy, które bot kopie (wybrane w zakładce Kopanie)
        Set<Item> want = new HashSet<>();
        List<String> labels = new ArrayList<>();
        for (Ores o : Ores.values()) {
            if (!c.ores.contains(o.name())) continue;
            want.addAll(Arrays.asList(o.items));
            labels.add(o.label.toLowerCase(Locale.ROOT));
        }
        int clicked = 0;
        // a) rudy widoczne jako przyciski w oknie sklepu -> klik w każdą
        for (Slot sl : h.slots) {
            if (sl.inventory instanceof PlayerInventory) continue;
            ItemStack st = sl.getStack();
            if (st.isEmpty() || !isWantedOre(st, want, labels)) continue;
            for (int i = 0; i < c.sellOreClicks; i++) click(mc, h, sl);
            clicked++;
        }
        // b) okno-skrzynka na wrzucanie: przerzuć rudy z ekwipunku (shift+klik)
        if (clicked == 0 && tries >= 3) {
            for (Slot sl : h.slots) {
                if (!(sl.inventory instanceof PlayerInventory)) continue;
                ItemStack st = sl.getStack();
                if (st.isEmpty() || !want.contains(st.getItem())) continue;
                mc.interactionManager.clickSlot(h.syncId, sl.id, 0, SlotActionType.QUICK_MOVE, mc.player);
                clicked++;
            }
        }
        if (clicked == 0) {
            retrySell(mc, stage, tries, prevSig);
            return;
        }
        status = "Sprzedaż rud (" + clicked + ")";
    }

    private void retrySell(MinecraftClient mc, int stage, int tries, int prevSig) {
        int max = Math.max(5, MinerBotMod.cfg.sellStepTimeout / 4);
        if (tries >= max) {
            sellDiag(mc, stage);
            return;
        }
        queue.addFirst(new Step(m -> sellStep(m, stage, tries + 1, prevSig), 4));
    }

    private void click(MinecraftClient mc, ScreenHandler h, Slot sl) {
        mc.interactionManager.clickSlot(h.syncId, sl.id, 0, SlotActionType.PICKUP, mc.player);
    }

    /** Podpis zawartości okna (do wykrycia, że sklep przeskoczył na kolejną stronę). */
    private int sig(ScreenHandler h) {
        int r = h.syncId;
        for (Slot sl : h.slots) {
            if (sl.inventory instanceof PlayerInventory) continue;
            ItemStack st = sl.getStack();
            r = r * 31 + (st.isEmpty() ? 0 : Registries.ITEM.getId(st.getItem()).hashCode() * 7 + st.getCount());
        }
        return r;
    }

    /** Szuka slotu w górnym oknie: najpierw po id (w kolejności z configu), potem po fragmencie nazwy. */
    private Slot findSlot(ScreenHandler h, List<String> ids, String nameKw) {
        if (ids != null) {
            for (String id : ids) {
                for (Slot sl : h.slots) {
                    if (sl.inventory instanceof PlayerInventory) continue;
                    ItemStack st = sl.getStack();
                    if (!st.isEmpty() && Registries.ITEM.getId(st.getItem()).toString().equals(id)) return sl;
                }
            }
        }
        String kw = nameKw == null ? "" : nameKw.toLowerCase(Locale.ROOT).trim();
        if (!kw.isEmpty()) {
            for (Slot sl : h.slots) {
                if (sl.inventory instanceof PlayerInventory) continue;
                ItemStack st = sl.getStack();
                if (!st.isEmpty() && st.getName().getString().toLowerCase(Locale.ROOT).contains(kw)) return sl;
            }
        }
        return null;
    }

    private boolean isWantedOre(ItemStack st, Set<Item> want, List<String> labels) {
        if (want.contains(st.getItem())) return true;
        String n = st.getName().getString().toLowerCase(Locale.ROOT);
        for (String l : labels) if (n.contains(l)) return true;
        return false;
    }

    /** Nie udało się przejść kroku: pokaż, co jest w oknie, żeby łatwo poprawić config. */
    private void sellDiag(MinecraftClient mc, int stage) {
        status = "Sprzedaż: brak " + SELL_STEPS[Math.min(stage, 2)];
        if (mc.player == null) return;
        ScreenHandler h = mc.player.currentScreenHandler;
        if (h == mc.player.playerScreenHandler) {
            mc.player.sendMessage(Text.literal("MinerBot: sklep się nie otworzył (krok: " + SELL_STEPS[Math.min(stage, 2)] + ")"), false);
            return;
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Slot sl : h.slots) {
            if (sl.inventory instanceof PlayerInventory) continue;
            ItemStack st = sl.getStack();
            if (st.isEmpty() || n++ >= 15) continue;
            sb.append("[").append(sl.id).append("] ")
                    .append(Registries.ITEM.getId(st.getItem()).getPath())
                    .append(" \"").append(st.getName().getString()).append("\"  ");
        }
        mc.player.sendMessage(Text.literal("MinerBot: nie znalazłem: " + SELL_STEPS[Math.min(stage, 2)]
                + ". W oknie: " + sb), false);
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

    /** Kwota czeku: saldo minus rezerwa (zawsze zostaje na koncie), zaokrąglona w dół. */
    private long checkAmount() {
        Cfg c = MinerBotMod.cfg;
        double v = Math.max(0, balance - c.checkReserve);
        long r = Math.max(1, c.checkRound);
        return (long) (Math.floor(v / r) * r);
    }

    public void queueGift() {
        Cfg c = MinerBotMod.cfg;
        if (c.recipient == null || c.recipient.isBlank()) {
            status = "Brak odbiorcy gifta";
            return;
        }
        if (balance < 0) {
            giftLeft = 1200; // nie widać salda na scoreboardzie - spróbuj ponownie za minutę
            status = "Brak salda (Stan konta)";
            return;
        }
        final long amt = checkAmount();
        if (amt < c.minGift) {
            giftLeft = 1200; // za mało na czek - spróbuj ponownie za minutę
            status = "Za mało na czek (min " + Cfg.money(c.minGift) + ", zostaje " + Cfg.money(c.checkReserve) + ")";
            return;
        }
        final double bal = balance;
        if (c.checkCommand != null && !c.checkCommand.isBlank()) {
            add(mc -> {
                status = "Tworzę czek na " + Cfg.money(amt);
                mc.player.sendMessage(Text.literal("[MinerBot] Na koncie " + Cfg.money(bal)
                        + " — tworzę czek na " + Cfg.money(amt) + " (zostaje " + Cfg.money(bal - amt) + ")"), false);
                mc.player.networkHandler.sendChatCommand(c.checkCommand.replace("{amount}", String.valueOf(amt)));
            }, 25);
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
