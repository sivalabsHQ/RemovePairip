package com.sivalabs.rmpairip;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Root (su) helpers: install / uninstall / launch / force-stop - everything stays in this app. */
public final class RootShell {

    private RootShell() {}

    public static String sh(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable t) {
            return "error: " + t;
        }
    }

    private static String q(String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    public static String install(String apkPath) {
        return sh("pm install -r -d " + q(apkPath));
    }

    /** base + splits in one install (a split bundle such as split_config.x86_64.apk). */
    public static String installMultiple(java.util.List<String> apkPaths) {
        StringBuilder sb = new StringBuilder("pm install-multiple -r -d");
        for (String p : apkPaths) sb.append(' ').append(q(p));
        return sh(sb.toString());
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
