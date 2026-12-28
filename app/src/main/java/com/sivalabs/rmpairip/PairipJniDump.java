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

    /**
     * Copies the newest json written by the PairipJNI dumper to sivalabs/pairip/<pkg>/pairip_dump.json
     * (only when it has more entries than what is there).
     * @return entries of the dump file after the collect
     */
    public static int collect(Context ctx, String pkg) {
        try {
            File newest = null;
            for (File d : dirs(ctx)) {
                File[] fs = d.listFiles();
                if (fs == null) continue;
                for (File f : fs) {
                    if (!f.isFile() || !f.getName().endsWith(".json")) continue;
                    if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
                }
            }
            if (newest == null) return 0;
            int n = countEntries(newest);
            if (n == 0) return 0;
            File dir = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip/" + pkg);
            dir.mkdirs();
            File out = new File(dir, "pairip_dump.json");
            int have = countEntries(out);
            if (n <= have) return have;
            try (InputStream in = new FileInputStream(newest);
                 OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
            }
            AppLog.log(ctx, "pairipjni dump collected: " + n + " entries from " + newest.getName());
            return n;
        } catch (Throwable t) {
            AppLog.log(ctx, "pairipjni collect failed: " + t);
            return 0;
        }
    }
}
