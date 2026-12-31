package com.sivalabs.rmpairip;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * PairipJNI self-dumper (github.com/TechnoIndian/PairipJNI) - a small native lib that runs inside
 * the process, waits for the PairIP VM to populate the junk classes and writes the fields to a
 * json file. It ships armeabi-v7a / arm64-v8a / x86 / x86_64 builds, so it also works where our
 * own dump hook (arm64 only) cannot - the 32-bit container.
 *
 * Bundled as libpairipjni.so (System.loadLibrary("pairipjni")); its JNI_OnLoad starts the dump
 * thread. Output: /storage/emulated/0/MT2/dictionary/<name>-<epoch>.json (fallbacks: the app's
 * files/dictionary).
 */
public final class PairipJniDump {

    private PairipJniDump() {}

    public static void load(Context ctx) {
        try {
            System.loadLibrary("pairipjni");
            AppLog.log(ctx, "pairipjni: loaded");
        } catch (Throwable t) {
            AppLog.log(ctx, "pairipjni load failed: " + t);
        }
    }

    private static List<File> dirs(Context ctx) {
        List<File> out = new ArrayList<>();
        try {
            out.add(new File(Environment.getExternalStorageDirectory(), "MT2/dictionary"));
            out.add(new File("/sdcard/MT2/dictionary"));
            out.add(new File(ctx.getFilesDir(), "dictionary"));
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static int countEntries(File f) {
        try {
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
            int c = 0, i = 0;
            while ((i = s.indexOf("\"type\"", i)) >= 0) {
                c++;
                i += 6;
            }
            return c;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static int countText(String s) {
        int c = 0, i = 0;
        while ((i = s.indexOf("\"type\"", i)) >= 0) {
            c++;
            i += 6;
        }
        return c;
    }

    /**
     * The target app's own files/dictionary (root read). On Android 9+ the target app cannot
     * write /sdcard/MT2/dictionary without a storage grant, so PairipJNI falls back to its own
     * files dir - which our app cannot read without su.
     * @return {path, content} or null
     */
    private static String[] rootDump(String pkg) {
        String[] dirs = {
                "/data/user/0/" + pkg + "/files/dictionary",
                "/data/data/" + pkg + "/files/dictionary",
                "/storage/emulated/0/Android/data/" + pkg + "/files/dictionary",
                "/sdcard/Android/data/" + pkg + "/files/dictionary"
        };
        long sinceSec = sinceMs > 0 ? sinceMs / 1000L : 0L;
        for (String d : dirs) {
            String ls = RootShell.sh("ls -t " + d + " 2>/dev/null | head -3");
            for (String name : ls.split("\n")) {
                name = name.trim();
                if (name.isEmpty() || !name.endsWith(".json")) continue;
                // a dump written before this launch belongs to another app / an earlier run
                if (sinceSec > 0) {
                    String mt = RootShell.sh("stat -c %Y '" + d + "/" + name + "' 2>/dev/null");
                    try {
                        long t = Long.parseLong(mt.trim());
                        if (t < sinceSec) continue;
                    } catch (Throwable ignored) {
                    }
                }
                String content = RootShell.sh("cat '" + d + "/" + name + "'");
                if (content != null && content.contains("\"type\"")) {
                    return new String[]{d + "/" + name, content};
                }
            }
        }
        return null;
    }

    /**
     * Copies the newest json written by the PairipJNI dumper to sivalabs/pairip/<pkg>/pairip_dump.json
     * (only when it has more entries than what is there).
     * @return entries of the dump file after the collect
     */
    /** timestamp of the last launch - only a dump written after it counts. */
    private static long sinceMs = 0L;

    /** call right before launching the target app: older json files are ignored. */
    public static void mark() {
        sinceMs = System.currentTimeMillis();
    }

    public static void clearMark() {
        sinceMs = 0L;
    }

    public static int collect(Context ctx, String pkg) {
        try {
            File newest = null;
            boolean newestNameMatch = false;
            for (File d : dirs(ctx)) {
                File[] fs = d.listFiles();
                if (fs == null) continue;
                for (File f : fs) {
                    if (!f.isFile() || !f.getName().endsWith(".json")) continue;
                    // a dump written before the launch belongs to another app / an earlier run
                    if (sinceMs > 0 && f.lastModified() < sinceMs) continue;
                    boolean nameMatch = f.getName().contains(pkg);
                    if (newest == null
                            || (nameMatch && !newestNameMatch)
                            || (nameMatch == newestNameMatch
                                && f.lastModified() > newest.lastModified())) {
                        newest = f;
                        newestNameMatch = nameMatch;
                    }
                }
            }
            int n = newest == null ? 0 : countEntries(newest);
            String rootPath = null;
            String rootContent = null;
            if (n == 0) {
                String[] r = rootDump(pkg);
                if (r != null) {
                    rootPath = r[0];
                    rootContent = r[1];
                    n = countText(rootContent);
                }
            }
            if (n == 0) {
                AppLog.log(ctx, "pairipjni: no dump json for " + pkg
                        + " (/sdcard/MT2/dictionary and the app's files/dictionary are empty)");
                return 0;
            }
            File dir = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip/" + pkg);
            dir.mkdirs();
            File out = new File(dir, "pairip_dump.json");
            int have = countEntries(out);
            if (n <= have) return have;
            if (rootContent != null) {
                try (OutputStream os = new FileOutputStream(out)) {
                    os.write(rootContent.getBytes("UTF-8"));
                }
            } else {
                try (InputStream in = new FileInputStream(newest);
                     OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                }
            }
            try {
                ctx.getSharedPreferences("dumps", 0).edit().remove("json_" + pkg).apply();
            } catch (Throwable ignored) {
            }
            AppLog.log(ctx, "pairipjni dump collected: " + n + " entries from "
                    + (rootPath != null ? rootPath : newest.getName()) + " -> " + out.getAbsolutePath());
            return n;
        } catch (Throwable t) {
            AppLog.log(ctx, "pairipjni collect failed: " + t);
            return 0;
        }
    }
}
