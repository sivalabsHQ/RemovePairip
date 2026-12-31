package com.sivalabs.rmpairip;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** APK analysis + lib replacement logic (pure Java, no Android imports). */
public final class ApkLogic {

    public static final String DEP = "libpairipcore.so";

    private ApkLogic() {}

    public static final class Entry {
        public final String name;
        public final byte[] data;
        /** true when the entry was STORED in the source zip (keep it stored: resources.arsc). */
        public final boolean store;

        Entry(String name, byte[] data, boolean store) {
            this.name = name;
            this.data = data;
            this.store = store;
        }
    }

    static boolean isLib(String name) {
        return name.startsWith("lib/") && name.endsWith(".so");
    }

    static String base(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    static String dir(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    /**
     * Read all entries of a zip from its central directory (no CRC check, so
     * stale CRCs left by Pairip.jar are fine).
     */
    static List<Entry> readZip(File f) throws IOException {
        byte[] b = Files.readAllBytes(f.toPath());
        int eocd = -1;
        for (int i = b.length - 22; i >= 0 && i >= b.length - 22 - 65535; i--) {
            if (le32(b, i) == 0x06054b50) { eocd = i; break; }
        }
        if (eocd < 0) throw new IOException("not a zip: " + f.getName());
        int count = le16(b, eocd + 10);
        long cdOff = le32u(b, eocd + 16);

        List<Entry> list = new ArrayList<>();
        int p = (int) cdOff;
        for (int i = 0; i < count; i++) {
            if (le32(b, p) != 0x02014b50) break;
            int method = le16(b, p + 10);
            long csize = le32u(b, p + 20);
            int nlen = le16(b, p + 28);
            int elen = le16(b, p + 30);
            int clen = le16(b, p + 32);
            long lho = le32u(b, p + 42);
            String name = new String(b, p + 46, nlen, StandardCharsets.UTF_8);
            p += 46 + nlen + elen + clen;

            int lh = (int) lho;
            int lnlen = le16(b, lh + 26);
            int lelen = le16(b, lh + 28);
            int dataOff = lh + 30 + lnlen + lelen;
            int size = (int) csize;

            byte[] data;
            if (method == 0) {
                data = Arrays.copyOfRange(b, dataOff, dataOff + size);
            } else if (method == 8) {
                data = inflate(b, dataOff, size);
            } else {
                throw new IOException("unsupported zip method " + method + " for " + name);
            }
            list.add(new Entry(name, data, method == 0));
        }
        return list;
    }

    private static byte[] inflate(byte[] b, int off, int len) throws IOException {
        Inflater inf = new Inflater(true);
        inf.setInput(b, off, len);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                } else {
                    bos.write(buf, 0, n);
                }
            }
        } catch (DataFormatException e) {
            throw new IOException("bad deflate stream", e);
        } finally {
            inf.end();
        }
        return bos.toByteArray();
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8);
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    private static long le32u(byte[] b, int o) {
        return le32(b, o) & 0xffffffffL;
    }

    static boolean contains(byte[] hay, String needle) {
        byte[] n = needle.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i + n.length <= hay.length; i++) {
            for (int j = 0; j < n.length; j++) {
                if (hay[i + j] != n[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    public static String analyze(File apk) throws IOException {
        List<Entry> entries = readZip(apk);
        StringBuilder sb = new StringBuilder();
        sb.append("APK: ").append(apk.getName()).append(" (").append(entries.size()).append(" entries)\n\n");

        int dex = 0, pairipDex = 0, assets = 0, libCount = 0;
        boolean core = false;
        List<String> dependents = new ArrayList<>();
        sb.append("Native libs:\n");
        for (Entry e : entries) {
            if (isLib(e.name)) {
                libCount++;
                List<String> deps = Elf.needed(e.data);
                boolean needsCore = deps.contains(DEP);
                if (e.name.endsWith("/" + DEP)) core = true;
                if (needsCore) dependents.add(e.name);
                sb.append("  ").append(e.name).append("  ").append(e.data.length).append(" B  NEEDED: ")
                        .append(deps.isEmpty() ? "-" : join(deps))
                        .append(needsCore ? "  <-- needs " + DEP : "").append('\n');
            } else if (e.name.endsWith(".dex")) {
                dex++;
                if (contains(e.data, "Lcom/pairip/")) pairipDex++;
            } else if (e.name.startsWith("assets/")) {
                assets++;
            }
        }
        sb.append('\n');
        sb.append("libs: ").append(libCount).append('\n');
        sb.append(DEP).append(": ").append(core ? "present" : "NOT in the apk").append('\n');
        sb.append("libs linking ").append(DEP).append(": ").append(dependents.isEmpty() ? "none" : join(dependents)).append('\n');
        sb.append("PairIP: ").append(pairipDex > 0
                ? "com/pairip classes in " + pairipDex + "/" + dex + " dex"
                : "no com/pairip classes").append('\n');
        sb.append("assets: ").append(assets).append('\n');
        return sb.toString();
    }

    /** Replace libs with the donor's same-path libs, add donor-only libs, write out. */
    public static String patchLibs(File target, File donor, File out) throws IOException {
        List<Entry> t = readZip(target);
        List<Entry> d = readZip(donor);

        Map<String, byte[]> donorLibs = new HashMap<>();
        for (Entry e : d) {
            if (isLib(e.name)) donorLibs.put(e.name, e.data);
        }

        Set<String> abiDirs = new HashSet<>();
        Set<String> targetNames = new HashSet<>();
        for (Entry e : t) {
            if (isLib(e.name)) {
                targetNames.add(e.name);
                abiDirs.add(dir(e.name));
            }
        }

        List<String> replaced = new ArrayList<>();
        List<String> added = new ArrayList<>();

        ZipWriter zw = new ZipWriter(new BufferedOutputStream(new FileOutputStream(out)));
        for (Entry e : t) {
            if (isLib(e.name)) {
                byte[] src = donorLibs.get(e.name);
                if (src != null) {
                    zw.add(e.name, src, true);
                    replaced.add(e.name);
                } else {
                    zw.add(e.name, e.data, true);
                }
            } else {
                // keep the original method: resources.arsc must stay STORED on API 30+
                zw.add(e.name, e.data, e.store);
            }
        }
        for (Entry e : d) {
            if (isLib(e.name) && abiDirs.contains(dir(e.name)) && !targetNames.contains(e.name)) {
                zw.add(e.name, e.data, true);
                added.add(e.name);
                targetNames.add(e.name);
            }
        }
        zw.finish();

        StringBuilder sb = new StringBuilder();
        sb.append("donor: ").append(donor.getName()).append('\n');
        sb.append("replaced ").append(replaced.size()).append(" lib(s)");
        if (!replaced.isEmpty()) sb.append(": ").append(join(replaced));
        sb.append('\n');
        sb.append("added ").append(added.size()).append(" lib(s)");
        if (!added.isEmpty()) sb.append(": ").append(join(added));
        sb.append("\n\n");

        List<String> still = new ArrayList<>();
        boolean core = false;
        for (Entry e : readZip(out)) {
            if (isLib(e.name)) {
                if (e.name.endsWith("/" + DEP)) core = true;
                if (Elf.needed(e.data).contains(DEP)) still.add(e.name);
            }
        }
        sb.append(DEP).append(": ").append(core ? "present" : "NOT in the apk").append('\n');
        sb.append("libs still linking ").append(DEP).append(": ").append(still.isEmpty() ? "none" : join(still)).append('\n');
        sb.append("saved: ").append(out.getAbsolutePath()).append(" (unsigned - sign before installing)\n");
        return sb.toString();
    }
}
