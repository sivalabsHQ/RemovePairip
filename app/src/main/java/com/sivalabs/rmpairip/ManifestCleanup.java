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
