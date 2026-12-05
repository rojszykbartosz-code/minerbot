package pl.minerbot;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class MinerBotScreen extends Screen {
    private static final int W = 340, H = 232;
    private static final String[] TABS = {"Kopanie", "Moduły", "Gracze", "Zarobki", "Wygląd"};
    private static final String[] MOD_NAMES = {"AutoEat", "Kosz", "Wyrzucanie śmieci", "Auto-wylog", "Wylog przy graczu"};
    private static final String[] MOD_DESC = {
            "Je z drugiej ręki, gdy głód ≤ 3 kreski",
            "Wrzuca śmieci do /kosz co 20 minut",
            "Wyrzuca śmieci co 5 s podczas kopania",
            "Wylogowanie przy życiu poniżej 1,5 serca",
            "Wylogowanie, gdy obcy gracz jest w zasięgu"};
    private static final int WHITE = 0xFFE6E6EA, GRAY = 0xFF8A8A94;

    private record Hit(int x, int y, int w, int h, Runnable act) {}
    private record Sl(int id, int x, int y, int w, double min, double max) {}

    private final List<Hit> hits = new ArrayList<>();
    private final List<Sl> sliders = new ArrayList<>();
    private final List<int[]> rows = new ArrayList<>();
    private final List<Hit> rightHits = new ArrayList<>();
    private int tab, bindingModule = -1, dragSlider = -1, ox, oy;
    private float s = 1f;
    private double mx, my;
    private TextFieldWidget field, friendField;

    public MinerBotScreen() {
        super(Text.literal("MinerBot"));
    }

    @Override
    protected void init() {
        field = new TextFieldWidget(textRenderer, 0, 0, 240, 16, Text.literal("Odbiorca"));
        field.setMaxLength(32);
        field.setText(MinerBotMod.cfg.recipient);
        field.setChangedListener(t -> MinerBotMod.cfg.recipient = t.trim());
        friendField = new TextFieldWidget(textRenderer, 0, 0, 170, 16, Text.literal("Friend"));
        friendField.setMaxLength(16);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        MinerBotMod.cfg.save();
    }

    private int acc() {
        return 0xFF000000 | Cfg.PALETTE[MinerBotMod.cfg.guiColor];
    }

    private void txt(DrawContext ctx, String t, int x, int y, int color) {
        ctx.drawText(textRenderer, t, x, y, color, false);
    }

    private void txtR(DrawContext ctx, String t, int xr, int y, int color) {
        ctx.drawText(textRenderer, t, xr - textRenderer.getWidth(t), y, color, false);
    }

    private boolean inside(int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void box(DrawContext ctx, int x, int y, int w, int h, String label, boolean on, Runnable act) {
        boolean hov = inside(x, y, w, h);
        int acc = acc();
        ctx.fill(x, y, x + w, y + h, on ? (0x55000000 | (acc & 0xFFFFFF)) : (hov ? 0xFF26262E : 0xFF1B1B21));
        if (on) ctx.drawBorder(x, y, w, h, acc);
        ctx.drawText(textRenderer, label, x + (w - textRenderer.getWidth(label)) / 2, y + (h - 8) / 2,
                on ? 0xFFFFFFFF : 0xFFB8B8C2, false);
        hits.add(new Hit(x, y, w, h, act));
    }

    private void slider(DrawContext ctx, int id, int x, int y, int w, double v, double min, double max) {
        double f = MathHelper.clamp((v - min) / (max - min), 0, 1);
        ctx.fill(x, y + 4, x + w, y + 6, 0xFF33333B);
        ctx.fill(x, y + 4, x + (int) (w * f), y + 6, acc());
        int tx = x + (int) (w * f) - 2;
        ctx.fill(tx, y + 1, tx + 5, y + 9, 0xFFE8E8EE);
        sliders.add(new Sl(id, x, y - 2, w, min, max));
    }

    private void palette(DrawContext ctx, int x, int y, int selected, boolean gui) {
        for (int i = 0; i < Cfg.PALETTE.length; i++) {
            int sx = x + i * 20;
            ctx.fill(sx, y, sx + 16, y + 12, 0xFF000000 | Cfg.PALETTE[i]);
            if (i == selected) ctx.drawBorder(sx - 1, y - 1, 18, 14, 0xFFFFFFFF);
            final int idx = i;
            hits.add(new Hit(sx, y, 16, 12, () -> {
                if (gui) MinerBotMod.cfg.guiColor = idx;
                else MinerBotMod.cfg.hudColor = idx;
            }));
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        Cfg c = MinerBotMod.cfg;
        Bot bot = MinerBotMod.bot;
        s = c.guiScale;
        ox = (int) ((width / s - W) / 2);
        oy = (int) ((height / s - H) / 2);
        mx = mouseX / s;
        my = mouseY / s;
        hits.clear();
        sliders.clear();
        rows.clear();
        rightHits.clear();

        ctx.getMatrices().push();
        ctx.getMatrices().scale(s, s, 1f);
        int al = ((int) (c.guiOpacity * 255)) << 24;
        int acc = acc();

        ctx.fill(ox, oy, ox + W, oy + H, al | 0x101015);
        ctx.fill(ox, oy, ox + 78, oy + H, al | 0x0A0A0E);
        txt(ctx, "MINERBOT", ox + 8, oy + 10, 0xFFFFFFFF);
        txt(ctx, "anarchia.gg", ox + 8, oy + 21, GRAY);

        for (int i = 0; i < TABS.length; i++) {
            int ty = oy + 42 + i * 22;
            final int idx = i;
            boolean sel = tab == i;
            if (sel) {
                ctx.fill(ox + 4, ty, ox + 74, ty + 18, 0xFF1E1E26);
                ctx.fill(ox + 4, ty, ox + 6, ty + 18, acc);
            }
            txt(ctx, TABS[i], ox + 12, ty + 5, sel ? WHITE : GRAY);
            hits.add(new Hit(ox + 4, ty, 70, 18, () -> tab = idx));
        }
        txt(ctx, "Right Shift = menu", ox + 6, oy + H - 12, 0xFF55555E);

        int cx = ox + 90;
        switch (tab) {
            case 0 -> tabMining(ctx, cx, delta);
            case 1 -> tabModules(ctx, cx);
            case 2 -> tabPlayers(ctx, cx, delta);
            case 3 -> tabEarnings(ctx, cx);
            default -> tabLook(ctx, cx);
        }

        if (bindingModule >= 0) {
            txt(ctx, "Wciśnij klawisz dla: " + MOD_NAMES[bindingModule], cx, oy + H - 12, acc);
        }
        ctx.getMatrices().pop();
    }

    private void tabMining(DrawContext ctx, int cx, float delta) {
        Cfg c = MinerBotMod.cfg;
        Bot bot = MinerBotMod.bot;
        int right = cx + 240;
        txt(ctx, "Kopanie", cx, oy + 10, 0xFFFFFFFF);
        txt(ctx, "Rudy i wysyłanie czeków", cx, oy + 21, GRAY);
        txt(ctx, "Rudy do kopania", cx, oy + 40, GRAY);
        txtR(ctx, "LPM wybór, PPM priorytet %", right, oy + 40, 0xFF55555E);

        Ores[] ores = Ores.values();
        for (int i = 0; i < ores.length; i++) {
            int x = cx + (i % 4) * 61;
            int y = oy + 52 + (i / 4) * 24;
            final String key = ores[i].name();
            boolean on = c.ores.contains(key);
            box(ctx, x, y, 57, 20, "", on, () -> {
                if (!c.ores.remove(key)) c.ores.add(key);
            });
            String nm = ores[i].label;
            txt(ctx, nm, x + (57 - textRenderer.getWidth(nm)) / 2, y + 2, on ? 0xFFFFFFFF : 0xFFB8B8C2);
            String pc = c.prio(key) + "%";
            txt(ctx, pc, x + (57 - textRenderer.getWidth(pc)) / 2, y + 11, on ? acc() : GRAY);
            rightHits.add(new Hit(x, y, 57, 20, () -> {
                int v = c.prio(key) + 10;
                c.priority.put(key, v > 100 ? 10 : v);
            }));
        }

        int y1 = oy + 106;
        txt(ctx, "Odbiorca czeków", cx, y1, GRAY);
        txtR(ctx, "komenda /gift", right, y1, 0xFF55555E);
        field.setPosition(cx, y1 + 12);
        field.setWidth(240);
        field.render(ctx, (int) mx, (int) my, delta);

        int y2 = oy + 146;
        txt(ctx, "Wysyłanie czeku na gifta co", cx, y2, GRAY);
        txtR(ctx, c.giftMinutes + " min", right, y2, WHITE);
        slider(ctx, 0, cx, y2 + 14, 240, c.giftMinutes, 1, 30);

        box(ctx, cx, oy + 178, 240, 22, bot.running ? "Stop" : "Start", bot.running, () -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (bot.running) {
                bot.stop(mc, "Zatrzymano");
            } else {
                bot.start(mc);
                mc.setScreen(null);
            }
        });
        txt(ctx, "Status:  " + bot.status, cx, oy + 206, WHITE);
    }

    private void tabModules(DrawContext ctx, int cx) {
        Cfg c = MinerBotMod.cfg;
        txt(ctx, "Moduły", cx, oy + 10, 0xFFFFFFFF);
        txt(ctx, "Automatyzacja", cx, oy + 21, GRAY);
        for (int i = 0; i < MOD_NAMES.length; i++) {
            int y = oy + 36 + i * 25;
            final int idx = i;
            boolean hov = inside(cx, y, 240, 22);
            ctx.fill(cx, y, cx + 240, y + 22, hov ? 0xFF22222A : 0xFF1A1A20);
            if (bindingModule == i) ctx.drawBorder(cx, y, 240, 22, acc());
            txt(ctx, MOD_NAMES[i], cx + 6, y + 3, WHITE);
            txt(ctx, MOD_DESC[i], cx + 6, y + 12, GRAY);
            String bind = c.binds[i] >= 0 ? InputUtil.fromKeyCode(c.binds[i], 0).getLocalizedText().getString() : "-";
            txtR(ctx, "[" + bind + "]", cx + 240 - 38, y + 7, GRAY);
            boolean on = c.mod(i);
            int sx = cx + 240 - 30, sy = y + 6;
            ctx.fill(sx, sy, sx + 24, sy + 10, on ? acc() : 0xFF33333B);
            int kx = on ? sx + 14 : sx + 2;
            ctx.fill(kx, sy + 2, kx + 8, sy + 8, 0xFFFFFFFF);
            hits.add(new Hit(cx, y, 240, 22, () -> c.setMod(idx, !c.mod(idx))));
            rows.add(new int[]{cx, y, 240, 22, i});
        }
        box(ctx, cx, oy + 164, 118, 20, "Kosz teraz", false,
                () -> MinerBotMod.bot.queueKosz());
        String[] trNames = {"OFF", "tylko cel", "pełny"};
        box(ctx, cx + 122, oy + 164, 118, 20, "Tracer: " + trNames[c.tracerMode], c.tracerMode > 0,
                () -> c.tracerMode = (c.tracerMode + 1) % 3);
        txt(ctx, "Bind: przytrzymaj scroll na module i wciśnij klawisz", cx, oy + 190, GRAY);
        txt(ctx, "(Backspace usuwa bind). Działa po kliknięciu Start.", cx, oy + 201, GRAY);
    }

    private void addFriend() {
        String n = friendField.getText().trim();
        if (n.isEmpty()) return;
        Cfg c = MinerBotMod.cfg;
        if (!c.isFriend(n)) c.friends.add(n);
        friendField.setText("");
    }

    private void tabPlayers(DrawContext ctx, int cx, float delta) {
        Cfg c = MinerBotMod.cfg;
        int right = cx + 240;
        txt(ctx, "Gracze", cx, oy + 10, 0xFFFFFFFF);
        txt(ctx, "Wylog przy graczu i lista friends", cx, oy + 21, GRAY);
        box(ctx, cx, oy + 36, 240, 20, "Wylog przy graczu: " + (c.playerLogout ? "ON" : "OFF"), c.playerLogout,
                () -> c.playerLogout = !c.playerLogout);
        txt(ctx, "Zasięg wykrywania", cx, oy + 66, GRAY);
        txtR(ctx, c.playerRange + " kratek", right, oy + 66, WHITE);
        slider(ctx, 5, cx, oy + 80, 240, c.playerRange, 5, 100);

        txt(ctx, "Friends (nie wywołują wylogu)", cx, oy + 98, GRAY);
        friendField.setPosition(cx, oy + 110);
        friendField.setWidth(170);
        friendField.render(ctx, (int) mx, (int) my, delta);
        box(ctx, cx + 176, oy + 110, 64, 16, "Dodaj", false, this::addFriend);

        int y = oy + 132;
        int shown = Math.min(c.friends.size(), 5);
        for (int i = 0; i < shown; i++) {
            final String f = c.friends.get(i);
            ctx.fill(cx, y, cx + 240, y + 14, 0xFF1A1A20);
            txt(ctx, f, cx + 6, y + 3, WHITE);
            box(ctx, cx + 222, y, 18, 14, "x", false, () -> c.friends.removeIf(n -> n.equalsIgnoreCase(f)));
            y += 16;
        }
        if (c.friends.isEmpty()) txt(ctx, "Brak friendów.", cx, y + 2, GRAY);
        else if (c.friends.size() > shown) txt(ctx, "+" + (c.friends.size() - shown) + " więcej...", cx, y + 2, GRAY);
    }

    private TextFieldWidget activeField() {
        return tab == 0 ? field : (tab == 2 ? friendField : null);
    }

    private void tabEarnings(DrawContext ctx, int cx) {
        Cfg c = MinerBotMod.cfg;
        txt(ctx, "Zarobki", cx, oy + 10, 0xFFFFFFFF);
        txt(ctx, "Dzienne zarobki", cx, oy + 21, GRAY);
        ctx.fill(cx, oy + 38, cx + 116, oy + 70, 0xFF1A1A20);
        ctx.fill(cx + 124, oy + 38, cx + 240, oy + 70, 0xFF1A1A20);
        txt(ctx, "Dzisiaj", cx + 6, oy + 42, GRAY);
        txt(ctx, Cfg.money(c.todayEarned()), cx + 6, oy + 54, WHITE);
        txt(ctx, "Łącznie", cx + 130, oy + 42, GRAY);
        txt(ctx, Cfg.money(c.totalEarned()), cx + 130, oy + 54, WHITE);
        txt(ctx, "Historia dzienna (wszystkie konta)", cx, oy + 82, GRAY);
        int y = oy + 96;
        int n = 0;
        for (String d : c.earnings.descendingKeySet()) {
            if (n++ >= 10) break;
            String[] p = d.split("-");
            String nice = p.length == 3 ? p[2] + "." + p[1] + "." + p[0] : d;
            txt(ctx, nice, cx, y, WHITE);
            txtR(ctx, Cfg.money(c.earnings.get(d)), cx + 240, y, WHITE);
            y += 12;
        }
    }

    private void tabLook(DrawContext ctx, int cx) {
        Cfg c = MinerBotMod.cfg;
        txt(ctx, "Wygląd", cx, oy + 10, 0xFFFFFFFF);
        txt(ctx, "Kolory, rozmiar i przezroczystość", cx, oy + 21, GRAY);

        txt(ctx, "Interfejs (GUI)", cx, oy + 38, WHITE);
        palette(ctx, cx, oy + 50, c.guiColor, true);
        txt(ctx, "Rozmiar interfejsu", cx, oy + 68, GRAY);
        slider(ctx, 1, cx, oy + 80, 240, c.guiScale, 0.7, 1.3);
        txt(ctx, "Przezroczystość interfejsu", cx, oy + 92, GRAY);
        slider(ctx, 2, cx, oy + 104, 240, c.guiOpacity, 0.3, 1.0);

        txt(ctx, "Timer (HUD)", cx, oy + 124, WHITE);
        palette(ctx, cx, oy + 136, c.hudColor, false);
        txt(ctx, "Rozmiar timera", cx, oy + 154, GRAY);
        slider(ctx, 3, cx, oy + 166, 240, c.hudScale, 0.6, 1.6);
        txt(ctx, "Przezroczystość timera", cx, oy + 178, GRAY);
        slider(ctx, 4, cx, oy + 190, 240, c.hudOpacity, 0.3, 1.0);
    }

    private void applySlider(double x) {
        Cfg c = MinerBotMod.cfg;
        for (Sl sl : sliders) {
            if (sl.id() != dragSlider) continue;
            double f = MathHelper.clamp((x - sl.x()) / sl.w(), 0, 1);
            double v = sl.min() + (sl.max() - sl.min()) * f;
            switch (sl.id()) {
                case 0 -> c.giftMinutes = (int) Math.round(v);
                case 1 -> c.guiScale = (float) v;
                case 2 -> c.guiOpacity = (float) v;
                case 3 -> c.hudScale = (float) v;
                case 5 -> c.playerRange = (int) Math.round(v);
                default -> c.hudOpacity = (float) v;
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double x = mouseX / s, y = mouseY / s;
        mx = x;
        my = y;
        TextFieldWidget tf = activeField();
        if (tf != null) {
            boolean in = tf.isMouseOver(x, y);
            tf.setFocused(in);
            if (in) {
                tf.mouseClicked(x, y, button);
                return true;
            }
        }
        if (button == 1) {
            for (Hit h : rightHits) {
                if (x >= h.x() && x < h.x() + h.w() && y >= h.y() && y < h.y() + h.h()) {
                    h.act().run();
                    return true;
                }
            }
        }
        if (button == 2) {
            for (int[] r : rows) {
                if (x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3]) {
                    bindingModule = r[4];
                    return true;
                }
            }
            return true;
        }
        if (button == 0) {
            for (Hit h : hits) {
                if (x >= h.x() && x < h.x() + h.w() && y >= h.y() && y < h.y() + h.h()) {
                    h.act().run();
                    return true;
                }
            }
            for (Sl sl : sliders) {
                if (x >= sl.x() - 2 && x <= sl.x() + sl.w() + 2 && y >= sl.y() && y <= sl.y() + 14) {
                    dragSlider = sl.id();
                    applySlider(x);
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (dragSlider >= 0) {
            applySlider(mouseX / s);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragSlider = -1;
        if (button == 2) bindingModule = -1;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (bindingModule >= 0) {
            MinerBotMod.cfg.binds[bindingModule] = keyCode == GLFW.GLFW_KEY_BACKSPACE ? -1 : keyCode;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) return super.keyPressed(keyCode, scanCode, modifiers);
        if (tab == 2 && friendField.isFocused()
                && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            addFriend();
            return true;
        }
        TextFieldWidget tf = activeField();
        if (tf != null && tf.isFocused() && tf.keyPressed(keyCode, scanCode, modifiers)) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        TextFieldWidget tf = activeField();
        if (tf != null && tf.isFocused()) return tf.charTyped(chr, modifiers);
        return super.charTyped(chr, modifiers);
    }
}
