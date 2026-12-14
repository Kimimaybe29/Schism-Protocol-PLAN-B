package dev.schism.planb;

import com.mojang.blaze3d.platform.InputConstants;
import dev.schism.planb.realm.Worker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class PlanB implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("Schism-Plan-B");
    private static boolean enabled, attempted, second, f3Selection, f3Held;
    private static Pair pair;
    private static int frames;
    private static int labInput = -1;
    private static Throwable error;
    private static RealmView view, rendered;
    private static BlockPos externalMineTarget;
    static void allowExternalMineTarget(BlockPos p) { externalMineTarget = p; }
    static RealmView rendered() { return rendered; }

    static Pair current() {
        if (error != null) throw new IllegalStateException("Realm failure", error);
        if (pair == null) throw new IllegalStateException("No active realms");
        return pair;
    }
    static RealmView view() { return view; }
    public static boolean hasView() { return view != null; }
    static boolean selectedB() { return second; }
    static void select(boolean b) { second = b; }
    static void route(boolean b, int input) { second = b; labInput = input; }
    static void manualInput() { labInput = -1; }
    static void releaseControl() { close(); }

    static String linkSummary() {
        try { return pair == null ? "Not connected" : pair.link(); }
        catch (Exception e) { return "Link error"; }
    }

    public static boolean key(long window, int action, KeyEvent key) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || pair == null || window != mc.getWindow().handle()) return false;
        if (key.key() == InputConstants.KEY_F3) {
            if (action == InputConstants.PRESS) f3Held = true;
            if (action == InputConstants.RELEASE) {
                f3Held = false;
                if (f3Selection) {
                    f3Selection = false;
                    if (mc.gui.screen() instanceof LabScreen page && page.page == LabScreen.Page.SELECT) {
                        select(!second);
                        mc.gui.setScreen(null);
                    }
                    return true;
                }
            }
        }
        if (action != InputConstants.PRESS) return false;
        var screen = mc.gui.screen();
        if (key.key() == InputConstants.KEY_F6 && (screen == null || screen instanceof LabScreen)) {
            final boolean control = key.hasControlDownWithQuirk();
            var page = control ? LabScreen.Page.MANAGE : LabScreen.Page.SELECT;
            f3Selection = !control && (f3Held || mc.options.keyDebugModifier.isDown());
            if (screen instanceof LabScreen existing && existing.page == page && !f3Selection) mc.gui.setScreen(null);
            else mc.gui.setScreen(new LabScreen(page));
            return true;
        }
        if (screen != null || view == null) return false;
        if (key.key() == InputConstants.KEY_Z) {
            select(!second);
            return true;
        }
        if (mc.options.keyInventory.matches(key)) {
            mc.gui.setScreen(new LabScreen(LabScreen.Page.INVENTORY));
            return true;
        }
        for (int i = 0; i < mc.options.keyHotbarSlots.length; i++) if (mc.options.keyHotbarSlots[i].matches(key)) {
            try { pair.heldSlot(i); }
            catch (Exception e) { fail(mc, e); }
            return true;
        }
        return false;
    }

    public static boolean turn(double yaw, double pitch) {
        if (!hasView() || pair == null) return false;
        try { pair.aim(Math.clamp(yaw * .15, -30, 30), Math.clamp(pitch * .15, -30, 30)); }
        catch (Exception e) { fail(Minecraft.getInstance(), e); }
        return true;
    }

    public static void render(GuiGraphicsExtractor gui) {
        var model = view;
        if (model == null) return;
        rendered = model;
        var mc = Minecraft.getInstance();
        var font = mc.font;
        if (mc.gui.screen() == null) {
            int x = gui.guiWidth() / 2, y = gui.guiHeight() / 2;
            gui.fill(x - 4, y, x + 5, y + 1, 0xD8FFFFFF);
            gui.fill(x, y - 4, x + 1, y + 5, 0xD8FFFFFF);
        }
        int left = gui.guiWidth() / 2 - 81;
        int y = gui.guiHeight() - 21;
        gui.fill(left - 3, y - 15, left + 165, y + 18, 0xDA171820);
        String status = "PLAN B " + model.name() + "  HP " + Math.round(model.health()) + "  Food " + model.food();
        gui.centeredText(font, status, gui.guiWidth() / 2, y - 12, 0xFFF1DB9D);
        for (int i = 0; i < 9; ++i) LabScreen.drawSlot(gui, model, i, left + i * 18, y);
    }

    private static int keys(Minecraft mc) {
        if ((!mc.isWindowActive() && !(Boolean.getBoolean("schism.planb.integration") || Boolean.getBoolean("schism.planb.external"))) || mc.gui.screen() != null) return 0;
        var o = mc.options;
        return (o.keyUp.isDown() ? 1 : 0) | (o.keyDown.isDown() ? 2 : 0)
                | (o.keyLeft.isDown() ? 4 : 0) | (o.keyRight.isDown() ? 8 : 0)
                | (o.keyJump.isDown() ? 16 : 0) | (o.keyShift.isDown() ? 32 : 0)
                | (o.keySprint.isDown() ? 64 : 0);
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
            if (Boolean.getBoolean("schism.planb.smoke")) {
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
                return;
            }
            pair.select(second);
            pair.tick(labInput >= 0 ? labInput : keys(mc));
            RealmView incoming = mc.player == null || mc.level == null ? null : RealmView.parse(pair.selectedView());
            if (incoming != null) {
                var remote = mc.level.getEntity(incoming.entity());
                if (remote != null) {
                    if (mc.getCameraEntity() != remote) mc.setCameraEntity(remote);
                    if (mc.gui.screen() == null && mc.options.keyAttack.isDown()) {
                        HitResult hit = remote.pick(4.5, 1, false);
                        if (hit instanceof BlockHitResult target && hit.getType() == HitResult.Type.BLOCK) {
                            var pos = target.getBlockPos();
                            if (!Boolean.getBoolean("schism.planb.external") || pos.equals(externalMineTarget))
                                pair.mine(pos.getX(), pos.getY(), pos.getZ(), target.getDirection().ordinal());
                            else pair.cancelMine();
                        } else pair.cancelMine();
                    } else pair.cancelMine();
                } else if (mc.getCameraEntity() != mc.player) mc.setCameraEntity(mc.player);
            } else if (view != null && mc.player != null) mc.setCameraEntity(mc.player);
            view = incoming;
            if (++frames % 400 == 0) LOG.info("PLAN_B_STATUS {} {}", pair.status(), pair.link());
        } catch (Exception | LinkageError e) { fail(mc, e); }
    }

    private static void fail(Minecraft mc, Throwable e) {
        enabled = false;
        error = e;
        LOG.error("PLAN_B_EXPERIMENT_FAIL", e);
        close();
        if (mc != null && Boolean.getBoolean("schism.planb.smoke")) mc.stop();
    }

    public static void close() {
        var mc = Minecraft.getInstance();
        if (view != null && mc != null && mc.player != null) mc.setCameraEntity(mc.player);
        view = rendered = null;
        if (pair == null) return;
        try { pair.close(); } catch (Exception e) { LOG.error("PLAN_B_CLOSE_FAIL", e); }
        finally { pair = null; }
    }
}
