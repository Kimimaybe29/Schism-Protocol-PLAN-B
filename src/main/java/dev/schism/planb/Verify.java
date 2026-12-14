package dev.schism.planb;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.BlockHitResult;

public final class Verify implements FabricClientGameTest {
    private static final long SEED = 20261214L;
    private static final long DURATION_SECONDS = Long.getLong("schism.planb.testSeconds", 120);
    private static final int SWAPS = 12;

    private record Proof(UUID a, UUID b, int aEntity, int bEntity, BlockPos spot, BlockPos bSpot, BlockPos target, double zA, double zB) {}

    @Override public void runTest(ClientGameTestContext context) {
        if (Boolean.getBoolean("schism.planb.external")) {
            LocalhostVerify.run(context);
            return;
        }
        if (!Boolean.getBoolean("schism.planb.integration") || !FabricLoader.getInstance().isDevelopmentEnvironment()) return;
        var log = PlanB.LOG;
        try (var world = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> {
            settings.setSeed(Long.toString(SEED));
            settings.setGameMode(WorldCreationUiState.SelectedGameMode.SURVIVAL);
            settings.getGameRules().set(GameRules.SPAWN_MOBS, false, null);
            settings.getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, null);
        }).create()) {
            var server = world.getServer();
            world.getConnection().waitForChunksDownload();
            var host = context.computeOnClient(mc -> mc.player.getUUID());
            int port = server.computeOnServer(s -> {
                if (s.isPublished() || s.getPlayerList().getPlayers().size() != 1) throw new AssertionError("not private");
                if (s.overworld().getSeed() != SEED
                        || !(s.overworld().getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator))
                    throw new AssertionError("not the natural 20261214 world");
                try {
                    var loopback = InetAddress.getByName("127.0.0.1");
                    int local;
                    try (var socket = new ServerSocket(0, 1, loopback)) { local = socket.getLocalPort(); }
                    s.getConnection().startTcpServerListener(loopback, local);
                    s.setUsesAuthentication(false);
                    s.getPlayerList().getPlayer(host).setGameMode(GameType.SPECTATOR);
                    return local;
                } catch (IOException e) { throw new IllegalStateException(e); }
            });
            try {
                context.runOnClient(mc -> PlanB.current().connect(port));
                server.waitFor(s -> s.getPlayerList().getPlayers().size() == 3, 900);
                var proof = server.computeOnServer(s -> {
                    var list = s.getPlayerList();
                    var a = list.getPlayerByName("PlanB_A");
                    var b = list.getPlayerByName("PlanB_B");
                    if (a == null || b == null || a.isSpectator() || b.isSpectator() || a.isCreative() || b.isCreative()
                            || a.connection == b.connection || a.getUUID().equals(b.getUUID())
                            || !list.getPlayer(host).isSpectator())
                        throw new AssertionError("missing two live players + spectator");
                    var level = s.overworld();
                    var origin = a.blockPosition();
                    BlockPos spot = findSpot(level, origin);
                    BlockPos bSpot = null;
                    for (int dx = 2; dx <= 10 && bSpot == null; ++dx) {
                        for (int dz = -10; dz <= 10 && bSpot == null; ++dz) {
                            var column = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, spot.offset(dx, 0, dz));
                            for (int dy = -5; dy <= 5; ++dy) {
                                var pos = column.offset(0, dy, 0);
                                if (stand(level, pos) && stand(level, pos.south()) && stand(level, pos.south().south())
                                        && clear(level, pos.above().above())) { bSpot = pos; break; }
                            }
                        }
                    }
                    if (bSpot == null) throw new AssertionError("no B walking strip near A " + spot);
                    int x = spot.getX(), y = spot.getY(), z = spot.getZ();
                    a.getInventory().setItem(0, new ItemStack(Items.STONE_SHOVEL));
                    b.getInventory().setItem(4, new ItemStack(Items.WOODEN_AXE));
                    a.getInventory().setSelectedSlot(0);
                    b.getInventory().setSelectedSlot(4);
                    a.connection.send(new ClientboundSetHeldSlotPacket(0));
                    b.connection.send(new ClientboundSetHeldSlotPacket(4));
                    a.setHealth(11); b.setHealth(17);
                    a.connection.teleport(x + .5, y + .02, z + .5, 0, 0);
                    b.connection.teleport(bSpot.getX() + .5, bSpot.getY() + .02, bSpot.getZ() + .5, 0, 0);
                    list.getPlayer(host).connection.teleport(x + .5, y + 5, z + .5, 0, 30);
                    return new Proof(a.getUUID(), b.getUUID(), a.getId(), b.getId(), spot, bSpot, spot.south().below(), z + .5, bSpot.getZ() + .5);
                });
                log.info("PLAN_B_NATURAL seed={} scene={} target={}, two clients and one spectator", SEED, proof.spot, proof.target);

                server.waitFor(s -> {
                    var a = s.getPlayerList().getPlayer(proof.a); var b = s.getPlayerList().getPlayer(proof.b);
                    return a.onGround() && b.onGround() && Math.abs(a.getY() - proof.spot.getY()) < .001;
                }, 300);
                bind(context, proof, false, 0);
                log.info("PLAN_B_BIND initial A camera/HUD rendered");
                var brokenBy = new AtomicReference<UUID>();
                PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
                    if (pos.equals(proof.target)) brokenBy.set(player.getUUID());
                });
                final long started = System.nanoTime();
                final long interval = TimeUnit.SECONDS.toNanos(DURATION_SECONDS) / SWAPS;
                int switches = 0;

                context.getInput().pressKey(InputConstants.KEY_F6);
                context.waitFor(mc -> mc.gui.screen() instanceof LabScreen m && m.page == LabScreen.Page.SELECT, 60);
                context.clickScreenButton("Player B");
                bind(context, proof, true, 4);
                switches++;
                // Test modifier bits at the actual keyboard handler; Fabric TestInput's helper sends zero modifier bits.
                context.runOnClient(mc -> mc.keyboardHandler.keyPress(mc.getWindow().handle(), InputConstants.PRESS,
                        new KeyEvent(InputConstants.KEY_F6, 0, 0x00c0)));
                context.waitFor(mc -> mc.gui.screen() instanceof LabScreen m && m.page == LabScreen.Page.MANAGE, 60);
                context.getInput().pressKey(InputConstants.KEY_ESCAPE);
                assertInventory(context, "B");
                log.info("PLAN_B_GUI selectors F6 and Ctrl+F6; B inventory shown");
                context.getInput().pressKey(InputConstants.KEY_2);
                bind(context, proof, true, 1);
                server.waitFor(s -> s.getPlayerList().getPlayer(proof.b).getInventory().getSelectedSlot() == 1, 100);
                context.getInput().pressKey(InputConstants.KEY_5);
                bind(context, proof, true, 4);
                context.getInput().holdKeyFor(o -> o.keyUp, 10);
                server.waitFor(s -> s.getPlayerList().getPlayer(proof.b).getZ() > proof.zB + .5, 100);
                context.getInput().holdKey(o -> o.keyJump);
                server.waitFor(s -> s.getPlayerList().getPlayer(proof.b).getY() > proof.bSpot.getY() + .2, 100);
                context.getInput().releaseKey(o -> o.keyJump);
                log.info("PLAN_B_JUMP B natural world, routed movement + jump verified on server");
                server.waitFor(s -> s.getPlayerList().getPlayer(proof.b).onGround(), 100);

                waitUntil(context, started + interval);
                context.getInput().holdKey(InputConstants.KEY_F3);
                context.getInput().pressKey(InputConstants.KEY_F6);
                context.waitFor(mc -> mc.gui.screen() instanceof LabScreen m && m.page == LabScreen.Page.SELECT, 60);
                context.getInput().releaseKey(InputConstants.KEY_F3);
                bind(context, proof, false, 0);
                switches++;
                assertInventory(context, "A");
                log.info("PLAN_B_GUI F3+F6 released to A; A inventory shown");
                context.runOnClient(mc -> PlanB.current().aim(0, 58.5));
                context.waitFor(mc -> {
                    var c = mc.getCameraEntity();
                    return c != null && c.pick(4.5, 1, false) instanceof BlockHitResult hit
                            && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(proof.target);
                }, 140);
                context.getInput().holdMouseFor(InputConstants.MOUSE_BUTTON_LEFT, 14);
                server.waitFor(s -> s.overworld().getBlockState(proof.target).isAir(), 120);
                if (!proof.a.equals(brokenBy.get())) throw new AssertionError("natural block break not attributed to A");
                log.info("PLAN_B_BREAK pos={} actor={} normal PlayerAction, fabric after-break event", proof.target, brokenBy.get());
                context.runOnClient(mc -> PlanB.current().aim(0, -58.5));
                context.getInput().holdKeyFor(o -> o.keyDown, 10);
                server.waitFor(s -> s.getPlayerList().getPlayer(proof.a).getZ() < proof.zA - .5, 100);

                for (int i = 2; i < SWAPS; ++i) {
                    waitUntil(context, started + i * interval);
                    context.getInput().pressKey(InputConstants.KEY_Z);
                    boolean b = i % 2 == 0;
                    bind(context, proof, b, b ? 4 : 0);
                    switches++;
                    server.computeOnServer(s -> {
                        var a = s.getPlayerList().getPlayer(proof.a); var peer = s.getPlayerList().getPlayer(proof.b);
                        if (a == null || peer == null || a.getId() != proof.aEntity || peer.getId() != proof.bEntity
                                || a.isDeadOrDying() || peer.isDeadOrDying() || !s.getPlayerList().getPlayer(host).isSpectator()
                                || s.getPlayerList().getPlayers().size() != 3)
                            throw new AssertionError("player disconnected, respawned or lost spectator");
                        return true;
                    });
                    log.info("PLAN_B_SWAP {} elapsed={}s, camera/HUD bound to {}", switches,
                            TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started), b ? "B" : "A");
                }
                waitUntil(context, started + SWAPS * interval);
                server.computeOnServer(s -> {
                    var a = s.getPlayerList().getPlayer(proof.a); var b = s.getPlayerList().getPlayer(proof.b);
                    if (a == null || b == null || a.getId() != proof.aEntity || b.getId() != proof.bEntity
                            || a.isDeadOrDying() || b.isDeadOrDying()) throw new AssertionError("player no longer present");
                    return true;
                });
                log.info("PLAN_B_NATURAL_PASS wallSeconds={} switches={} camera/HUD+slots, read-only inventory A/B, movement+jump, actual natural block break",
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) / 1000.0, switches);
            } finally {
                context.runOnClient(mc -> PlanB.close());
                server.computeOnServer(s -> { s.setUsesAuthentication(true); return true; });
            }
            server.waitFor(s -> s.getPlayerList().getPlayers().size() == 1 && s.getPlayerList().getPlayer(host) != null, 150);
            log.info("PLAN_B_INTEGRATED_PASS host survives both disconnects");
        } catch (Exception e) { throw new IllegalStateException("PLAN B natural world", e); }
    }

    // Only require a narrow path for a physical player, not a flat 35-block rectangle.
    private static BlockPos findSpot(ServerLevel level, BlockPos start) {
        for (int r = 0; r <= 96; ++r) for (int x = -r; x <= r; ++x) for (int z = -r; z <= r; ++z) {
            if (Math.max(Math.abs(x), Math.abs(z)) != r) continue;
            var column = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start.offset(x, 0, z));
            for (int dy = 0; dy >= -9; --dy) {
                var pos = column.offset(0, dy, 0);
                if (!stand(level, pos) || !stand(level, pos.north()) || !stand(level, pos.north().north())
                        || !clear(level, pos.south())) continue;
                var target = pos.south().below();
                var block = level.getBlockState(target);
                if ((block.is(Blocks.DIRT) || block.is(Blocks.GRASS_BLOCK) || block.is(Blocks.SAND) || block.is(Blocks.GRAVEL))
                        && block.isFaceSturdy(level, target, Direction.UP)) return pos;
            }
        }
        throw new AssertionError("no natural survival path near " + start);
    }

    private static boolean clear(ServerLevel level, BlockPos p) {
        var state = level.getBlockState(p);
        return state.getFluidState().isEmpty() && state.getCollisionShape(level, p).isEmpty();
    }
    private static boolean stand(ServerLevel level, BlockPos p) {
        var floor = p.below();
        var state = level.getBlockState(floor);
        return state.getFluidState().isEmpty() && state.isFaceSturdy(level, floor, Direction.UP)
                && clear(level, p) && clear(level, p.above());
    }

    private static void bind(ClientGameTestContext context, Proof proof, boolean b, int slot) {
        context.waitFor(mc -> {
            var view = PlanB.view();
            int expected = b ? proof.bEntity : proof.aEntity;
            return view != null && view.name().equals(b ? "B" : "A") && view.entity() == expected
                    && view.slot() == slot && view.health() == (b ? 17f : 11f)
                    && PlanB.rendered() != null && PlanB.rendered().entity() == expected
                    && PlanB.rendered().slot() == slot
                    && view.items()[b ? 4 : 0].is(b ? Items.WOODEN_AXE : Items.STONE_SHOVEL)
                    && mc.getCameraEntity() == mc.level.getEntity(expected)
                    && mc.gameRenderer.mainCamera().position().distanceToSqr(mc.getCameraEntity().getEyePosition()) < 4;
        }, 160);
    }

    private static void assertInventory(ClientGameTestContext context, String selected) {
        context.getInput().pressKey(o -> o.keyInventory);
        context.waitFor(mc -> mc.gui.screen() instanceof LabScreen page && page.page == LabScreen.Page.INVENTORY
                && page.shownPlayer.equals(selected), 80);
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
    }

    private static void waitUntil(ClientGameTestContext context, long epoch) {
        while (System.nanoTime() < epoch) context.waitTicks(4);
    }
}
