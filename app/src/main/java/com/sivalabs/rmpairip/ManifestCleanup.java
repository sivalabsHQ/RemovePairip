package com.sivalabs.rmpairip;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * sjshb57 Pairip-Patches "Manifest 修复": after the PairIP patch the manifest can still list
 * components of the removed LicenseCheck classes (com.pairip.licensecheck.LicenseActivity /
 * LicenseContentProvider) - Android crashes the app on start when a component class is missing.
 * Only runs when the manifest actually mentions com.pairip.licensecheck.
 */
public final class ManifestCleanup {

    private ManifestCleanup() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    public static boolean hasLicenseCheck(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry("AndroidManifest.xml");
            if (e == null) return false;
            byte[] b = readAll(z.getInputStream(e));
            String s = new String(b, "ISO-8859-1");
            return s.contains("com.pairip.licensecheck");
        } catch (Throwable t) {
            return false;
        }
    }

    /** Removes the dangling com.pairip.licensecheck components. @return true when rewritten. */
    public static boolean clean(Context ctx, File apk) {
        try {
            if (!hasLicenseCheck(apk)) return false;
            File dir = new File(ctx.getCacheDir(), "manifest_cleanup");
            deleteTree(dir);
            if (!dir.mkdirs() && !dir.exists()) return false;
            File in = new File(dir, "base.apk");
            try (InputStream is = new FileInputStream(apk); OutputStream os = new FileOutputStream(in)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
            }
            com.reandroid.apk.ApkBundle bundle = new com.reandroid.apk.ApkBundle();
            bundle.loadApkDirectory(dir);
            com.reandroid.apk.ApkModule module = bundle.mergeModules();
            if (module == null) return false;
            com.reandroid.arsc.chunk.xml.AndroidManifestBlock manifest = module.getAndroidManifest();
            if (manifest == null) return false;
            com.reandroid.arsc.chunk.xml.ResXmlElement app = manifest.getApplicationElement();
            if (app == null) return false;
            boolean removed = app.removeElementsIf(el -> {
                String n = com.reandroid.arsc.chunk.xml.AndroidManifestBlock.getAndroidNameValue(el);
                return n != null && n.contains("com.pairip.licensecheck");
            });
            if (!removed) {
                try {
                    module.close();
                } catch (Throwable ignored) {
                }
                return false;
            }
            File out = new File(dir, "out.apk");
            module.writeApk(out);
            try {
                module.close();
            } catch (Throwable ignored) {
            }
            if (out.exists() && out.length() > 0) {
                try (InputStream is = new FileInputStream(out);
                     OutputStream os = new FileOutputStream(apk)) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
                }
                AppLog.log(ctx, "manifest cleanup: removed com.pairip.licensecheck components");
                deleteTree(dir);
                return true;
            }
            deleteTree(dir);
        } catch (Throwable t) {
            AppLog.log(ctx, "manifest cleanup failed: " + t);
        }
        return false;
    }

    /** java name of the original Application (superclass of the PairIP shell), or null. */
    private static String originalApplicationFromDex(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            java.util.Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.startsWith("classes") || !n.endsWith(".dex")) continue;
                byte[] b = readAll(z.getInputStream(e));
                org.jf.dexlib2.dexbacked.DexBackedDexFile dex =
                        new org.jf.dexlib2.dexbacked.DexBackedDexFile(
                                org.jf.dexlib2.Opcodes.forApi(24), b);
                for (org.jf.dexlib2.iface.ClassDef cd : dex.getClasses()) {
                    if ("Lcom/pairip/application/Application;".equals(cd.getType())) {
                        String sup = cd.getSuperclass();
                        if (sup == null || "Landroid/app/Application;".equals(sup)) return null;
                        return sup.substring(1, sup.length() - 1).replace('/', '.');
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * sjshb57 "Fix pairip manifest": the manifest still says
     * android:name="com.pairip.application.Application" (and may have com.pairip.* components,
     * appComponentFactory / backupAgent). Restores the original Application class and removes
     * every manifest reference to com.pairip.*.
     */
    public static boolean fixPairipManifest(Context ctx, File apk) {
        try {
            File dir = new File(ctx.getCacheDir(), "pairip_manifest");
            deleteTree(dir);
            if (!dir.mkdirs() && !dir.exists()) return false;
            File in = new File(dir, "base.apk");
            try (InputStream is = new FileInputStream(apk); OutputStream os = new FileOutputStream(in)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
            }
            com.reandroid.apk.ApkBundle bundle = new com.reandroid.apk.ApkBundle();
            bundle.loadApkDirectory(dir);
            com.reandroid.apk.ApkModule module = bundle.mergeModules();
            if (module == null) return false;
            com.reandroid.arsc.chunk.xml.AndroidManifestBlock manifest = module.getAndroidManifest();
            if (manifest == null) return false;
            boolean changed = false;
            String cur = manifest.getApplicationClassName();
            if (cur != null && cur.startsWith("com.pairip.")) {
                String orig = originalApplicationFromDex(apk);
                manifest.setApplicationClassName(orig != null ? orig : "android.app.Application");
                AppLog.log(ctx, "pairip manifest: application name -> "
                        + (orig != null ? orig : "android.app.Application"));
                changed = true;
            }
            com.reandroid.arsc.chunk.xml.ResXmlElement app = manifest.getApplicationElement();
            if (app != null) {
                try {
                    boolean rmAttr = app.removeAttributeIf(a -> {
                        String n = a.getName();
                        String v = a.getValueString();
                        return v != null && v.startsWith("com.pairip.")
                                && ("appComponentFactory".equals(n) || "backupAgent".equals(n));
                    });
                    if (rmAttr) {
                        AppLog.log(ctx, "pairip manifest: removed pairip appComponentFactory/backupAgent");
                        changed = true;
                    }
                } catch (Throwable ignored) {
                }
                boolean rmEl = app.removeElementsIf(el -> {
                    String n = com.reandroid.arsc.chunk.xml.AndroidManifestBlock
                            .getAndroidNameValue(el);
                    if (n == null) return false;
                    return n.startsWith("com.pairip.");
                });
                if (rmEl) {
                    AppLog.log(ctx, "pairip manifest: removed com.pairip.* components");
                    changed = true;
                }
            }
            if (!changed) {
                try {
                    module.close();
                } catch (Throwable ignored) {
                }
                deleteTree(dir);
                return false;
            }
            File out = new File(dir, "out.apk");
            module.writeApk(out);
            try {
                module.close();
            } catch (Throwable ignored) {
            }
            if (out.exists() && out.length() > 0) {
                try (InputStream is = new FileInputStream(out);
                     OutputStream os = new FileOutputStream(apk)) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
                }
                deleteTree(dir);
                return true;
            }
            deleteTree(dir);
        } catch (Throwable t) {
            AppLog.log(ctx, "pairip manifest fix failed: " + t);
        }
        return false;
    }

    /** sjshb57 resource cleanup: drops res/xml/splits0.xml (PairIP VM split list). */
    public static boolean removePairipResources(Context ctx, File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            if (z.getEntry("res/xml/splits0.xml") == null) return false;
        } catch (Throwable t) {
            return false;
        }
        try {
            File tmp = new File(ctx.getCacheDir(), "resfix.apk");
            boolean changed = false;
            try (ZipFile z = new ZipFile(apk);
                 java.util.zip.ZipOutputStream zo = new java.util.zip.ZipOutputStream(
                         new FileOutputStream(tmp))) {
                java.util.Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.getName().equals("res/xml/splits0.xml")) {
                        changed = true;
                        continue;
                    }
                    ZipEntry ne = new ZipEntry(e.getName());
                    ne.setMethod(e.getMethod());
                    ne.setTime(e.getTime());
                    zo.putNextEntry(ne);
                    try (InputStream is = z.getInputStream(e)) {
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = is.read(buf)) > 0) zo.write(buf, 0, r);
                    }
                    zo.closeEntry();
                }
            }
            if (!changed) {
                tmp.delete();
                return false;
            }
            try (InputStream is = new FileInputStream(tmp);
                 OutputStream os = new FileOutputStream(apk)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
            }
            tmp.delete();
            AppLog.log(ctx, "pairip resource cleanup: removed res/xml/splits0.xml");
            return true;
        } catch (Throwable t) {
            AppLog.log(ctx, "pairip resource cleanup failed: " + t);
            return false;
        }
    }

    /** true when the manifest declares android.permission.INTERNET (UTF-8 or UTF-16 pool). */
    public static boolean hasInternetPermission(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry("AndroidManifest.xml");
            if (e == null) return false;
            byte[] b = readAll(z.getInputStream(e));
            String s8 = new String(b, "ISO-8859-1");
            if (s8.contains("android.permission.INTERNET")) return true;
            return new String(b, "UTF-16LE").contains("android.permission.INTERNET");
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Some patched apps crash with "Purchases requires INTERNET permission." (RevenueCat) when the
     * manifest lost the INTERNET permission - add it back.
     */
    public static boolean ensureInternet(Context ctx, File apk) {
        try {
            if (hasInternetPermission(apk)) return false;
            File dir = new File(ctx.getCacheDir(), "perm_fix");
            deleteTree(dir);
            if (!dir.mkdirs() && !dir.exists()) return false;
            File in = new File(dir, "base.apk");
            try (InputStream is = new FileInputStream(apk); OutputStream os = new FileOutputStream(in)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
            }
            com.reandroid.apk.ApkBundle bundle = new com.reandroid.apk.ApkBundle();
            bundle.loadApkDirectory(dir);
            com.reandroid.apk.ApkModule module = bundle.mergeModules();
            if (module == null) return false;
            com.reandroid.arsc.chunk.xml.AndroidManifestBlock manifest = module.getAndroidManifest();
            if (manifest == null) return false;
            manifest.addUsesPermission("android.permission.INTERNET");
            File out = new File(dir, "out.apk");
            module.writeApk(out);
            try {
                module.close();
            } catch (Throwable ignored) {
            }
            if (out.exists() && out.length() > 0) {
                try (InputStream is = new FileInputStream(out);
                     OutputStream os = new FileOutputStream(apk)) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = is.read(buf)) > 0) os.write(buf, 0, r);
                }
                AppLog.log(ctx, "permission fix: added android.permission.INTERNET");
                deleteTree(dir);
                return true;
            }
            deleteTree(dir);
        } catch (Throwable t) {
            AppLog.log(ctx, "permission fix failed: " + t);
        }
        return false;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] c = f.listFiles();
        if (c != null) for (File x : c) deleteTree(x);
        f.delete();
    }
}
