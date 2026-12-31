package com.sivalabs.rmpairip;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Root (su) helpers: install / uninstall / launch / force-stop - everything stays in this app. */
public final class RootShell {

    private RootShell() {}

    private static final long TIMEOUT_MS = 30000;

    public static String sh(String cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            final Process fp = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(fp.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append('\n');
                } catch (Throwable ignored) {
                }
            });
            reader.setDaemon(true);
            reader.start();
            // a hanging su (unanswered grant dialog) must not block the single-thread executor
            if (!p.waitFor(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                p.destroy();
                return "timeout: " + cmd;
            }
            reader.join(2000);
            return sb.toString().trim();
        } catch (Throwable t) {
            if (p != null) p.destroy();
            return "error: " + t;
        }
    }

    private static String q(String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    public static String install(String apkPath) {
        return sh("pm install -r -d " + q(apkPath));
    }

    /**
     * base + splits in one install (a split bundle such as split_config.x86_64.apk).
     * Android 9 has no `pm install-multiple` ("Unknown command"), so this uses the install
     * session commands: pm install-create -> pm install-write per apk -> pm install-commit.
     */
    public static String installMultiple(java.util.List<String> apkPaths) {
        String create = sh("pm install-create -r -d");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[(\\d+)\\]").matcher(create);
        if (!m.find()) return "install-create: " + create;
        String id = m.group(1);
        for (String p : apkPaths) {
            String name = new java.io.File(p).getName();
            String w = sh("pm install-write " + id + " " + name + " " + q(p));
            if (!w.contains("Success")) {
                sh("pm install-abandon " + id);
                return "install-write " + name + ": " + w;
            }
        }
        return sh("pm install-commit " + id);
    }

    public static String uninstall(String pkg) {
        return sh("pm uninstall " + pkg);
    }

    public static String launch(String pkg) {
        return sh("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
    }

    public static String forceStop(String pkg) {
        return sh("am force-stop " + pkg);
    }
}
