package com.sivalabs.rmpairip;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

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
 * PairIP junk class discovery (RePairip rule): a public class with no methods, superclass Object
 * and only static String / java.lang.reflect.Method fields. The names are read from the installed
 * app's dex files (base + splits).
 */
public final class JunkClasses {

    private JunkClasses() {}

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

    /** writes the junk class names of an installed app to a text file. */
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
}
