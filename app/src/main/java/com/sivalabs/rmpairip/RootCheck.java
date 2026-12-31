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

    private static Boolean cached;
    private static long cachedAt;

    /** true when `su -c id` answers uid=0 (cached for 10 s - su is slow). */
    public static boolean isRooted() {
        long now = System.currentTimeMillis();
        if (cached != null && now - cachedAt < 10000) return cached;
        boolean r = check();
        cached = r;
        cachedAt = now;
        return r;
    }

    private static boolean check() {
        try {
            Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            p.waitFor();
            if (sb.toString().contains("uid=0")) return true;
        } catch (Throwable ignored) {
        }
        // fall back: an su binary exists (the grant dialog may just not be answered yet)
        for (String path : SU_PATHS) {
            try {
                if (new java.io.File(path).exists()) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static String statusText() {
        return isRooted() ? "Root: rooted" : "Root: not rooted";
    }
}
