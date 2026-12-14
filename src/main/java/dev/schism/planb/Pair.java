package dev.schism.planb;

import java.nio.file.Path;

/** Only the selected realm gets new input. Both realms are stepped. */
public final class Pair implements AutoCloseable {
    private final Realm first, second;
    private boolean selectSecond;

    public Pair(Path root) throws Exception {
        first = new Realm(root, "A");
        Realm b = null;
        try {
            b = new Realm(root, "B");
            first.verifySeparation(b);
            second = b;
        } catch (Throwable failure) {
            if (b != null) try { b.close(); } catch (Exception e) { failure.addSuppressed(e); }
            try { first.close(); } catch (Exception e) { failure.addSuppressed(e); }
            throw failure;
        }
    }

    public void connect(int port) throws Exception {
        first.request("connect", port);
        second.request("connect", port);
    }
    public String link() throws Exception {
        return "A=" + first.request("link", 0) + " B=" + second.request("link", 0);
    }

    public void select(boolean second) { selectSecond = second; }
    public String tick(int mask) throws Exception {
        return first.request("tick", selectSecond ? 0 : mask) + " " +
                second.request("tick", selectSecond ? mask : 0);
    }
    public String status() throws Exception {
        return first.request("status", 0) + " " + second.request("status", 0);
    }

    @Override public void close() throws Exception {
        try (first; second) { /* both resources close, including on failure */ }
    }
}
