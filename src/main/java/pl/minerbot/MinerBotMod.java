package pl.minerbot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class MinerBotMod implements ClientModInitializer {
    public static Cfg cfg;
    public static Bot bot;
    private static KeyBinding openKey;

    @Override
    public void onInitializeClient() {
        cfg = Cfg.load();
        bot = new Bot();
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.minerbot.open", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, "category.minerbot"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (openKey.wasPressed()) {
                if (mc.player != null) mc.setScreen(new MinerBotScreen());
            }
            bot.tick(mc);
            Tracer.tick(mc);
        });
        HudRenderCallback.EVENT.register(Hud::render);
        HudRenderCallback.EVENT.register(Tracer::render);
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> cfg.save());
    }
}
