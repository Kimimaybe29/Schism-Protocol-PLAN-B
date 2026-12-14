package dev.schism.planb;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.network.*;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.*;
import net.minecraft.network.protocol.configuration.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.handshake.*;
import net.minecraft.network.protocol.login.*;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.phys.Vec3;

/** A deterministic wire peer, NOT a Minecraft game server or a world. */
final class LoopbackPeer {
    private final Set<String> names = ConcurrentHashMap.newKeySet();
    private final Set<String> held = ConcurrentHashMap.newKeySet();
    private final Set<String> released = ConcurrentHashMap.newKeySet();
    private final AtomicInteger ready = new AtomicInteger();
    private final CountDownLatch finish = new CountDownLatch(1);

    static void verify(Pair pair) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var peer = new LoopbackPeer();
        try (var server = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"));
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(25_000);
            var jobs = List.of(executor.submit(() -> peer.handle(server)), executor.submit(() -> peer.handle(server)));
            try {
                var out = System.out;
                var err = System.err;
                pair.connect(server.getLocalPort());
                require(out == System.out && err == System.err, "child stole host streams");
                pair.select(false);
                int stage = 0;
                for (int step = 0; step < 500 && stage < 3; step++) {
                    for (var job : jobs) if (job.isDone()) job.get();
                    pair.tick(stage == 0 ? 0 : 17);
                    if (stage == 0 && peer.ready.get() == 2) stage = 1;
                    if (stage == 1 && peer.held.contains("PlanB_A")) {
                        require(!peer.held.contains("PlanB_B"), "input leak A -> B");
                        pair.select(true);
                        stage = 2;
                    }
                    if (stage == 2 && peer.held.contains("PlanB_B") && peer.released.contains("PlanB_A")) stage = 3;
                    Thread.sleep(12);
                }
                require(stage == 3, "wire timeout: " + pair.link() + " stage=" + stage);
                require(peer.names.equals(Set.of("PlanB_A", "PlanB_B")), "wrong identities");
                System.out.println("PLAN_B_WIRE_PASS " + pair.link() + " input A->B, A released");
            } finally { peer.finish.countDown(); }
            for (var job : jobs) job.get(5, TimeUnit.SECONDS);
        }
    }

    private static void require(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }

    private String handle(ServerSocket server) throws Exception {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(25_000);
            var src = new DataInputStream(socket.getInputStream());
            var dst = new DataOutputStream(socket.getOutputStream());
            var intent = (ClientIntentionPacket) receive(src, HandshakeProtocols.SERVERBOUND);
            require(intent.intention() == ClientIntent.LOGIN, "not login");
            require(intent.protocolVersion() == SharedConstants.getProtocolVersion(), "wrong protocol");
            var hello = (ServerboundHelloPacket) receive(src, LoginProtocols.SERVERBOUND);
            String name = hello.name();
            require(names.add(name), "duplicate profile");
            send(dst, LoginProtocols.CLIENTBOUND, new ClientboundLoginFinishedPacket(
                    new GameProfile(hello.profileId(), name), UUID.randomUUID()));
            require(receive(src, LoginProtocols.SERVERBOUND) instanceof ServerboundLoginAcknowledgedPacket, "login ack");
            require(receive(src, ConfigurationProtocols.SERVERBOUND) instanceof ServerboundClientInformationPacket, "settings");
            send(dst, ConfigurationProtocols.CLIENTBOUND, new ClientboundSelectKnownPacks(List.of()));
            require(receive(src, ConfigurationProtocols.SERVERBOUND) instanceof ServerboundSelectKnownPacks, "packs");
            send(dst, ConfigurationProtocols.CLIENTBOUND, ClientboundFinishConfigurationPacket.INSTANCE);
            require(receive(src, ConfigurationProtocols.SERVERBOUND) instanceof ServerboundFinishConfigurationPacket, "config ack");
            var decorate = RegistryFriendlyByteBuf.decorator(ClientRegistryLayer.createRegistryAccess().compositeAccess());
            var toClient = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorate);
            var toServer = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorate, new GameProtocols.Context() {
                public boolean hasInfiniteMaterials() { return false; }
                public boolean canUseCommandBlocks() { return false; }
            });
            int id = name.equals("PlanB_A") ? 3 : 7;
            var location = new PositionMoveRotation(new Vec3(id, 64, 0), Vec3.ZERO, 0, 0);
            send(dst, toClient, new ClientboundPlayerPositionPacket(id, location, Set.of()));
            send(dst, toClient, new ClientboundKeepAlivePacket(id));
            boolean positioned = false;
            while (finish.getCount() > 0) {
                Packet<?> packet = receive(src, toServer);
                if (packet instanceof ServerboundAcceptTeleportationPacket teleport) {
                    require(teleport.id() == id && teleport.x() == id && teleport.y() == 64, "position mix-up");
                    positioned = true;
                } else if (packet instanceof ServerboundKeepAlivePacket ping) {
                    require(positioned && ping.getId() == id, "wrong keepalive");
                    ready.incrementAndGet();
                } else if (packet instanceof ServerboundPlayerInputPacket input) {
                    if (input.input().forward() && input.input().jump()) held.add(name);
                    if (!input.input().forward() && held.contains(name)) released.add(name);
                }
                if ((id == 3 && released.contains(name)) || (id == 7 && held.contains(name))) break;
            }
            finish.await(10, TimeUnit.SECONDS);
            return name;
        }
    }

    private static Packet<?> receive(DataInputStream src, ProtocolInfo<?> protocol) throws IOException {
        int n = 0;
        for (int shift = 0; shift <= 14; shift += 7) {
            int b = src.readUnsignedByte();
            n |= (b & 127) << shift;
            if ((b & 128) == 0) {
                require(n > 0 && n < 65536, "invalid packet length");
                byte[] bytes = new byte[n];
                src.readFully(bytes);
                ByteBuf buffer = Unpooled.wrappedBuffer(bytes);
                try { return protocol.codec().decode(buffer); }
                finally { buffer.release(); }
            }
        }
        throw new IOException("bad frame");
    }

    private static <T extends PacketListener> void send(DataOutputStream dst, ProtocolInfo<T> protocol,
                                                       Packet<? super T> packet) throws IOException {
        ByteBuf bytes = Unpooled.buffer();
        try {
            protocol.codec().encode(bytes, packet);
            int size = bytes.readableBytes();
            while (size >= 128) { dst.writeByte((size & 127) | 128); size >>>= 7; }
            dst.writeByte(size);
            bytes.readBytes(dst, bytes.readableBytes());
            dst.flush();
        } finally { bytes.release(); }
    }
}
