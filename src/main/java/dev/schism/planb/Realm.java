package dev.schism.planb;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * A private Fabric loader plus its own Knot game classloader. No Minecraft type
 * ever crosses the operational API. Boot and all calls restore the host TCCL.
 */
public final class Realm implements AutoCloseable {
    private final URLClassLoader loader;
    private final ClassLoader target;
    private final Method command;
    private boolean closed;

    public Realm(Path root, String label) throws Exception {
        if (!label.matches("[A-Z]")) throw new IllegalArgumentException("one uppercase letter");
        Path dir = Files.createDirectories(root.resolve(label)).toRealPath();
        List<URL> urls = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator))) {
            Path path = Path.of(entry);
            if (!Files.exists(path)) continue;
            // Keep host-only Fabric API adapters (notably registry sync and
            // client-gametest) out of child boot. Only the bridge mod, loader
            // and MixinExtras are intended to run inside these two realms.
            String name = path.getFileName().toString();
            if (name.endsWith(".jar") && !name.startsWith("fabric-loader-")
                    && !name.startsWith("mixinextras-") && !name.startsWith("schism-plan-b-")) {
                try (var jar = new java.util.zip.ZipFile(path.toFile())) {
                    if (jar.getEntry("fabric.mod.json") != null) continue;
                }
            }
            urls.add(path.toUri().toURL());
        }
        loader = new URLClassLoader("schism-" + label, urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        Thread thread = Thread.currentThread();
        ClassLoader old = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            Class<?> side = loader.loadClass("net.fabricmc.api.EnvType");
            Class<?> knot = loader.loadClass("net.fabricmc.loader.impl.launch.knot.Knot");
            Object bootstrap = knot.getConstructor(side).newInstance(side.getField("CLIENT").get(null));
            String[] launch = {"--gameDir", dir.toString(), "--username", dev.schism.planb.realm.Worker.name(label), "--version", "26.3"};
            target = (ClassLoader)knot.getMethod("init", String[].class).invoke(bootstrap, (Object)launch);
            thread.setContextClassLoader(target);
            Class<?> worker = target.loadClass("dev.schism.planb.realm.Worker");
            if (worker.getClassLoader() != target) throw new IllegalStateException("worker delegated to parent");
            command = worker.getMethod("command", String.class, int.class);
            String result = request("start", label.charAt(0));
            if (!result.equals(label)) throw new IllegalStateException("bad worker identity " + result);
        } catch (Throwable failure) {
            try { loader.close(); } catch (IOException e) { failure.addSuppressed(e); }
            throw failure;
        } finally {
            thread.setContextClassLoader(old);
        }
    }

    public synchronized String request(String action, int argument) throws Exception {
        if (closed) throw new IllegalStateException("closed");
        Thread thread = Thread.currentThread();
        ClassLoader old = thread.getContextClassLoader();
        thread.setContextClassLoader(target);
        try {
            return (String) command.invoke(null, action, argument);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("realm command " + action + " failed", e.getCause());
        } finally {
            thread.setContextClassLoader(old);
        }
    }

    /** Class identity comparisons only. No game objects sent across the boundary. */
    public void verifySeparation(Realm other) throws ClassNotFoundException {
        for (String type : List.of("dev.schism.planb.PlanB", "net.minecraft.client.Minecraft",
                "net.minecraft.client.User", "net.minecraft.client.player.ClientInput",
                "net.minecraft.network.Connection", "net.fabricmc.loader.impl.FabricLoaderImpl",
                "org.spongepowered.asm.mixin.MixinEnvironment")) {
            Class<?> own = Class.forName(type, false, target);
            Class<?> peer = Class.forName(type, false, other.target);
            if (own == peer || own.getClassLoader() == peer.getClassLoader())
                throw new IllegalStateException("shared definition: " + type);
        }
    }

    @Override public synchronized void close() throws Exception {
        if (closed) return;
        try { request("close", 0); }
        finally { closed = true; loader.close(); }
    }
}
