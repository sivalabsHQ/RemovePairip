package com.sivalabs.rmpairip;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Dump lib inject for a split bundle: the injected base.apk alone loses the splits
 * (split_config.x86_64.apk holds libpairipcore.so), so every split is re-signed with the same
 * key as the injected base and installed together (pm install-multiple).
 */
public final class DumpLibBundle {

    /** base = injected + signed base.apk; all = base first, then the signed splits. */
    public static final class Parts {
        public final File base;
        public final List<File> all;
        /** the untouched original base + splits, to reinstall when the install fails. */
        public final List<File> originals;

        Parts(File base, List<File> all, List<File> originals) {
            this.base = base;
            this.all = all;
            this.originals = originals;
        }
    }

    private DumpLibBundle() {}

    private static void copy(InputStream in, File out) throws Exception {
        try (OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
    }

    /**
     * the base apk of a bundle: base.apk, then base-*.apk (bundletool base-master.apk), then the
     * largest apk that is not a config split (a split is never the base).
     */
    private static File pickBase(List<File> apks) {
        if (apks == null || apks.isEmpty()) return null;
        for (File f : apks) if (f.getName().equals("base.apk")) return f;
        for (File f : apks) {
            String n = f.getName();
            if (n.startsWith("base") && !n.contains("config.")) return f;
        }
        File best = null;
        for (File f : apks) {
            if (f.getName().contains("config.")) continue;
            if (best == null || f.length() > best.length()) best = f;
        }
        return best;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] c = f.listFiles();
            if (c != null) for (File x : c) deleteTree(x);
        }
        f.delete();
    }

    /**
     * @param bundle the picked .apks / .xapk file (or a single .apk)
     * @return the injected base + signed splits, or null when the PairIP Application class
     *         was not found in the base apk.
     */
    public static Parts build(Context ctx, File bundle, File outDir, String pkg) {
        try {
            File parts = new File(ctx.getCacheDir(), "inject_parts");
            deleteTree(parts);
            parts.mkdirs();
            List<File> all = new ArrayList<>();
            try (ZipFile z = new ZipFile(bundle)) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (!n.endsWith(".apk")) continue;
                    File f = new File(parts, new File(n).getName());
                    try (InputStream in = z.getInputStream(e)) {
                        copy(in, f);
                    }
                    all.add(f);
                }
            } catch (Throwable ignored) {
                // a single .apk is not a zip of apks - it is the base itself
            }
            File baseSrc = pickBase(all);
            if (baseSrc == null) {
                // no .apk inside: the picked file itself is the apk
                baseSrc = bundle;
                all.clear();
            }
            List<File> splitSrcs = new ArrayList<>();
            for (File f : all) if (f != baseSrc) splitSrcs.add(f);
            return fromParts(ctx, baseSrc, splitSrcs, outDir, pkg);
        } catch (Throwable t) {
            AppLog.log(ctx, "dumplib bundle failed: " + t);
            return null;
        }
    }

    /**
     * The target app is already installed on the phone: use its own base.apk + split APKs
     * (ApplicationInfo.sourceDir / splitSourceDirs) - no .apks picker needed.
     * The files are copied first: the install uninstalls the app, so /data/app/... goes away.
     */
    public static Parts buildFromApks(Context ctx, List<File> apks, File outDir, String pkg) {
        try {
            File parts = new File(ctx.getCacheDir(), "inject_parts");
            deleteTree(parts);
            parts.mkdirs();
            List<File> all = new ArrayList<>();
            for (File src : apks) {
                if (src == null || !src.isFile()) continue;
                File f = new File(parts, src.getName());
                try (InputStream in = new FileInputStream(src)) {
                    copy(in, f);
                }
                all.add(f);
            }
            File baseSrc = pickBase(all);
            if (baseSrc == null) return null;
            List<File> splitSrcs = new ArrayList<>();
            for (File f : all) if (f != baseSrc) splitSrcs.add(f);
            AppLog.log(ctx, "dumplib: using the installed app (" + (1 + splitSrcs.size()) + " apk(s))");
            return fromParts(ctx, baseSrc, splitSrcs, outDir, pkg);
        } catch (Throwable t) {
            AppLog.log(ctx, "dumplib installed-apk failed: " + t);
            return null;
        }
    }

    private static Parts fromParts(Context ctx, File baseSrc, List<File> splitSrcs,
                                   File outDir, String pkg) {
        outDir.mkdirs();
        File injected = DumpLibInject.inject(ctx, baseSrc, new File(outDir, pkg + "_dumplib.apk"));
        if (injected == null) return null;
        File signed = ApkSignerUtil.sign(ctx, injected,
                new File(outDir, pkg + "_dumplib_signed.apk"));
        File base = signed != null ? signed : injected;

        List<File> all = new ArrayList<>();
        all.add(base);
        for (File s : splitSrcs) {
            File ss = ApkSignerUtil.sign(ctx, s, new File(new File(ctx.getCacheDir(), "inject_parts"),
                    "signed_" + s.getName()));
            if (ss != null) {
                all.add(ss);
            } else {
                AppLog.log(ctx, "dumplib split sign failed, skipped: " + s.getName());
            }
        }
        List<File> originals = new ArrayList<>();
        originals.add(baseSrc);
        originals.addAll(splitSrcs);
        AppLog.log(ctx, "dumplib bundle: base + " + (all.size() - 1) + " split(s)");
        return new Parts(base, all, originals);
    }
}
