package com.sivalabs.rmpairip;

import android.app.Application;
import android.content.Context;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.TreeSet;

/**
 * Java-side PairIP dump (used when the native dump hook is not available - the 32-bit
 * libPairipDumper.so has no hook). After the virtual app's Application is created we load each
 * junk class (names scanned from the app's dex) in the app's own ClassLoader and read its static
 * fields - the same data the native hook writes, in the same pairip_dump.json format.
 */
public final class JavaDump {

    private JavaDump() {}

    private static boolean sInstalled = false;

    public static void install(final Context ctx) {
        AppLog.log(ctx, "javadump install: called (already=" + sInstalled + ")");
        if (sInstalled) return;
        sInstalled = true;
        try {
            top.niunaijun.blackbox.BlackBoxCore.get().addAppLifecycleCallback(
                    new top.niunaijun.blackbox.app.configuration.AppLifecycleCallback() {
                        @Override
                        public void afterApplicationOnCreate(String packageName, String processName,
                                                             Application application, int userId) {
                            try {
                                dump(ctx, packageName, application);
                            } catch (Throwable t) {
                                AppLog.log(ctx, "javadump failed: " + t);
                            }
                        }
                    });
            AppLog.log(ctx, "javadump lifecycle callback installed");
        } catch (Throwable t) {
            AppLog.log(ctx, "javadump install failed: " + t);
        }
    }

    private static int countEntries(File f) {
        try {
            if (!f.exists()) return 0;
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

    /** junk class names cached by the main process before the launch (scan in the virtual
     *  process can fail because BlackBox hooks the PackageManager there). */
    private static TreeSet<String> cachedNames(Context ctx, String pkg) {
        TreeSet<String> out = new TreeSet<>();
        try {
            File f = new File(new File(Environment.getExternalStorageDirectory(),
                    "sivalabs/pairip/" + pkg), "junk_classes.txt");
            if (!f.exists()) return out;
            for (String line : new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8")
                    .split("\n")) {
                line = line.trim();
                if (!line.isEmpty()) out.add(line);
            }
        } catch (Throwable ignored) {
        }
        if (out.isEmpty()) out = JunkClasses.junkNames(ctx, pkg);
        return out;
    }

    private static void dump(Context ctx, String pkg, Application app) {
        try {
            TreeSet<String> names = cachedNames(ctx, pkg);
            AppLog.log(ctx, "javadump " + pkg + ": " + names.size() + " junk class names");
            if (names.isEmpty()) return;
            java.util.List<ClassLoader> loaders = new java.util.ArrayList<>();
            if (app != null && app.getClassLoader() != null) loaders.add(app.getClassLoader());
            try {
                ClassLoader tc = Thread.currentThread().getContextClassLoader();
                if (tc != null && !loaders.contains(tc)) loaders.add(tc);
            } catch (Throwable ignored) {
            }
            try {
                ClassLoader sys = ClassLoader.getSystemClassLoader();
                if (sys != null && !loaders.contains(sys)) loaders.add(sys);
            } catch (Throwable ignored) {
            }
            File dir = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip/" + pkg);
            dir.mkdirs();
            File out = new File(dir, "pairip_dump.json");
            if (countEntries(out) >= names.size()) return; // a fuller dump already exists

            JSONObject root = new JSONObject();
            int ok = 0;
            for (String n : names) {
                try {
                    Class<?> c = null;
                    for (ClassLoader cl : loaders) {
                        try {
                            c = Class.forName(n, false, cl);
                            if (c != null) break;
                        } catch (Throwable ignored) {
                        }
                    }
                    if (c == null) continue;
                    JSONObject obj = new JSONObject();
                    JSONObject fobj = new JSONObject();
                    String typeName = null;
                    for (Field f : c.getDeclaredFields()) {
                        if (!Modifier.isStatic(f.getModifiers())) continue;
                        f.setAccessible(true);
                        Object v = f.get(null);
                        // the VM payload is the array field - its type is the "type" entry
                        if (typeName == null && v != null && v.getClass().isArray()) {
                            typeName = f.getType().getName();
                        }
                        fobj.put(f.getName(), v == null ? JSONObject.NULL : String.valueOf(v));
                    }
                    if (typeName == null) typeName = c.getName();
                    obj.put("type", typeName);
                    obj.put("fields", fobj);
                    root.put(c.getName(), obj);
                    ok++;
                } catch (Throwable ignored) {
                }
            }
            AppLog.log(ctx, "javadump " + pkg + ": " + ok + "/" + names.size() + " classes loaded"
                    + " (loaders " + loaders.size() + ")");
            if (ok == 0) return;
            try (FileOutputStream os = new FileOutputStream(out)) {
                os.write(root.toString(2).getBytes("UTF-8"));
            }
            AppLog.log(ctx, "javadump wrote " + out);
        } catch (Throwable t) {
            AppLog.log(ctx, "javadump dump error: " + t);
        }
    }
}
