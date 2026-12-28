package com.sivalabs.rmpairip;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Tiny dex scanner: counts how many call sites still point to com.pairip.VMRunner.invoke in an
 * APK. 0 = the PairIP patch is complete; > 0 = the dump JSON was incomplete.
 */
public final class DexScan {

    private DexScan() {}

    private static int u32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static String str(byte[] b, int strOff) {
        int p = strOff;
        int len = 0, shift = 0;
        while (true) {
            int v = b[p++] & 0xFF;
            len |= (v & 0x7F) << shift;
            if ((v & 0x80) == 0) break;
            shift += 7;
        }
        if (len == 0) return "";
        StringBuilder sb = new StringBuilder();
        int end = Math.min(b.length, p + len);
        for (int i = p; i < end; i++) sb.append((char) (b[i] & 0xFF));
        return sb.toString();
    }

    /** -1 when the dex has no VMRunner.invoke reference, else the method index. */
    private static int findInvokeMethodIdx(byte[] b) {
        try {
            int stringIdsSize = u32(b, 0x38), stringIdsOff = u32(b, 0x3C);
            int typeIdsSize = u32(b, 0x40), typeIdsOff = u32(b, 0x44);
            int methodIdsSize = u32(b, 0x58), methodIdsOff = u32(b, 0x5C);
            int classIdx = -1;
            for (int i = 0; i < typeIdsSize; i++) {
                int descIdx = u32(b, typeIdsOff + i * 4);
                if (descIdx < stringIdsSize) {
                    String s = str(b, u32(b, stringIdsOff + descIdx * 4));
                    if ("Lcom/pairip/VMRunner;".equals(s)) {
                        classIdx = i;
                        break;
                    }
                }
            }
            if (classIdx < 0) return -1;
            for (int i = 0; i < methodIdsSize; i++) {
                int off = methodIdsOff + i * 8;
                int cls = u16(b, off);
                int nameIdx = u32(b, off + 4);
                if (cls == classIdx && nameIdx < stringIdsSize) {
                    String name = str(b, u32(b, stringIdsOff + nameIdx * 4));
                    if ("invoke".equals(name)) return i;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static int countInDex(byte[] b) {
        int idx = findInvokeMethodIdx(b);
        if (idx < 0) return 0;
        int count = 0;
        // scan 16-bit code units for invoke-* (0x6e..0x78) whose next unit is the method index
        for (int off = 0; off + 3 < b.length; off += 2) {
            int op = b[off] & 0xFF;
            if (op >= 0x6e && op <= 0x78) {
                int next = u16(b, off + 2);
                if (next == idx) count++;
            }
        }
        return count;
    }

    /** Total VMRunner.invoke call sites in an APK (0 = patched completely). */
    public static int countVmRunnerInvokes(String apkPath) {
        int total = 0;
        try (ZipFile z = new ZipFile(apkPath)) {
            java.util.Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.startsWith("classes") || !n.endsWith(".dex")) continue;
                try (InputStream in = z.getInputStream(e)) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                    total += countInDex(bos.toByteArray());
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return total;
    }
}
