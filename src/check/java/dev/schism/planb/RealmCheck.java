package dev.schism.planb;

import java.nio.file.Path;

public final class RealmCheck {
    private static void check(Object value, Object expected) {
        if (!expected.equals(value)) throw new AssertionError("expected " + expected + "; received " + value);
    }
    public static void main(String[] args) throws Exception {
        ClassLoader host = Thread.currentThread().getContextClassLoader();
        try (Pair pair = new Pair(Path.of("players"))) {
            check(pair.status(), "A:0:0 B:0:0");
            check(pair.tick(17), "A:1:17 B:1:0");
            check(pair.tick(64), "A:2:64 B:2:0");
            pair.select(true);
            check(pair.tick(9), "A:3:0 B:3:9");
            check(pair.tick(0), "A:4:0 B:4:0");
            check(Thread.currentThread().getContextClassLoader(), host);
            System.out.println("PLAN_B_ISOLATION_PASS pid=" + ProcessHandle.current().pid() + " " + pair.status());
            LoopbackPeer.verify(pair);
        }
        check(Thread.currentThread().getContextClassLoader(), host);
    }
}
