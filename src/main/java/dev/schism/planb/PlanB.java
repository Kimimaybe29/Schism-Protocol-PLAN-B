package dev.schism.planb;

import dev.schism.planb.realm.Worker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class PlanB implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("Schism-Plan-B");
    private static boolean enabled, attempted;
    private static Pair pair;
    private static int frames;
    private static boolean second, lastSwitch;
    private static int labInput;
    private static Throwable error;

    static Pair current() {
        if (error != null) throw new IllegalStateException("Realm failure", error);
        if (pair == null) throw new IllegalStateException("No active realms");
        return pair;
    }
    static void route(boolean b, int input) { second = b; labInput = input; }

    private static int readKeys(Minecraft mc) {
        if (!mc.isWindowActive() || mc.gui.screen() != null) return 0;
        boolean pressed = InputConstants.isKeyDown(InputConstants.KEY_F8);
        if (pressed && !lastSwitch) {
            second = !second;
            LOG.info("PLAN_B_SELECTED {}", second ? "B" : "A");
            mc.gui.hud.setOverlayMessage(Component.literal("PLAN B | " + (second ? "B" : "A")), false);
        }
        lastSwitch = pressed;
        return (InputConstants.isKeyDown(InputConstants.KEY_I) ? 1 : 0)
                | (InputConstants.isKeyDown(InputConstants.KEY_K) ? 2 : 0)
                | (InputConstants.isKeyDown(InputConstants.KEY_J) ? 4 : 0)
                | (InputConstants.isKeyDown(InputConstants.KEY_L) ? 8 : 0)
                | (InputConstants.isKeyDown(InputConstants.KEY_U) ? 16 : 0);
    }

    @Override public void onInitializeClient() {
        if (!Worker.id().equals("host")) {
            Worker.initializeClient();
            return;
        }
        enabled = Boolean.getBoolean("schism.planb.enabled") && FabricLoader.getInstance().isDevelopmentEnvironment();
        LOG.info("PLAN_B_HOST initialized; lab={}", enabled);
    }

    public static void tick(Minecraft mc) {
        if (!enabled || !mc.isGameLoadFinished()) return;
        try {
            if (!attempted) {
                attempted = true;
                pair = new Pair(mc.gameDirectory.toPath().resolve("plan-b"));
                LOG.info("PLAN_B_REALMS_READY {}", pair.status());
                if (System.getProperty("schism.planb.port") != null)
                    pair.connect(Integer.parseInt(System.getProperty("schism.planb.port")));
            }
            if (pair == null) return;
            boolean smoke = Boolean.getBoolean("schism.planb.smoke");
            if (smoke) {
                pair.select(frames >= 2);
                String actual = pair.tick(17);
                ++frames;
                String expected = "A:" + frames + ":" + (frames <= 2 ? 17 : 0)
                        + " B:" + frames + ":" + (frames <= 2 ? 0 : 17);
                if (!expected.equals(actual)) throw new IllegalStateException(actual);
                if (frames == 4) {
                    LOG.info("PLAN_B_HOST_SMOKE_PASS {}", actual);
                    enabled = false;
                    mc.stop();
                }
            } else {
                int input = Boolean.getBoolean("schism.planb.integration") ? labInput : readKeys(mc);
                pair.select(second);
                pair.tick(input);
                if (++frames % 200 == 0) LOG.info("PLAN_B_STATUS {} {}", pair.status(), pair.link());
            }
        } catch (Exception | LinkageError e) {
            enabled = false;
            error = e;
            LOG.error("PLAN_B_HOST_SMOKE_FAIL", e);
            close();
            if (Boolean.getBoolean("schism.planb.smoke")) mc.stop();
        }
    }

    public static void close() {
        if (pair == null) return;
        try { pair.close(); } catch (Exception e) { LOG.error("PLAN_B_CLOSE_FAIL", e); }
        finally { pair = null; }
    }
}
