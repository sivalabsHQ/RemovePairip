package com.sivalabs.rmpairip;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * One-tap Frida capture setup for a rooted phone: pushes the bundled frida-server (arm, 16.x)
 * to /data/local/tmp/fs32 and starts/stops it on a non-default port (PairIP scans for the
 * standard frida-server name/port).
 */
public final class FridaSetup {

    private static final String ASSET = "frida-server-arm";
    private static final String REMOTE = "/data/local/tmp/fs32";
    public static final int PORT = 27043;

    private FridaSetup() {}

    private static String sh(String cmd) {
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

    public static boolean hasRoot() {
        String out = sh("id");
        return out.contains("uid=0");
    }

    public static boolean isRunning() {
        String out = sh("pidof fs32");
        return !out.isEmpty() && !out.startsWith("error") && !out.contains("not found");
    }

    public static String status() {
        if (!hasRoot()) return "root: not available";
        return "root: ok\nfrida-server: " + (isRunning() ? "running on 127.0.0.1:" + PORT : "stopped");
    }

    /** Copies the bundled frida-server to /data/local/tmp/fs32 and starts it. */
    public static String start(Context ctx) {
        try {
            if (!hasRoot()) return "root not available - a rooted phone is needed";
            File f = new File(ctx.getFilesDir(), "fs32");
            try (InputStream in = ctx.getAssets().open(ASSET);
                 OutputStream os = new FileOutputStream(f)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
            }
            String out = sh("cp " + f.getAbsolutePath() + " " + REMOTE + " && chmod 755 " + REMOTE
                    + " && " + REMOTE + " --version");
            AppLog.log(ctx, "frida push: " + out.replace('\n', ' '));
            if (isRunning()) sh("pkill -f fs32");
            String start = sh("cd /data/local/tmp && (./fs32 -l 127.0.0.1:" + PORT
                    + " >/dev/null 2>&1 &) ; sleep 2; pidof fs32");
            boolean up = !start.isEmpty() && !start.startsWith("error");
            AppLog.log(ctx, "frida start: " + start + " up=" + up);
            return up ? "Frida server started on 127.0.0.1:" + PORT
                    : "Frida server did not start (" + start + ")";
        } catch (Throwable t) {
            AppLog.log(ctx, "frida start failed: " + t);
            return "Frida start failed: " + t;
        }
    }

    public static String stop(Context ctx) {
        String out = sh("pkill -f fs32");
        AppLog.log(ctx, "frida stop: " + out);
        return "Frida server stopped";
    }

    /** The command to run on the PC (adb forward + frida capture). */
    public static String pcCommand(String pkg) {
        return "adb forward tcp:" + PORT + " tcp:" + PORT + "\n"
                + "python3 capture_pairip.py -H 127.0.0.1:" + PORT + " -p " + pkg
                + " -c junk_classes.txt -o pairip.json";
    }
}
