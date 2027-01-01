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

    // ---- ELF helpers: make the restored libpairipcore.so harmless (no anti-tamper init) ----

    private static long u64(byte[] b, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[o + i] & 0xFF);
        return v;
    }

    private static int u32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8)
                | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static void put64(byte[] b, int o, long v) {
        for (int i = 0; i < 8; i++) b[o + i] = (byte) (v >> (8 * i));
    }

    private static void put32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 16);
        b[o + 3] = (byte) (v >> 24);
    }

    private static int vaddrToOff(byte[] b, long vaddr) {
        try {
            long phoff = u64(b, 0x20);
            int phentsize = u16(b, 0x36);
            int phnum = u16(b, 0x38);
            for (int i = 0; i < phnum; i++) {
                int o = (int) (phoff + (long) i * phentsize);
                if (u32(b, o) != 1) continue; // PT_LOAD
                long pvaddr = u64(b, o + 16);
                long poff = u64(b, o + 8);
                long pfilesz = u64(b, o + 32);
                if (vaddr >= pvaddr && vaddr < pvaddr + pfilesz) {
                    return (int) (poff + (vaddr - pvaddr));
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * The original libpairipcore.so runs anti-tamper code from its 7 init_array constructors and
     * JNI_OnLoad, which SIGSEGV on a re-signed APK. Set DT_INIT_ARRAYSZ = 0 and make JNI_OnLoad
     * return JNI_VERSION_1_6 immediately; its exports (ExecuteProgram) stay, so libhermes.so
     * still resolves them.
     */
    public static byte[] neutralize(byte[] orig) {
        byte[] so = orig;
        try {
            if ((so[0] & 0xFF) != 0x7F || so[1] != 'E' || so[2] != 'L' || so[3] != 'F') return orig;
            if (so[4] == 1) return neutralize32(so); // armeabi-v7a
            if (so[4] != 2) return orig; // ELF64 only from here
            so = so.clone(); // patch a copy - a half patched lib must never be returned
            long phoff = u64(so, 0x20);
            int phentsize = u16(so, 0x36);
            int phnum = u16(so, 0x38);
            long dynOff = -1, dynSize = 0;
            for (int i = 0; i < phnum; i++) {
                int o = (int) (phoff + (long) i * phentsize);
                if (u32(so, o) == 2) { // PT_DYNAMIC
                    dynOff = u64(so, o + 8);
                    dynSize = u64(so, o + 32);
                    break;
                }
            }
            if (dynOff < 0) return so;
            long symtab = -1, strtab = -1, strsz = 0;
            for (long p = dynOff; p < dynOff + dynSize; p += 16) {
                long tag = u64(so, (int) p);
                if (tag == 0) break;
                long val = u64(so, (int) p + 8);
                if (tag == 0x1b) put64(so, (int) p + 8, 0);       // DT_INIT_ARRAYSZ = 0
                else if (tag == 6) symtab = val;                   // DT_SYMTAB
                else if (tag == 5) strtab = val;                   // DT_STRTAB
                else if (tag == 10) strsz = val;                   // DT_STRSZ
            }
            if (symtab < 0 || strtab < 0) return so;
            int symOff = vaddrToOff(so, symtab);
            int strOff = vaddrToOff(so, strtab);
            if (symOff < 0 || strOff < 0) return so;
            int symEnd = strOff > symOff ? strOff : so.length;
            for (int p = symOff; p < symEnd - 24; p += 24) {
                int stName = u32(so, p);
                if (stName <= 0 || stName >= strsz) continue;
                StringBuilder nm = new StringBuilder();
                for (int i = strOff + stName; i < strOff + strsz && so[i] != 0; i++) {
                    nm.append((char) (so[i] & 0xFF));
                }
                if ("JNI_OnLoad".equals(nm.toString())) {
                    long v = u64(so, p + 8);
                    int off = vaddrToOff(so, v);
                    if (off > 0 && off + 12 <= so.length) {
                        put32(so, off, 0x52A00020);       // movz w0, #1, lsl #16
                        put32(so, off + 4, 0x728000C0);   // movk w0, #6
                        put32(so, off + 8, 0xD65F03C0);   // ret  (returns JNI_VERSION_1_6)
                    }
                    break;
                }
            }
        } catch (Throwable ignored) {
            return orig;
        }
        return so;
    }

    private static int vaddrToOff32(byte[] b, long vaddr) {
        try {
            long phoff = u32(b, 0x1C);
            int phentsize = u16(b, 0x2A);
            int phnum = u16(b, 0x2C);
            for (int i = 0; i < phnum; i++) {
                int o = (int) (phoff + (long) i * phentsize);
                if (u32(b, o) != 1) continue; // PT_LOAD
                long pvaddr = u32(b, o + 8);
                long poff = u32(b, o + 4);
                long pfilesz = u32(b, o + 16);
                if (vaddr >= pvaddr && vaddr < pvaddr + pfilesz) return (int) (poff + (vaddr - pvaddr));
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /** ELF32 (armeabi-v7a) variant: same two patches, ARM or Thumb JNI_OnLoad. */
    private static byte[] neutralize32(byte[] orig) {
        byte[] so = orig.clone();
        try {
            long phoff = u32(so, 0x1C);
            int phentsize = u16(so, 0x2A);
            int phnum = u16(so, 0x2C);
            long dynOff = -1, dynSize = 0;
            for (int i = 0; i < phnum; i++) {
                int o = (int) (phoff + (long) i * phentsize);
                if (u32(so, o) == 2) { // PT_DYNAMIC
                    dynOff = u32(so, o + 4);
                    dynSize = u32(so, o + 16);
                    break;
                }
            }
            if (dynOff < 0) return so;
            long symtab = -1, strtab = -1, strsz = 0;
            for (long p = dynOff; p < dynOff + dynSize; p += 8) {
                int tag = u32(so, (int) p);
                long val = u32(so, (int) p + 4) & 0xFFFFFFFFL;
                if (tag == 0) break;
                if (tag == 0x1b) put32(so, (int) p + 4, 0);   // DT_INIT_ARRAYSZ = 0
                else if (tag == 6) symtab = val;
                else if (tag == 5) strtab = val;
                else if (tag == 10) strsz = val;
            }
            if (symtab < 0 || strtab < 0) return orig;
            int symOff = vaddrToOff32(so, symtab);
            int strOff = vaddrToOff32(so, strtab);
            if (symOff < 0 || strOff < 0) return orig;
            int symEnd = strOff > symOff ? strOff : so.length;
            for (int p = symOff; p < symEnd - 16; p += 16) {
                int stName = u32(so, p);
                if (stName <= 0 || stName >= strsz) continue;
                StringBuilder nm = new StringBuilder();
                for (int i = strOff + stName; i < strOff + strsz && so[i] != 0; i++) {
                    nm.append((char) (so[i] & 0xFF));
                }
                if ("JNI_OnLoad".equals(nm.toString())) {
                    long v = u32(so, p + 4) & 0xFFFFFFFFL;
                    boolean thumb = (v & 1) == 1;
                    int off = vaddrToOff32(so, thumb ? v - 1 : v);
                    if (off > 0 && off + 12 <= so.length) {
                        if (thumb) {
                            // movw r0,#6 ; movt r0,#1 ; bx lr   (T32)
                            put16(so, off, 0xF240);
                            put16(so, off + 2, 0x0006);
                            put16(so, off + 4, 0xF2C0);
                            put16(so, off + 6, 0x0001);
                            put16(so, off + 8, 0x4770);
                        } else {
                            // movw r0,#6 ; movt r0,#1 ; bx lr   (A32)
                            put32(so, off, 0xE3000006);
                            put32(so, off + 4, 0xE3400001);
                            put32(so, off + 8, 0xE12FFF1E);
                        }
                    }
                    break;
                }
            }
        } catch (Throwable ignored) {
            return orig;
        }
        return so;
    }

    private static void put16(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
    }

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

    /** all libpairipcore.so entries of an APK: list of {entryName, bytes} (one per ABI). */
    private static List<Object[]> findAllInApk(File apk) {
        List<Object[]> out = new ArrayList<>();
        try (ZipFile z = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.getName().endsWith("libpairipcore.so")) {
                    try (InputStream in = z.getInputStream(e)) {
                        out.add(new Object[]{e.getName(), readAll(in)});
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** The lib may live in base.apk / splits inside an .apks / .apkm / .xapk bundle. */
    private static List<Object[]> findAllInBundle(File bundle) {
        List<Object[]> out = new ArrayList<>();
        // the picked file may itself be an APK (not an .apks bundle)
        try (ZipFile z0 = new ZipFile(bundle)) {
            if (z0.getEntry("AndroidManifest.xml") != null) return findAllInApk(bundle);
        } catch (Throwable ignored) {
        }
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
                out.addAll(findAllInApk(tmp));
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
        return out;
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
            // every ABI's libpairipcore.so (the lib lives in one split per ABI)
            java.util.LinkedHashMap<String, byte[]> found = new java.util.LinkedHashMap<>();
            // 1. the installed app: base.apk + its split apks
            try {
                ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai != null) {
                    if (ai.sourceDir != null) {
                        for (Object[] r : findAllInApk(new File(ai.sourceDir))) {
                            found.put((String) r[0], (byte[]) r[1]);
                        }
                    }
                    if (ai.splitSourceDirs != null) {
                        for (String sp : ai.splitSourceDirs) {
                            if (sp == null) continue;
                            for (Object[] r : findAllInApk(new File(sp))) {
                                found.put((String) r[0], (byte[]) r[1]);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            // 2. the picked .apks bundle (base.apk + splits)
            if (found.isEmpty() && uri != null) {
                try {
                    File src = copyUri(ctx, uri);
                    for (Object[] r : findAllInBundle(src)) found.put((String) r[0], (byte[]) r[1]);
                    src.delete();
                } catch (Throwable ignored) {
                }
            }
            if (found.isEmpty()) {
                AppLog.log(ctx, "libpairipcore.so not found in the installed app / bundle");
                return false;
            }

            // rewrite the zip with the extra entry
            File tmp = new File(patched.getParentFile(), patched.getName() + ".tmp");
            List<String> names = new ArrayList<>();
            try (ZipFile z = new ZipFile(patched);
                 java.io.OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) {
                ZipWriter zw = new ZipWriter(os);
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
                int added = 0;
                for (java.util.Map.Entry<String, byte[]> en2 : found.entrySet()) {
                    if (names.contains(en2.getKey())) continue;
                    // STORED: extractNativeLibs=false maps the .so straight from the APK
                    zw.add(en2.getKey(), neutralize(en2.getValue()), true);
                    added++;
                }
                zw.finish();
                if (added == 0) {
                    tmp.delete();
                    return false;
                }
                if (ApkFiles.replace(tmp, patched)) {
                    AppLog.log(ctx, "restored " + added + " libpairipcore.so ("
                            + String.valueOf(found.keySet()) + ")");
                    return true;
                }
                AppLog.log(ctx, "libpairipcore restore: replace failed - kept "
                        + tmp.getAbsolutePath());
            }
        } catch (Throwable t) {
            AppLog.log(ctx, "libpairipcore restore failed: " + t);
        }
        return false;
    }
}
