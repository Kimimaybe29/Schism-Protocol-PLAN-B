package dev.schism.planb;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class LocalhostVerify {
    private static final String HOST = "127.0.0.1";
    private static final int PORT = 25565;
    private static final int SECONDS = 300;
    private static final int LEGS = 12;
    private static final int HELD_SECONDS = 14;
    private static final String A = "SchismB1", B = "SchismB2", VIEWER = "SchismBView";

    private record Trace(String phase, String dimension, int entity, Vec3 pos, float yaw,
                         int chunks, long moves, long w, long s, long samples, long digs) {
        static Trace parse(String s) {
            var t = s.split(";");
            if (t.length != 13) throw new IllegalArgumentException("No live worker trace: " + s);
            return new Trace(t[0],t[1],Integer.parseInt(t[2]),new Vec3(Double.parseDouble(t[3]),Double.parseDouble(t[4]),Double.parseDouble(t[5])),
                    Float.parseFloat(t[6]),Integer.parseInt(t[7]),Long.parseLong(t[8]),Long.parseLong(t[9]),Long.parseLong(t[10]),
                    Long.parseLong(t[11]),Long.parseLong(t[12]));
        }
        boolean live() {
            return entity > 0 && chunks > 0 && (phase.equals("GROUND") || phase.equals("FALL"));
        }
    }

    static void run(ClientGameTestContext context) {
        try { verify(context); }
        catch (Exception e) { throw new IllegalStateException("PLAN B localhost verification", e); }
        finally {
            context.runOnClient(mc -> {
                PlanB.close();
                if (mc.getConnection() != null) mc.disconnect(new TitleScreen(), false);
            });
            context.waitFor(mc -> mc.getConnection() == null && mc.level == null, 80);
        }
    }

    private static void verify(ClientGameTestContext context) throws Exception {
        context.waitFor(mc -> mc.isGameLoadFinished() && mc.gui.screen() instanceof TitleScreen, 400);
        context.runOnClient(mc -> {
            if (!mc.getUser().getName().equals(VIEWER))
                throw new IllegalStateException("Refusing to connect with a non-test profile: " + mc.getUser().getName());
            var title = mc.gui.screen();
            var data = new ServerData("Schism B fixed loopback", HOST + ":" + PORT, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(title, mc, new ServerAddress(HOST, PORT), data, false, null);
        });
        context.waitFor(mc -> {
            if (mc.gui.screen() instanceof DisconnectedScreen) throw new AssertionError("localhost refused the fixed observer profile");
            return mc.level != null && mc.player != null && mc.gui.screen() == null;
        }, 600);
        context.runOnClient(mc -> {
            if (mc.getSingleplayerServer() != null || mc.getConnection() == null)
                throw new IllegalStateException("Not the existing server");
            PlanB.current().connect(PORT);
        });

        waitWorkers(context);
        var initialA = snapshot(context, false);
        var initialB = snapshot(context, true);
        if (initialA.entity == initialB.entity || !initialA.dimension.equals(initialB.dimension))
            throw new AssertionError("Not two independent players in one world");
        var mode = context.computeOnClient(mc -> mc.gameMode.getPlayerMode().getName());
        PlanB.LOG.info("PLAN_B_LOCAL_JOIN endpoint={} names={},{} viewer={} mode={} dimension={} entityA={} entityB={} positions={} / {}",
                HOST + ":" + PORT, A, B, VIEWER, mode, initialA.dimension, initialA.entity, initialB.entity, initialA.pos, initialB.pos);
        if (Boolean.getBoolean("schism.planb.supplement")) {
            jumpSupplement(context, initialA);
            return;
        }
        long start = System.nanoTime();
        int switchCount = 0, movementPass = 0, projectionPass = 0, inventoryPass = 0, jumpObserved = 0;
        boolean selectedB = false;
        for (int leg = 0; leg < LEGS; leg++) {
            waitUntil(context, start + TimeUnit.SECONDS.toNanos(leg * (SECONDS / LEGS)));
            boolean b = leg % 2 == 1;
            if (leg == 1) {
                context.getInput().pressKey(InputConstants.KEY_F6);
                context.waitFor(mc -> mc.gui.screen() instanceof LabScreen m && m.page == LabScreen.Page.SELECT, 80);
                context.clickScreenButton("Player B");
                switchCount++;
            } else if (b != selectedB) {
                context.getInput().pressKey(InputConstants.KEY_Z);
                switchCount++;
            }
            selectedB = b;
            context.waitFor(mc -> PlanB.selectedB() == b, 80);
            var active = snapshot(context, b);
            var inactive = snapshot(context, !b);
            assertSame(initialA, b ? inactive : active);
            assertSame(initialB, b ? active : inactive);
            if (awaitProjection(context, active.entity)) projectionPass++;
            if (leg < 2 && inventory(context, b)) inventoryPass++;
            PlanB.LOG.info("PLAN_B_LOCAL_SWITCH leg={} selected={} wall={} trace={} remote={}", leg, b ? B : A,
                    elapsed(start), active, remote(context, active.entity));
            if (leg < 4) {
                boolean forward = leg < 2;
                if (forward) PlanB.LOG.info("PLAN_B_LOCAL_ALIGN {} {}", b ? B : A, context.computeOnClient(mc -> PlanB.current().align()));
                if (held(context, b, forward)) movementPass++;
                if (forward) considerMining(context, b, b ? initialB : initialA);
            }
            if (leg == 4 || leg == 5) {
                var y = snapshot(context, b).pos.y;
                double peak = y;
                var input = context.getInput();
                input.holdKey(o -> o.keyJump);
                try {
                    for (int i = 0; i < 18; i++) { context.waitTick(); peak = Math.max(peak, snapshot(context, b).pos.y); }
                } finally { input.releaseKey(o -> o.keyJump); }
                if (peak - y > .22) jumpObserved++;
                PlanB.LOG.info("PLAN_B_LOCAL_JUMP actor={} rise={}", b ? B : A, peak - y);
            }
        }
        waitUntil(context, start + TimeUnit.SECONDS.toNanos(SECONDS));
        var endA = snapshot(context, false); var endB = snapshot(context, true);
        assertSame(initialA, endA); assertSame(initialB, endB);
        context.runOnClient(mc -> {
            if (!present(mc, A) || !present(mc, B)) throw new AssertionError("server player list lost a worker");
        });
        PlanB.LOG.info("PLAN_B_LOCAL_OBSERVED wall={} switches={} movementLegs={}/4 projection={}/12 inventory={}/2 jumps={}/2 endA={} endB={}",
                elapsed(start), switchCount, movementPass, projectionPass, inventoryPass, jumpObserved, endA, endB);
        if (movementPass != 4 || projectionPass != LEGS || inventoryPass != 2 || jumpObserved != 2)
            throw new AssertionError("300-second residency complete, but not all interaction gates passed");
        PlanB.LOG.info("PLAN_B_LOCAL_PASS all ordinary-client read/move gates, separately reported mining");
    }

    private static void jumpSupplement(ClientGameTestContext c, Trace start) throws Exception {
        if (!awaitProjection(c, start.entity)) throw new AssertionError("B1 not visible in supplement");
        c.runOnClient(mc -> PlanB.current().align());
        double observedRise = 0;
        for (int attempt=0; attempt<4; ++attempt) {
            var grounded = snapshot(c, false);
            if (!grounded.live()) throw new AssertionError("B1 unavailable");
            double room = c.computeOnClient(mc -> PlanB.current().jumpRoom());
            if (room < .7) {
                final int n = attempt;
                c.runOnClient(mc -> PlanB.current().aim(n == 0 ? 0 : 95, 0));
                c.getInput().holdKeyFor(o -> o.keyUp, 22);
                c.waitTicks(10);
                continue;
            }
            var before = remote(c, start.entity);
            if (before == null) throw new AssertionError("no B1 observer entity");
            double localRise = 0;
            c.getInput().holdKey(o -> o.keyJump);
            try {
                for (int k=0; k<20; ++k) {
                    c.waitTick();
                    localRise = Math.max(localRise, snapshot(c, false).pos.y - grounded.pos.y);
                    var there = remote(c, start.entity);
                    if (there != null) observedRise = Math.max(observedRise, there.y - before.y);
                }
            } finally { c.getInput().releaseKey(o -> o.keyJump); }
            PlanB.LOG.info("PLAN_B_LOCAL_SUPPLEMENT_JUMP actor={} attempt={} pos={} headRoom={} localRise={} serverReplicationRise={}",
                    A, attempt, grounded.pos, room, localRise, observedRise);
            if (observedRise >= .22) {
                PlanB.LOG.info("PLAN_B_LOCAL_SUPPLEMENT_PASS actor={} serverReplicationRise={} noTeleport=true", A, observedRise);
                return;
            }
        }
        throw new AssertionError("B1 no independently observed jump in bounded safe attempts");
    }

    private static void waitWorkers(ClientGameTestContext c) {
        c.waitFor(mc -> {
            try {
                String status = PlanB.current().link();
                if (status.contains("REJECTED") || status.contains("DISCONNECTED") || status.contains("AUTH_NOT_SUPPORTED"))
                    throw new AssertionError("server declined worker links: " + status);
                return trace(false).live() && trace(true).live() && present(mc, A) && present(mc, B);
            } catch (IllegalArgumentException waiting) {
                return false;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, 800);
    }

    // Only called on the render thread or via computeOnClient.
    private static Trace trace(boolean b) throws Exception {
        return Trace.parse(PlanB.current().trace(b));
    }
    private static Trace snapshot(ClientGameTestContext c, boolean b) throws Exception {
        return c.computeOnClient(mc -> trace(b));
    }
    private static void assertSame(Trace before, Trace now) {
        if (!now.live() || before.entity != now.entity || !before.dimension.equals(now.dimension))
            throw new AssertionError("worker changed or disconnected: " + before + " -> " + now);
    }
    private static void waitUntil(ClientGameTestContext c, long at) {
        while (System.nanoTime() < at) c.waitTicks(4);
    }
    private static String elapsed(long start) {
        return String.format(Locale.ROOT, "%.3f", (System.nanoTime()-start)/1e9);
    }
    private static boolean present(Minecraft mc, String name) {
        return mc.getConnection() != null && mc.getConnection().getOnlinePlayers().stream()
                .anyMatch(x -> x.getProfile().name().equals(name));
    }
    private static Vec3 remote(ClientGameTestContext c, int entity) {
        return c.computeOnClient(mc -> {
            var view = mc.level == null ? null : mc.level.getEntity(entity);
            return view == null ? null : view.position();
        });
    }
    private static boolean awaitProjection(ClientGameTestContext c, int target) {
        for (int n = 0; n < 45; n++) {
            if (c.computeOnClient(mc -> {
                var view = PlanB.rendered();
                var entity = mc.level == null ? null : mc.level.getEntity(target);
                return view != null && view.entity() == target && entity != null && mc.getCameraEntity() == entity
                        && mc.gameRenderer.mainCamera().position().distanceToSqr(entity.getEyePosition()) < 4;
            })) return true;
            c.waitTick();
        }
        return false;
    }
    private static boolean inventory(ClientGameTestContext c, boolean b) {
        c.getInput().pressKey(o -> o.keyInventory);
        c.waitTicks(6);
        boolean bound = c.computeOnClient(mc -> mc.gui.screen() instanceof LabScreen screen
                && screen.page == LabScreen.Page.INVENTORY && screen.shownPlayer.equals(b ? "B" : "A"));
        if (c.computeOnClient(mc -> mc.gui.screen() != null)) c.getInput().pressKey(InputConstants.KEY_ESCAPE);
        return bound;
    }

    private static boolean held(ClientGameTestContext c, boolean b, boolean forward) throws Exception {
        var before = snapshot(c, b);
        var other = snapshot(c, !b);
        var remoteBefore = remote(c, before.entity);
        java.util.function.Function<Options, KeyMapping> key = forward ? o -> o.keyUp : o -> o.keyDown;
        long started = System.nanoTime();
        c.getInput().holdKey(key);
        // A jump hold helps on ordinary one-block terrain, not a series of tap movements.
        c.getInput().holdKey(o -> o.keyJump);
        try { waitUntil(c, started + TimeUnit.SECONDS.toNanos(HELD_SECONDS)); }
        finally {
            c.getInput().releaseKey(o -> o.keyJump);
            c.getInput().releaseKey(key);
        }
        c.waitTicks(5);
        var after = snapshot(c, b);
        var inactive = snapshot(c, !b);
        var remoteAfter = remote(c, after.entity);
        long held = forward ? after.w - before.w : after.s - before.s;
        long leaked = forward ? inactive.w - other.w : inactive.s - other.s;
        double dx = after.pos.x - before.pos.x, dz = after.pos.z - before.pos.z;
        double clientTravel = Math.hypot(dx, dz);
        double observed = remoteBefore != null && remoteAfter != null ? Math.hypot(remoteAfter.x-remoteBefore.x,remoteAfter.z-remoteBefore.z) : -1;
        boolean pass = held >= 100 && leaked <= 1 && clientTravel >= 4 && observed >= 3;
        PlanB.LOG.info("PLAN_B_LOCAL_HELD actor={} key={} wall={} holdTicks={} otherTicks={} packets={} ownDelta={} observerDelta={} start={} end={} chunkFrom={} chunkTo={} loadedChunks={} pass={}",
                b ? B : A, forward ? "W" : "S", elapsed(started), held, leaked, after.moves-before.moves, clientTravel,
                observed, before.pos, after.pos, chunk(before.pos), chunk(after.pos), after.chunks, pass);
        return pass;
    }

    private static String chunk(Vec3 p) {
        return "[" + (int)Math.floor(p.x / 16) + "," + (int)Math.floor(p.z / 16) + "]";
    }

    private static void considerMining(ClientGameTestContext c, boolean b, Trace login) throws Exception {
        var at = snapshot(c, b);
        String actor = b ? B : A;
        if (at.pos.distanceTo(login.pos) < 24 || remote(c, at.entity) == null) {
            PlanB.LOG.info("PLAN_B_LOCAL_MINE_SKIP {} insufficient distance or observer terrain", actor);
            return;
        }
        c.runOnClient(mc -> PlanB.current().aim(0, 57));
        c.waitTicks(10);
        // Only an exposed natural-looking grass/dirt patch, with no buildings or other players nearby.
        BlockPos position = c.computeOnClient(mc -> naturalTarget(mc, at.entity));
        if (position == null) {
            PlanB.LOG.info("PLAN_B_LOCAL_MINE_SKIP {} target not demonstrably safe", actor);
        } else {
            c.runOnClient(mc -> PlanB.allowExternalMineTarget(position));
            try { c.getInput().holdMouseFor(InputConstants.MOUSE_BUTTON_LEFT, 20); }
            finally { c.runOnClient(mc -> PlanB.allowExternalMineTarget(null)); }
            boolean broken = c.computeOnClient(mc -> mc.level.getBlockState(position).isAir());
            var after = snapshot(c, b);
            PlanB.LOG.info("PLAN_B_LOCAL_MINE actor={} target={} sentActions={} observerSawAir={}",
                    actor, position, after.digs-at.digs, broken);
        }
        c.runOnClient(mc -> PlanB.current().aim(0, -57));
    }

    private static BlockPos naturalTarget(Minecraft mc, int entity) {
        var level = mc.level;
        var player = level == null ? null : level.getEntity(entity);
        if (player == null || mc.getCameraEntity() != player || !(player.pick(4.5, 1, false) instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK
                || !level.getBlockState(hit.getBlockPos()).is(Blocks.GRASS_BLOCK)) return null;
        var p = hit.getBlockPos();
        for (int dx : new int[]{-6, 6}) for (int dz : new int[]{-6, 6})
            if (!level.hasChunk((p.getX() + dx) >> 4, (p.getZ() + dz) >> 4)) return null;
        for (var peer : level.players())
            if (!peer.getName().getString().equals(A) && !peer.getName().getString().equals(B)
                    && !peer.getName().getString().equals(VIEWER) && peer.distanceToSqr(player) < 36 * 36) return null;
        int exposedGrass = 0;
        for (int dx=-6; dx<=6; dx++) for (int dz=-6; dz<=6; dz++) for(int dy=-1; dy<=3; dy++) {
            var state = level.getBlockState(p.offset(dx, dy, dz));
            if (state.isAir()) continue;
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            if (state.is(Blocks.GRASS_BLOCK)) ++exposedGrass;
            if (!java.util.Set.of("grass_block","dirt","stone","short_grass","tall_grass","fern","dandelion","poppy",
                    "sand","gravel","snow","snow_block","birch_leaves","birch_log","oak_leaves","oak_log").contains(id)) return null;
        }
        return exposedGrass > 36 ? p.immutable() : null;
    }
}
