package dev.schism.planb.realm;

import dev.schism.planb.PlanB;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.User;
import net.minecraft.client.player.ClientInput;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.world.entity.player.Input;

/** These statics are intentionally local to a single Knot target. */
public final class Worker {
    private static String label = "host";
    private static User user;
    private static ClientInput input;
    private static Connection connection;
    private static LocalLink link;
    private static long ticks;
    private static boolean initialized;
    private static int x, y, z;

    public static String id() { return label; }
    public static String name(String label) {
        return Boolean.getBoolean("schism.planb.external") ? ("A".equals(label) ? "SchismB1" : "SchismB2")
                : "PlanB_" + label;
    }
    public static void initializeClient() { initialized = true; }

    private static String start(int slot) {
        if (user != null || slot < 'A' || slot > 'Z') throw new IllegalStateException("bad slot");
        label = Character.toString((char) slot);
        FabricLoader fabric = FabricLoader.getInstance();
        if (!fabric.getGameDir().getFileName().toString().equals(label))
            throw new IllegalStateException("shared game directory " + fabric.getGameDir());
        SharedConstants.tryDetectVersion();
        fabric.getEntrypoints("client", ClientModInitializer.class).stream()
                .filter(PlanB.class::isInstance).findFirst().orElseThrow().onInitializeClient();
        if (!initialized) throw new IllegalStateException("missing Fabric client initializer");
        String name = name(label);
        user = new User(name, UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)),
                "", Optional.empty(), Optional.empty());
        input = new ClientInput();
        connection = new Connection(PacketFlow.CLIENTBOUND);
        if (!(user instanceof RealmIdentity r) || !r.schism$realm().equals(label))
            throw new IllegalStateException("User Mixin was not applied in " + label);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var hello = new ServerboundHelloPacket(user.getName(), user.getProfileId());
            ServerboundHelloPacket.STREAM_CODEC.encode(buf, hello);
            if (!hello.equals(ServerboundHelloPacket.STREAM_CODEC.decode(buf)))
                throw new IllegalStateException("login codec mismatch");
        } finally { buf.release(); }
        return label;
    }

    public static String command(String op, int argument) throws Exception {
        if (op.equals("start")) return start(argument);
        if (user == null) throw new IllegalStateException("closed");
        return switch (op) {
            case "tick" -> {
                if ((argument & ~127) != 0) throw new IllegalArgumentException("input mask");
                input.keyPresses = new Input((argument & 1) != 0, (argument & 2) != 0,
                        (argument & 4) != 0, (argument & 8) != 0, (argument & 16) != 0,
                        (argument & 32) != 0, (argument & 64) != 0);
                input.tick();
                if (link != null) link.tick(input.keyPresses);
                ticks++;
                yield snapshot();
            }
            case "status" -> snapshot();
            case "connect" -> {
                if (link != null) throw new IllegalStateException("already linked");
                link = new LocalLink(connection);
                link.connect(user, argument);
                yield link.status();
            }
            case "link" -> link == null ? "offline" : link.status();
            case "view" -> link == null ? "" : link.view(label);
            case "trace" -> link == null ? "" : link.trace();
            case "align" -> link == null ? "" : link.align();
            case "jumpRoom" -> link == null ? "0" : Double.toString(link.jumpRoom());
            case "yaw" -> { if (link != null) link.turn(argument / 1000f, 0); yield ""; }
            case "pitch" -> { if (link != null) link.turn(0, argument / 1000f); yield ""; }
            case "targetX" -> { x = argument; yield ""; }
            case "targetY" -> { y = argument; yield ""; }
            case "targetZ" -> { z = argument; yield ""; }
            case "mine" -> { if (link != null) link.target(x, y, z, argument); yield ""; }
            case "cancelMine" -> { if (link != null) link.cancelMine(); yield ""; }
            case "slot" -> { if (link != null) link.slot(argument); yield ""; }
            case "close" -> { if (link != null) link.close(); user = null; input = null; connection = null; yield "closed"; }
            default -> throw new IllegalArgumentException(op);
        };
    }

    private static String snapshot() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ServerboundPlayerInputPacket.STREAM_CODEC.encode(buf, new ServerboundPlayerInputPacket(input.keyPresses));
            int mask = buf.getUnsignedByte(0);
            if (!ServerboundPlayerInputPacket.STREAM_CODEC.decode(buf).input().equals(input.keyPresses))
                throw new IllegalStateException("input codec mismatch");
            return ((RealmIdentity)user).schism$realm() + ":" + ticks + ":" + mask;
        } finally { buf.release(); }
    }
}
