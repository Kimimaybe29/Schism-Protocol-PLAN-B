package dev.schism.planb.realm;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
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
    private int entity, food = 20, selected, actionSequence;
    private long movePackets, heldForward, heldBack, samples, digPackets;
    private String dimension = "";
    private float health = 20;
    private final ItemStack[] inventory = new ItemStack[36];
    private BlockPos mining;
    private Direction face;
    private int mineTicks, mineRequired;
    private RegistryAccess.Frozen access;
    private Terrain terrain;

    LocalLink(Connection wire) { this.wire = wire; Arrays.fill(inventory, ItemStack.EMPTY); }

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
                dimension = login.commonPlayerSpawnInfo().dimension().identifier().toString();
                terrain = new Terrain(access);
                terrain.reset(login.commonPlayerSpawnInfo());
            }
            case ClientboundRespawnPacket respawn -> {
                dimension = respawn.commonPlayerSpawnInfo().dimension().identifier().toString();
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
                health = hp.getHealth();
                food = hp.getFood();
                if (health <= 0) reject("DEAD");
            }
            case ClientboundSetHeldSlotPacket slot -> selected = slot.slot();
            case ClientboundSetPlayerInventoryPacket item -> item(item.slot(), item.contents());
            case ClientboundContainerSetContentPacket menu -> {
                if (menu.containerId() == 0)
                    for (int i = 9; i < Math.min(45, menu.items().size()); i++)
                        item(i >= 36 ? i - 36 : i, menu.items().get(i));
            }
            case ClientboundContainerSetSlotPacket slot -> {
                int i = slot.getSlot();
                if (slot.getContainerId() == 0 && i >= 9 && i < 45)
                    item(i >= 36 ? i - 36 : i, slot.getItem());
            }
            case ClientboundPlayerPositionPacket target -> {
                pose = PositionMoveRotation.calculateAbsolute(pose, target.change(), target.relatives());
                var v = pose.position();
                wire.send(new ServerboundAcceptTeleportationPacket(target.id(), v.x, v.y, v.z, pose.yRot(), pose.xRot()));
                grounded = false;
                cancelMine();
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
            if (terrain != null) {
                ++samples;
                if (input.forward()) ++heldForward;
                if (input.backward()) ++heldBack;
                advance(input);
                mineStep();
            }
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
        double u = (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0);
        double v = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
        double yaw = Math.toRadians(pose.yRot());
        double stride = (keys.shift() ? .04 : keys.sprint() ? .16 : .12) / Math.max(1, Math.hypot(u, v));
        double dx = speed.x + stride * (u * Math.cos(yaw) - v * Math.sin(yaw));
        double dz = speed.z + stride * (u * Math.sin(yaw) + v * Math.cos(yaw));
        double dy = grounded && keys.jump() ? .42 : Math.max(-3.92, (speed.y - .08) * .98);
        if (!Double.isFinite(dx + dy + dz) || Math.max(Math.max(Math.abs(dx), Math.abs(dz)), Math.abs(dy)) > 8) {
            reject("INVALID_VELOCITY"); return;
        }
        var sweep = box.expandTowards(dx, dy, dz);
        boolean stepUp = Boolean.getBoolean("schism.planb.external");
        var solids = terrain.shapes(stepUp ? sweep.expandTowards(0, .61, 0) : sweep);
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
        if (stepUp && wall && grounded && (dx != 0 || dz != 0)) {
            double lift = Shapes.collide(Direction.Axis.Y, box, solids, .6);
            if (lift > .05) {
                var lifted = box.move(0, lift, 0);
                var sx = Shapes.collide(Direction.Axis.X, lifted, solids, dx);
                var sz = Shapes.collide(Direction.Axis.Z, lifted.move(sx, 0, 0), solids, dz);
                if (sx * sx + sz * sz > x * x + z * z + 1e-5) {
                    var drop = Shapes.collide(Direction.Axis.Y, lifted.move(sx, 0, sz), solids, dy - lift);
                    x = sx; z = sz; y = lift + drop;
                    wall = Math.abs(dx - x) > 1e-7 || Math.abs(dz - z) > 1e-7;
                }
            }
        }
        double drag = grounded ? .546 : .91;
        pose = new PositionMoveRotation(at.add(x, y, z),
                new Vec3(wall ? 0 : speed.x * drag, y == dy ? y : 0, wall ? 0 : speed.z * drag),
                pose.yRot(), pose.xRot());
        phase = grounded ? "GROUND" : "FALL";
        ++movePackets;
        wire.send(new ServerboundMovePlayerPacket.PosRot(pose.position(), pose.yRot(), pose.xRot(), grounded, wall));
    }

    void turn(float yaw, float pitch) {
        if (positioned) pose = new PositionMoveRotation(pose.position(), pose.deltaMovement(),
                (pose.yRot() + yaw) % 360, Math.clamp(pose.xRot() + pitch, -90, 90));
    }

    private void item(int i, ItemStack stack) {
        if (i >= 0 && i < inventory.length) inventory[i] = stack;
    }
    void slot(int slot) {
        if (loaded && slot >= 0 && slot < 9 && selected != slot) {
            cancelMine();
            selected = slot;
            wire.send(new ServerboundSetCarriedItemPacket(slot));
        }
    }

    String view(String player) {
        if (!loaded || !accepting || entity < 1) return "";
        var out = new StringBuilder(player).append(';').append(entity).append(';').append(health)
                .append(';').append(food).append(';').append(selected);
        for (var stack : inventory) {
            out.append(';');
            if (!stack.isEmpty()) out.append(BuiltInRegistries.ITEM.getKey(stack.getItem())).append(',').append(stack.getCount());
        }
        return out.toString();
    }

    void target(int x, int y, int z, int side) {
        if (!loaded || !accepting || terrain == null || side < 0 || side >= 6) return;
        var pos = new BlockPos(x, y, z);
        if (pos.equals(mining)) return;
        cancelMine();
        var block = terrain.block(pos);
        if (block == null || block.isAir() || Vec3.atCenterOf(pos).distanceToSqr(pose.position().add(0, 1.62, 0)) > 4.5 * 4.5) return;
        var hardness = block.getDestroySpeed(EmptyBlockGetter.INSTANCE, pos);
        if (hardness < 0) return;
        var tool = inventory[selected];
        double speed = tool.getDestroySpeed(block);
        if (!grounded) speed /= 5;
        mineRequired = Math.clamp((int)Math.ceil(hardness * (tool.isCorrectToolForDrops(block) || !block.requiresCorrectToolForDrops() ? 30 : 100) / Math.max(speed, .1)), 1, 600);
        mining = pos;
        face = Direction.values()[side];
        mineTicks = 0;
        dig(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK);
    }

    private void mineStep() {
        if (mining == null) return;
        var state = terrain.block(mining);
        if (state == null || state.isAir()) { mining = null; return; }
        if (Vec3.atCenterOf(mining).distanceToSqr(pose.position().add(0, 1.62, 0)) > 4.5 * 4.5) { cancelMine(); return; }
        if (++mineTicks < mineRequired) return;
        dig(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
        mining = null;
    }
    void cancelMine() {
        if (mining != null && accepting) dig(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK);
        mining = null;
    }
    private void dig(ServerboundPlayerActionPacket.Action action) {
        wire.send(new ServerboundPlayerActionPacket(action, mining, face, ++actionSequence));
        ++digPackets;
    }

    double jumpRoom() {
        if (!loaded || terrain == null || !grounded) return 0;
        var p = pose.position();
        var box = new AABB(p.x-.3, p.y, p.z-.3, p.x+.3, p.y+1.8, p.z+.3);
        var solids = terrain.shapes(box.expandTowards(0, 1.28, 0));
        return solids == null ? 0 : Shapes.collide(Direction.Axis.Y, box, solids, 1.28);
    }

    String trace() {
        var p = pose.position();
        return String.format(Locale.ROOT, "%s;%s;%d;%.4f;%.4f;%.4f;%.2f;%d;%d;%d;%d;%d;%d",
                phase, dimension, entity, p.x, p.y, p.z, pose.yRot(), terrain == null ? 0 : terrain.size(),
                movePackets, heldForward, heldBack, samples, digPackets);
    }

    // Choose a clear leg from our own already-loaded terrain. Movement is still from held keys.
    String align() {
        if (terrain == null || !loaded || !accepting) return "not-ready";
        var at = pose.position();
        int best = -1;
        float chosen = pose.yRot();
        for (int i = 0; i < 24; ++i) {
            float a = 15f * i;
            double theta = Math.toRadians(a);
            int score = 0;
            int y = (int)Math.floor(at.y + .12);
            for (int distance = 1; distance <= 36; ++distance) {
                int x = (int)Math.floor(at.x - Math.sin(theta) * distance);
                int z = (int)Math.floor(at.z + Math.cos(theta) * distance);
                boolean clear = false;
                for (int d : new int[]{0, 1, -1}) {
                    var feet = terrain.block(new BlockPos(x, y + d, z));
                    var head = terrain.block(new BlockPos(x, y + d + 1, z));
                    var floor = terrain.block(new BlockPos(x, y + d - 1, z));
                    if (feet != null && head != null && floor != null && !floor.isAir()
                            && floor.getFluidState().isEmpty() && feet.getFluidState().isEmpty() && head.getFluidState().isEmpty()
                            && feet.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()
                            && head.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) {
                        y += d; clear = true; break;
                    }
                }
                if (!clear) break;
                ++score;
            }
            if (score > best) { best = score; chosen = a; }
        }
        turn(chosen - pose.yRot(), -pose.xRot());
        return "yaw=" + chosen + " visibleSafeColumns=" + best;
    }

    String status() { return phase; }
    @Override public void close() {
        reject("CLOSED");
        pending.clear();
        nio.eventLoopGroup().shutdownGracefully(0, 1, TimeUnit.SECONDS).awaitUninterruptibly(2000);
    }
}
