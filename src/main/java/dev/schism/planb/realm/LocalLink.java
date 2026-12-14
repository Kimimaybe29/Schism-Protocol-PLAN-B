package dev.schism.planb.realm;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.configuration.*;
import net.minecraft.network.protocol.cookie.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.login.*;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.core.Direction;

/**
 * Optional loopback-only vanilla transport. Each copy lives IN its own Knot.
 * The client is intentionally not a complete LocalPlayer/ClientLevel.
 */
final class LocalLink implements AutoCloseable {
    private final Connection wire;
    private final ArrayBlockingQueue<Packet<?>> pending = new ArrayBlockingQueue<>(4096);
    private final RegistryDataCollector registries = new RegistryDataCollector();
    private final EventLoopGroupHolder nio = EventLoopGroupHolder.remote(false);
    private volatile boolean accepting = true;
    private volatile String phase = "NEW";
    private Input last;
    private PositionMoveRotation pose = new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0, 0);
    private boolean positioned, receivedRegistryData, loaded, grounded;
    private int entity;
    private RegistryAccess.Frozen access;
    private Terrain terrain;

    LocalLink(Connection wire) { this.wire = wire; }

    void connect(User user, int port) throws Exception {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("invalid local port");
        Bootstrap.bootStrap();
        phase = "LOGIN";
        var channel = Connection.connect(new InetSocketAddress("127.0.0.1", port), nio, wire);
        if (!channel.await(4, TimeUnit.SECONDS) || !channel.isSuccess()) {
            channel.channel().close();
            throw new IllegalStateException("loopback connection failed", channel.cause());
        }
        wire.initiateServerboundPlayConnection("127.0.0.1", port, listener(ClientLoginPacketListener.class));
        wire.send(new ServerboundHelloPacket(user.getName(), user.getProfileId()));
    }

    // The protocol interfaces contain hundreds of handlers. Dispatch packets by
    // their actual runtime type and leave vanilla default methods intact.
    private <T extends PacketListener> T listener(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> {
                    if (method.isDefault()) return InvocationHandler.invokeDefault(self, method,
                            args == null ? new Object[0] : args);
                    switch (method.getName()) {
                        case "equals": return self == args[0];
                        case "hashCode": return System.identityHashCode(self);
                        case "toString": return "PlanB-" + Worker.id() + "-" + type.getSimpleName();
                        case "isAcceptingMessages": return accepting && wire.isConnected();
                        case "onDisconnect": accepting = false; phase = "DISCONNECTED"; return null;
                    }
                    if (args != null && args.length == 1 && args[0] instanceof Packet<?> packet) {
                        // Compression takes effect immediately, before the next Netty read.
                        if (packet instanceof ClientboundLoginCompressionPacket c)
                            wire.setupCompression(c.getCompressionThreshold(), false);
                        else if (!pending.offer(packet)) reject("QUEUE_LIMIT");
                        return null;
                    }
                    throw new UnsupportedOperationException(method.toString());
                }));
    }

    private void reject(String why) {
        accepting = false;
        phase = why;
        if (wire.isConnected()) wire.disconnect(Component.literal("Plan B: " + why));
    }

    private void accept(Packet<?> p) {
        switch (p) {
            case ClientboundHelloPacket ignored -> reject("AUTH_NOT_SUPPORTED");
            case ClientboundLoginDisconnectPacket ignored -> reject("LOGIN_REJECTED");
            case ClientboundDisconnectPacket ignored -> reject("DISCONNECTED");
            case ClientboundTransferPacket ignored -> reject("TRANSFER_DISABLED");
            case ClientboundResourcePackPushPacket ignored -> reject("RESOURCE_PACK_DISABLED");
            case ClientboundCodeOfConductPacket ignored -> reject("MANUAL_TERMS_REQUIRED");
            case ClientboundCustomQueryPacket query ->
                    wire.send(new ServerboundCustomQueryAnswerPacket(query.transactionId(), null));
            case ClientboundCookieRequestPacket request ->
                    wire.send(new ServerboundCookieResponsePacket(request.key(), null));
            case ClientboundLoginFinishedPacket ignored -> {
                phase = "CONFIG";
                wire.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND,
                        listener(ClientConfigurationPacketListener.class));
                wire.send(ServerboundLoginAcknowledgedPacket.INSTANCE);
                wire.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
                wire.send(new ServerboundClientInformationPacket(ClientInformation.createDefault()));
            }
            case ClientboundSelectKnownPacks ignored -> wire.send(new ServerboundSelectKnownPacks(List.of()));
            case ClientboundRegistryDataPacket reg -> {
                receivedRegistryData = true;
                registries.appendContents(reg.registry(), reg.entries());
            }
            case ClientboundUpdateTagsPacket tags -> registries.appendTags(tags.tags());
            case ClientboundFinishConfigurationPacket ignored -> {
                // The local codec harness has no dynamic registries or game world.
                // An actual server sends registry data; never swallow its decode errors.
                var base = ClientRegistryLayer.createRegistryAccess().compositeAccess();
                RegistryAccess.Frozen frozen = receivedRegistryData
                        ? registries.collectGameRegistries(ResourceProvider.EMPTY, base, false)
                        : base;
                access = frozen;
                var decorate = RegistryFriendlyByteBuf.decorator(frozen);
                wire.setupInboundProtocol(GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorate),
                        listener(ClientGamePacketListener.class));
                wire.send(ServerboundFinishConfigurationPacket.INSTANCE);
                wire.setupOutboundProtocol(GameProtocols.SERVERBOUND_TEMPLATE.bind(decorate,
                        new GameProtocols.Context() {
                            public boolean hasInfiniteMaterials() { return false; }
                            public boolean canUseCommandBlocks() { return false; }
                        }));
                phase = "PLAY";
            }
            case ClientboundBundlePacket bundle -> {
                for (var packet : bundle.subPackets()) if (accepting) accept(packet);
            }
            case ClientboundKeepAlivePacket ping -> wire.send(new ServerboundKeepAlivePacket(ping.getId()));
            case ClientboundPingPacket ping -> wire.send(new ServerboundPongPacket(ping.getId()));
            case ClientboundChunkBatchFinishedPacket ignored -> wire.send(new ServerboundChunkBatchReceivedPacket(2));
            case ClientboundLoginPacket login -> {
                entity = login.playerId();
                terrain = new Terrain(access);
                terrain.reset(login.commonPlayerSpawnInfo());
            }
            case ClientboundRespawnPacket respawn -> {
                terrain.reset(respawn.commonPlayerSpawnInfo());
                positioned = grounded = loaded = false;
                phase = "RESPAWN";
            }
            case ClientboundLevelChunkWithLightPacket col -> terrain.load(col);
            case ClientboundForgetLevelChunkPacket col -> terrain.forget(col.pos());
            case ClientboundBlockUpdatePacket edit -> terrain.update(edit.getPos(), edit.getBlockState());
            case ClientboundSectionBlocksUpdatePacket edits -> edits.runUpdates(terrain::update);
            case ClientboundSetEntityMotionPacket change -> {
                if (change.id() == entity) pose = new PositionMoveRotation(pose.position(), change.movement(),
                        pose.yRot(), pose.xRot());
            }
            case ClientboundSetHealthPacket hp -> {
                if (hp.getHealth() <= 0) reject("DEAD");
            }
            case ClientboundPlayerPositionPacket target -> {
                pose = PositionMoveRotation.calculateAbsolute(pose, target.change(), target.relatives());
                var v = pose.position();
                wire.send(new ServerboundAcceptTeleportationPacket(target.id(), v.x, v.y, v.z, pose.yRot(), pose.xRot()));
                grounded = false;
                positioned = true;
                phase = "POSITIONED";
            }
            case ClientboundStartConfigurationPacket ignored -> reject("RECONFIGURE_UNSUPPORTED");
            default -> { /* No world rendering, chat, automation or cookie storage. */ }
        }
    }

    void tick(Input input) {
        if (!accepting) return;
        if (!wire.isConnected()) { reject("DISCONNECTED"); return; }
        for (int n = 0; n < 256 && accepting; n++) {
            var packet = pending.poll();
            if (packet == null) break;
            accept(packet);
        }
        if (accepting && positioned) {
            if (!input.equals(last)) {
                wire.send(new ServerboundPlayerInputPacket(input));
                last = input;
            }
            if (terrain != null) advance(input);
            wire.send(ServerboundClientTickEndPacket.INSTANCE);
        }
        if (accepting) wire.tick();
    }

    // Intentional bounded movement model for dry, solid terrain in the lab.
    // The host never reads or writes the server world for simulation.
    private void advance(Input keys) {
        var at = pose.position();
        var speed = pose.deltaMovement();
        var box = new AABB(at.x - .3, at.y, at.z - .3, at.x + .3, at.y + 1.8, at.z + .3);
        double dx = speed.x + ((keys.right() ? 1 : 0) - (keys.left() ? 1 : 0)) * .12;
        double dz = speed.z + ((keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0)) * .12;
        double dy = grounded && keys.jump() ? .42 : Math.max(-3.92, (speed.y - .08) * .98);
        if (!Double.isFinite(dx + dy + dz) || Math.max(Math.max(Math.abs(dx), Math.abs(dz)), Math.abs(dy)) > 8) {
            reject("INVALID_VELOCITY"); return;
        }
        var solids = terrain.shapes(box.expandTowards(dx, dy, dz));
        if (solids == null) return;
        if (!loaded) {
            wire.send(new ServerboundPlayerLoadedPacket());
            loaded = true;
        }
        double y = Shapes.collide(Direction.Axis.Y, box, solids, dy);
        double x = Shapes.collide(Direction.Axis.X, box.move(0, y, 0), solids, dx);
        double z = Shapes.collide(Direction.Axis.Z, box.move(x, y, 0), solids, dz);
        grounded = dy < 0 && Math.abs(dy - y) > 1e-7;
        boolean wall = Math.abs(dx - x) > 1e-7 || Math.abs(dz - z) > 1e-7;
        double drag = grounded ? .546 : .91;
        pose = new PositionMoveRotation(at.add(x, y, z),
                new Vec3(wall ? 0 : speed.x * drag, y == dy ? y : 0, wall ? 0 : speed.z * drag),
                pose.yRot(), pose.xRot());
        phase = grounded ? "GROUND" : "FALL";
        wire.send(new ServerboundMovePlayerPacket.Pos(pose.position(), grounded, wall));
    }

    String status() { return phase; }
    @Override public void close() {
        reject("CLOSED");
        pending.clear();
        nio.eventLoopGroup().shutdownGracefully(0, 1, TimeUnit.SECONDS).awaitUninterruptibly(2000);
    }
}
