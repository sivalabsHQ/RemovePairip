package com.sivalabs.rmpairip;

import android.content.Context;
import android.os.Environment;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * File based app log. Android 17 blocks logcat for apps, so our own events are appended to
 * /storage/emulated/0/sivalabs/pairip/rmpairip.log (falls back to the app files dir).
 */
public final class AppLog {

    private static final String NAME = "rmpairip.log";

    private AppLog() {}

    public static File file(Context c) {
        // never create the folder here: a log call must not resurrect a folder the user just
        // deleted (fresh-install cleanup) - use the external log only when it already exists
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
            if (dir.isDirectory() && dir.canWrite()) return new File(dir, NAME);
        } catch (Throwable ignored) {
        }
        if (c == null) return null; // no context (e.g. ApkFiles helper) - nothing to log to
        return new File(c.getFilesDir(), NAME);
    }

    private static final long MAX_BYTES = 2L * 1024 * 1024;

    /** keeps the log bounded: over 2 MB the first half is dropped (the tail is kept). */
    private static void cap(File f) {
        try {
            if (!f.exists() || f.length() <= MAX_BYTES) return;
            long keep = MAX_BYTES / 2;
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "rw")) {
                byte[] tail = new byte[(int) keep];
                raf.seek(f.length() - keep);
                raf.readFully(tail);
                raf.setLength(0);
                raf.seek(0);
                raf.write(tail);
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void log(Context c, String msg) {
        try {
            File f = file(c);
            if (f == null) return;
            cap(f);
            String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                    + "  " + msg + "\n";
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(line);
            }
        } catch (Throwable ignored) {
        }
    }

    public static String read(Context c) {
        StringBuilder sb = new StringBuilder();
        // both copies: the internal one first (early lines before the folder existed), then the
        // external one - a mid-session destination change must not hide lines
        java.util.List<File> files = new java.util.ArrayList<>();
        try {
            if (c != null) files.add(new File(c.getFilesDir(), NAME));
        } catch (Throwable ignored) {
        }
        try {
            files.add(new File(new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip"),
                    NAME));
        } catch (Throwable ignored) {
        }
        for (File f : files) {
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            } catch (Throwable ignored) {
            }
        }
        return sb.length() == 0 ? "Log is empty" : sb.toString();
    }

    public static void clear(Context c) {
        // both copies (external + app files dir), whichever one exists
        try {
            file(c).delete();
        } catch (Throwable ignored) {
        }
        try {
            new File(c.getFilesDir(), NAME).delete();
        } catch (Throwable ignored) {
        }
        try {
            new File(new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip"), NAME)
                    .delete();
        } catch (Throwable ignored) {
        }
    }
}
