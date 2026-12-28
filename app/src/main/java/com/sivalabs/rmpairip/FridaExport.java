package com.sivalabs.rmpairip;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Environment;

import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * On-device Frida capture support (no PC): writes the capture script + the junk class list of an
 * installed PairIP app to /storage/emulated/0/sivalabs/frida/. Run it in Termux:
 *   pip install frida==16.7.19
 *   python capture_pairip.py -H 127.0.0.1:27043 -p <pkg> -c junk_classes_<pkg>.txt -o pairip.json
 */
public final class FridaExport {

    private FridaExport() {}

    public static File outDir() {
        File d = new File(Environment.getExternalStorageDirectory(), "sivalabs/frida");
        d.mkdirs();
        return d;
    }

    private static void copyAsset(Context ctx, String asset, File dst) throws Exception {
        try (InputStream in = ctx.getAssets().open(asset);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
        }
    }

    /** junk classes: no methods, public, superclass Object, all static fields String/Method. */
    private static void scanDex(byte[] dexBytes, TreeSet<String> out) {
        try {
            DexBackedDexFile dex = new DexBackedDexFile(Opcodes.forApi(24), dexBytes);
            for (ClassDef c : dex.getClasses()) {
                if ((c.getAccessFlags() & 0x1) == 0) continue;
                if (c.getSuperclass() == null || !"Ljava/lang/Object;".equals(c.getSuperclass())) continue;
                if (c.getDirectMethods().iterator().hasNext()
                        || c.getVirtualMethods().iterator().hasNext()) continue;
                List<Field> fs = new ArrayList<>();
                for (Field f : c.getStaticFields()) fs.add(f);
                if (fs.isEmpty()) continue;
                boolean ok = true;
                for (Field f : fs) {
                    if ((f.getAccessFlags() & 0x8) == 0) { ok = false; break; }
                    String t = f.getType();
                    if (!"Ljava/lang/String;".equals(t) && !"Ljava/lang/reflect/Method;".equals(t)) {
                        ok = false;
                        break;
                    }
                }
                if (!ok) continue;
                String d = c.getType();
                out.add(d.substring(1, d.length() - 1).replace('/', '.'));
            }
        } catch (Throwable ignored) {
        }
    }

    /** junk class names of the installed app (base + split dex files). */
    public static TreeSet<String> junkNames(Context ctx, String pkg) {
        TreeSet<String> out = new TreeSet<>();
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            List<String> paths = new ArrayList<>();
            if (ai.sourceDir != null) paths.add(ai.sourceDir);
            if (ai.splitSourceDirs != null) for (String s : ai.splitSourceDirs) paths.add(s);
            for (String path : paths) {
                try (ZipFile z = new ZipFile(path)) {
                    Enumeration<? extends ZipEntry> en = z.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        String n = e.getName();
                        if (!n.startsWith("classes") || !n.endsWith(".dex")) continue;
                        byte[] b;
                        try (InputStream in = z.getInputStream(e)) {
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[65536];
                            int r;
                            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                            b = bos.toByteArray();
                        }
                        scanDex(b, out);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            AppLog.log(ctx, "junk class scan failed: " + t);
        }
        return out;
    }

    /** scans the installed app's dex files (base + splits) for the PairIP junk classes. */
    public static int junkClasses(Context ctx, String pkg, File outFile) {
        TreeSet<String> out = junkNames(ctx, pkg);
        try {
            try (OutputStream os = new FileOutputStream(outFile)) {
                for (String s : out) os.write((s + "\n").getBytes("UTF-8"));
            }
            return out.size();
        } catch (Throwable t) {
            AppLog.log(ctx, "junk class write failed: " + t);
            return 0;
        }
    }

    /** writes capture_pairip.py + junk_classes_<pkg>.txt for one package. */
    public static String export(Context ctx, String pkg) {
        try {
            File dir = outDir();
            File script = new File(dir, "capture_pairip.py");
            copyAsset(ctx, "capture_pairip.py", script);
            File bypass = new File(dir, "pairip_bypass.js");
            copyAsset(ctx, "pairip_bypass.js", bypass);
            File junk = new File(dir, "junk_classes_" + pkg + ".txt");
            int n = junkClasses(ctx, pkg, junk);
            AppLog.log(ctx, "frida export " + pkg + ": junk classes " + n);
            return "Written:\n" + script.getAbsolutePath() + "\n" + bypass.getAbsolutePath()
                    + "\n" + junk.getAbsolutePath() + " (" + n + " classes)"
                    + "\n\nTermux:\npip install frida==16.7.19\ncd " + dir.getAbsolutePath()
                    + "\n# 1) app-ah open panni load aaga vidu, apparam bypass attach (spawn pannaadha):"
                    + "\nfrida -H 127.0.0.1:" + FridaSetup.PORT + " -F " + pkg
                    + " -l pairip_bypass.js"
                    + "\n# 2) innoru terminal-la capture:"
                    + "\npython capture_pairip.py -H 127.0.0.1:" + FridaSetup.PORT + " -p " + pkg
                    + " -c " + junk.getName() + " -o pairip.json";
        } catch (Throwable t) {
            return "export failed: " + t;
        }
    }
}
