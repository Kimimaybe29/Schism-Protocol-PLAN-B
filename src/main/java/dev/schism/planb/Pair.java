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

    public boolean selectedB() { return selectSecond; }
    public String selectedName() { return selectSecond ? "B" : "A"; }
    public void select(boolean second) throws Exception {
        if (selectSecond != second) active().request("cancelMine", 0);
        selectSecond = second;
    }
    private Realm active() { return selectSecond ? second : first; }
    public String selectedView() throws Exception { return active().request("view", 0); }
    String trace(boolean forB) throws Exception { return (forB ? second : first).request("trace", 0); }
    String align() throws Exception { return active().request("align", 0); }
    double jumpRoom() throws Exception { return Double.parseDouble(active().request("jumpRoom", 0)); }
    public void aim(double yawDelta, double pitchDelta) throws Exception {
        // Fixed-point input, no references or writable objects cross a ClassLoader.
        active().request("yaw", (int)(yawDelta * 1000.0));
        active().request("pitch", (int)(pitchDelta * 1000.0));
    }
    public void mine(int x, int y, int z, int face) throws Exception {
        active().request("targetX", x);
        active().request("targetY", y);
        active().request("targetZ", z);
        active().request("mine", face);
    }
    public void cancelMine() throws Exception { active().request("cancelMine", 0); }
    public void heldSlot(int slot) throws Exception { active().request("slot", slot); }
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
