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
        try {
            org.jf.dexlib2.dexbacked.DexBackedDexFile dex =
                    new org.jf.dexlib2.dexbacked.DexBackedDexFile(
                            org.jf.dexlib2.Opcodes.forApi(24), b);
            int count = 0;
            for (org.jf.dexlib2.iface.ClassDef cd : dex.getClasses()) {
                for (org.jf.dexlib2.iface.Method m : cd.getMethods()) {
                    org.jf.dexlib2.iface.MethodImplementation impl = m.getImplementation();
                    if (impl == null) continue;
                    for (org.jf.dexlib2.iface.instruction.Instruction ins : impl.getInstructions()) {
                        if (!(ins instanceof org.jf.dexlib2.iface.instruction.ReferenceInstruction)) continue;
                        org.jf.dexlib2.iface.reference.Reference ref =
                                ((org.jf.dexlib2.iface.instruction.ReferenceInstruction) ins).getReference();
                        if (ref instanceof org.jf.dexlib2.iface.reference.MethodReference) {
                            org.jf.dexlib2.iface.reference.MethodReference mr =
                                    (org.jf.dexlib2.iface.reference.MethodReference) ref;
                            if ("Lcom/pairip/VMRunner;".equals(mr.getDefiningClass())
                                    && "invoke".equals(mr.getName())) count++;
                        }
                    }
                }
            }
            return count;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Total VMRunner.invoke call sites in an APK (0 = patched completely). */
    public static int countVmRunnerInvokes(String apkPath) {
        int total = 0;
        try (ZipFile z = new ZipFile(apkPath)) {
            for (String n : dexNames(z)) {
                ZipEntry e = z.getEntry(n);
                if (e == null) continue;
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

    /** classes.dex -> 1, classes2.dex -> 2 ... (0 for a non-dex name). */
    public static int dexIndex(String name) {
        if (name == null || !name.startsWith("classes") || !name.endsWith(".dex")) return 0;
        String mid = name.substring("classes".length(), name.length() - ".dex".length());
        if (mid.isEmpty()) return 1;
        try {
            return Integer.parseInt(mid);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** the dex entry names of a zip in order: classes.dex, classes2.dex, classes3.dex ... */
    public static java.util.List<String> dexNames(ZipFile z) {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (dexIndex(n) > 0) out.add(n);
        }
        out.sort((a, b) -> dexIndex(a) - dexIndex(b));
        return out;
    }

    /** re-orders a name -> bytes map by dex index (classes.dex first). */
    public static java.util.LinkedHashMap<String, byte[]> sortDexMap(
            java.util.Map<String, byte[]> in) {
        java.util.List<String> names = new java.util.ArrayList<>(in.keySet());
        names.sort((a, b) -> dexIndex(a) - dexIndex(b));
        java.util.LinkedHashMap<String, byte[]> out = new java.util.LinkedHashMap<>();
        for (String n : names) out.put(n, in.get(n));
        return out;
    }
}
