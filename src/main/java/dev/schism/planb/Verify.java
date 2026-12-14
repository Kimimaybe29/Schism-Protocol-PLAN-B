package dev.schism.planb;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

/** Only run by the dedicated development test task in a fresh, temporary world. */
public final class Verify implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        if (!Boolean.getBoolean("schism.planb.integration")
                || !FabricLoader.getInstance().isDevelopmentEnvironment()) return;
        var log = LoggerFactory.getLogger("Schism-Plan-B");
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            world.getConnection().waitForChunksDownload();
            var host = context.computeOnClient(mc -> mc.player.getUUID());
            int port = server.computeOnServer(s -> {
                if (s.isPublished() || s.getPlayerList().getPlayers().size() != 1)
                    throw new AssertionError("not a private test world");
                try {
                    var loopback = InetAddress.getByName("127.0.0.1");
                    int local;
                    try (var socket = new ServerSocket(0, 1, loopback)) { local = socket.getLocalPort(); }
                    // Never open to LAN. This fresh test server dies with the test scope.
                    s.getConnection().startTcpServerListener(loopback, local);
                    s.setUsesAuthentication(false);
                    return local;
                } catch (IOException e) { throw new IllegalStateException(e); }
            });
            try {
                context.runOnClient(mc -> {
                    try { PlanB.current().connect(port); }
                    catch (Exception e) { throw new IllegalStateException(e); }
                });
                context.waitFor(mc -> {
                    try {
                        String link = PlanB.current().link();
                        if (link.contains("REJECTED") || link.contains("DISCONNECTED"))
                            throw new AssertionError(link);
                        return link.equals("A=GROUND B=GROUND");
                    } catch (Exception e) { throw new IllegalStateException(e); }
                }, 800);
                var center = server.computeOnServer(s -> {
                    var list = s.getPlayerList();
                    var a = list.getPlayerByName("PlanB_A");
                    var b = list.getPlayerByName("PlanB_B");
                    if (list.getPlayers().size() != 3 || a == null || b == null || list.getPlayer(host) == null
                            || a == b || a.connection == b.connection || a.getUUID().equals(b.getUUID()))
                        throw new AssertionError("missing independent server players");
                    int x = a.getBlockX(), z = a.getBlockZ();
                    for (int dx = -4; dx <= 7; dx++) for (int dz = -3; dz <= 3; dz++)
                        a.level().setBlockAndUpdate(new BlockPos(x + dx, 239, z + dz), Blocks.STONE.defaultBlockState());
                    a.connection.teleport(x + .5, 242, z + .5, 0, 0);
                    b.connection.teleport(x - 1.5, 242, z + .5, 0, 0);
                    return x + .5;
                });
                context.runOnClient(mc -> PlanB.route(true, 0));
                server.waitFor(s -> {
                    var a = s.getPlayerList().getPlayerByName("PlanB_A");
                    var b = s.getPlayerList().getPlayerByName("PlanB_B");
                    return a != null && b != null && Math.abs(a.getY() - 240) < .0001
                            && Math.abs(b.getY() - 240) < .0001 && a.onGround() && b.onGround();
                }, 200);
                log.info("PLAN_B_LANDED A+B server y=242->240, active=B");
                context.runOnClient(mc -> PlanB.route(false, 8));
                context.waitTicks(20);
                context.runOnClient(mc -> PlanB.route(true, 4));
                context.waitTicks(12);
                context.runOnClient(mc -> PlanB.route(true, 0));
                context.waitTicks(6);
                var proof = server.computeOnServer(s -> {
                    var a = s.getPlayerList().getPlayerByName("PlanB_A");
                    var b = s.getPlayerList().getPlayerByName("PlanB_B");
                    double dxA = a.getX() - center, dxB = b.getX() - (center - 2);
                    if (dxA < 1.8 || dxA > 3.0 || dxB > -.8 || dxB < -2.2)
                        throw new AssertionError("wrong routing: " + dxA + " vs " + dxB);
                    return "3 distinct players, dxA=" + dxA + " dxB=" + dxB;
                });
                log.info("PLAN_B_MOVED {}", proof);
            } finally {
                context.runOnClient(mc -> PlanB.close());
                server.computeOnServer(s -> { s.setUsesAuthentication(true); return true; });
            }
            server.waitFor(s -> s.getPlayerList().getPlayers().size() == 1 && s.getPlayerList().getPlayer(host) != null, 150);
            log.info("PLAN_B_INTEGRATED_PASS host survives both disconnects");
        }
    }
}
