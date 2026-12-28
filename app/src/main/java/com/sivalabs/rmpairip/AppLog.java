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
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, NAME);
            if (dir.canWrite()) return f;
        } catch (Throwable ignored) {
        }
        return new File(c.getFilesDir(), NAME);
    }

    public static synchronized void log(Context c, String msg) {
        try {
            File f = file(c);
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
        try (BufferedReader r = new BufferedReader(new FileReader(file(c)))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        } catch (Throwable ignored) {
        }
        return sb.length() == 0 ? "Log is empty" : sb.toString();
    }

    public static void clear(Context c) {
        try {
            file(c).delete();
        } catch (Throwable ignored) {
        }
    }
}
