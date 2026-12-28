package com.sivalabs.rmpairip;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.net.Uri;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The PairIP patcher removes libpairipcore.so. Some apps (React Native / SoLoader) still call
 * SoLoader.loadLibrary("pairipcore") in Application.onCreate -> SoLoaderDSONotFoundError.
 * Put the original libpairipcore.so back into the patched APK from the original bundle / the
 * installed app.
 */
public final class PairipLibFix {

    private PairipLibFix() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    public static boolean hasPairipLib(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                if (en.nextElement().getName().endsWith("libpairipcore.so")) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** @return {entryName, bytes} from an APK (or null). */
    private static Object[] findInApk(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.getName().endsWith("libpairipcore.so")) {
                    try (InputStream in = z.getInputStream(e)) {
                        return new Object[]{e.getName(), readAll(in)};
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** The lib may live in base.apk inside an .apks / .apkm / .xapk bundle. */
    private static Object[] findInBundle(File bundle) {
        try (ZipFile z = new ZipFile(bundle)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (!e.getName().endsWith(".apk")) continue;
                File tmp = new File(bundle.getParentFile(), "libfix_tmp.apk");
                try (InputStream in = z.getInputStream(e);
                     OutputStream os = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                } catch (Throwable ignored) {
                    continue;
                }
                Object[] r = findInApk(tmp);
                tmp.delete();
                if (r != null) return r;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static File copyUri(Context ctx, Uri uri) throws Exception {
        File out = new File(ctx.getCacheDir(), "libfix_src.bin");
        try (InputStream in = ctx.getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int r;
            while (in != null && (r = in.read(buf)) > 0) os.write(buf, 0, r);
        }
        return out;
    }

    /**
     * Adds the original libpairipcore.so back into the patched APK when it is missing.
     * @return true when the lib was restored.
     */
    public static boolean restore(Context ctx, File patched, String pkg, Uri uri) {
        try {
            if (hasPairipLib(patched)) return false;
            Object[] found = null;
            // 1. the installed app: base.apk + its split apks (the lib is in the arm64 split)
            try {
                ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai != null) {
                    if (ai.sourceDir != null) found = findInApk(new File(ai.sourceDir));
                    if (found == null && ai.splitSourceDirs != null) {
                        for (String sp : ai.splitSourceDirs) {
                            if (sp == null) continue;
                            found = findInApk(new File(sp));
                            if (found != null) break;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            // 2. the picked .apks bundle (base.apk + splits)
            if (found == null && uri != null) {
                try {
                    File src = copyUri(ctx, uri);
                    found = findInBundle(src);
                    src.delete();
                } catch (Throwable ignored) {
                }
            }
            if (found == null) {
                AppLog.log(ctx, "libpairipcore.so not found in the installed app / bundle");
                return false;
            }

            final String entryName = (String) found[0];
            final byte[] so = (byte[]) found[1];

            // rewrite the zip with the extra entry
            File tmp = new File(patched.getParentFile(), patched.getName() + ".tmp");
            List<String> names = new ArrayList<>();
            try (ZipFile z = new ZipFile(patched)) {
                ZipWriter zw = new ZipWriter(new BufferedOutputStream(new FileOutputStream(tmp)));
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory()) continue;
                    byte[] data;
                    try (InputStream in = z.getInputStream(e)) {
                        data = readAll(in);
                    }
                    boolean store = e.getMethod() == ZipEntry.STORED;
                    zw.add(e.getName(), data, store);
                    names.add(e.getName());
                }
                if (!names.contains(entryName)) zw.add(entryName, so, false);
                zw.finish();
            }
            if (patched.delete()) {
                if (tmp.renameTo(patched)) {
                    AppLog.log(ctx, "restored " + entryName + " (" + so.length + " bytes)");
                    return true;
                }
            }
            tmp.delete();
        } catch (Throwable t) {
            AppLog.log(ctx, "libpairipcore restore failed: " + t);
        }
        return false;
    }
}
