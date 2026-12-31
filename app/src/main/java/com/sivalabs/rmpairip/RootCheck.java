package com.sivalabs.rmpairip;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Simple root check: a working `su` (Magisk / KernelSU / SuperSU) or the su binaries on PATH. */
public final class RootCheck {

    private RootCheck() {}

    private static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
            "/data/adb/magisk/magisk", "/data/adb/ksu/bin/ksud"
    };

    private static volatile Boolean cached;
    private static volatile long cachedAt;

    /**
     * true when `su -c id` answers uid=0. Never blocks the caller for long: the answer is cached
     * and a stale value is refreshed on a background thread (an unanswered Magisk prompt must not
     * freeze the UI thread).
     */
    public static boolean isRooted() {
        Boolean c = cached;
        long now = System.currentTimeMillis();
        if (c == null) {
            if (isMainThread()) {
                // never run su on the UI thread: answer with the last known value (false) and
                // ask in the background - the next call sees the real answer
                warmUp();
                return false;
            }
            c = check();
            cached = c;
            cachedAt = now;
            return c;
        }
        if (now - cachedAt > 10000) {
            cachedAt = now;
            Thread t = new Thread(() -> cached = check());
            t.setDaemon(true);
            t.start();
        }
        return c;
    }

    private static boolean isMainThread() {
        try {
            return android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * always evaluates `su` right now (up to the 5 s timeout). Use it only from a background
     * thread - the UI thread must use {@link #isRooted()} or a hoisted value.
     */
    public static boolean isRootedBlocking() {
        boolean r = check();
        cached = r;
        cachedAt = System.currentTimeMillis();
        return r;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean IN_FLIGHT =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** start the su check in the background (call from Application.onCreate, main process only). */
    public static void warmUp() {
        if (cached != null) return;
        if (!IN_FLIGHT.compareAndSet(false, true)) return; // one probe at a time
        Thread t = new Thread(() -> {
            try {
                cached = check();
                cachedAt = System.currentTimeMillis();
            } finally {
                IN_FLIGHT.set(false);
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static boolean check() {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            final Process fp = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(fp.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                } catch (Throwable ignored) {
                }
            });
            reader.setDaemon(true);
            reader.start();
            // an unanswered root prompt must not hang the caller
            if (!p.waitFor(5000, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                p.destroy();
                return false;
            }
            reader.join(500);
            if (sb.toString().contains("uid=0")) return true;
        } catch (Throwable ignored) {
            if (p != null) p.destroy();
        }
        for (String path : SU_PATHS) {
            try {
                if (new java.io.File(path).exists()) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

}
