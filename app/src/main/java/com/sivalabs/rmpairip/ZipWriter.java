package com.sivalabs.rmpairip;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** Minimal zip writer: stored entries are 4096-byte aligned (extractNativeLibs=false safe). */
public final class ZipWriter {

    /**
     * entry alignment: at least 16 KB (Android 15+ 16 KB-page devices refuse a 4 KB aligned
     * .so) - over-alignment is harmless on a 4 KB device and the value fits the uint16 field
     * of the 0xD935 extra (power of two, max 32768).
     */
    private static final int ALIGN = pageAlign();

    private static int pageAlign() {
        try {
            long ps = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
            int a = 16384;
            while (a < ps && a < 32768) a <<= 1;
            return a;
        } catch (Throwable t) {
            return 16384;
        }
    }

    private final OutputStream out;
    private long pos = 0;
    private final List<byte[]> central = new ArrayList<>();

    public ZipWriter(OutputStream out) {
        this.out = out;
    }

    public void add(String name, byte[] data, boolean store) throws IOException {
        byte[] nb = name.getBytes(StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        crc.update(data);

        byte[] comp;
        int method;
        if (store) {
            method = 0;
            comp = data;
        } else {
            method = 8;
            comp = deflate(data);
        }

        byte[] extra = new byte[0];
        if (store) {
            long base = pos + 30 + nb.length;
            int pad = (int) ((ALIGN - (base % ALIGN)) % ALIGN);
            if (pad > 0) {
                if (pad < 6) pad += ALIGN;             // 4 header bytes + 2 alignment bytes
                extra = new byte[pad];
                extra[0] = 0x35;                       // 0xD935 alignment extra field
                extra[1] = (byte) 0xD9;
                int sz = pad - 4;
                extra[2] = (byte) (sz & 0xff);
                extra[3] = (byte) ((sz >> 8) & 0xff);
                extra[4] = (byte) (ALIGN & 0xff);      // the alignment value (16384)
                extra[5] = (byte) ((ALIGN >> 8) & 0xff);
            }
        }

        long offset = pos;
        ByteArrayOutputStream lh = new ByteArrayOutputStream();
        writeInt(lh, 0x04034b50);
        writeShort(lh, 20);
        writeShort(lh, 0);
        writeShort(lh, method);
        writeShort(lh, 0);                             // DOS time 00:00:00
        writeShort(lh, 0x5C21);                        // DOS date 2026-01-01 (valid)
        writeInt(lh, (int) crc.getValue());
        writeInt(lh, comp.length);
        writeInt(lh, data.length);
        writeShort(lh, nb.length);
        writeShort(lh, extra.length);
        lh.write(nb);
        lh.write(extra);

        out.write(lh.toByteArray());
        out.write(comp);
        pos += lh.size() + comp.length;

        ByteArrayOutputStream ce = new ByteArrayOutputStream();
        writeInt(ce, 0x02014b50);
        writeShort(ce, 20);
        writeShort(ce, 20);
        writeShort(ce, 0);
        writeShort(ce, method);
        writeShort(ce, 0);                             // DOS time 00:00:00
        writeShort(ce, 0x5C21);                        // DOS date 2026-01-01 (same as the local header)
        writeInt(ce, (int) crc.getValue());
        writeInt(ce, comp.length);
        writeInt(ce, data.length);
        writeShort(ce, nb.length);
        writeShort(ce, extra.length);
        writeShort(ce, 0);
        writeShort(ce, 0);
        writeShort(ce, 0);
        writeInt(ce, 0);
        writeInt(ce, (int) offset);
        ce.write(nb);
        ce.write(extra);
        central.add(ce.toByteArray());
    }

    public void finish() throws IOException {
        long cdStart = pos;
        for (byte[] c : central) {
            out.write(c);
            pos += c.length;
        }
        long cdSize = pos - cdStart;
        ByteArrayOutputStream eocd = new ByteArrayOutputStream();
        writeInt(eocd, 0x06054b50);
        writeShort(eocd, 0);
        writeShort(eocd, 0);
        writeShort(eocd, central.size());
        writeShort(eocd, central.size());
        writeInt(eocd, (int) cdSize);
        writeInt(eocd, (int) cdStart);
        writeShort(eocd, 0);
        out.write(eocd.toByteArray());
        out.flush();
        out.close();
    }

    private static byte[] deflate(byte[] data) {
        Deflater d = new Deflater(9, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        while (!d.finished()) {
            int n = d.deflate(buf);
            if (n == 0) break;
            bos.write(buf, 0, n);
        }
        d.end();
        return bos.toByteArray();
    }

    private static void writeShort(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff);
        o.write((v >>> 8) & 0xff);
    }

    private static void writeInt(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff);
        o.write((v >>> 8) & 0xff);
        o.write((v >>> 16) & 0xff);
        o.write((v >>> 24) & 0xff);
    }
}
