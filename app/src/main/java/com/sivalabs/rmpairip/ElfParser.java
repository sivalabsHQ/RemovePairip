package com.sivalabs.rmpairip;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Read-only parser for ELF shared library metadata and DT_NEEDED dependencies (32/64-bit, LE/BE). */
public final class ElfParser {

    public static final class ElfInfo {
        public final boolean valid;
        public final int bitness;
        public final String endian;
        public final List<String> needed;

        ElfInfo(boolean valid, int bitness, String endian, List<String> needed) {
            this.valid = valid;
            this.bitness = bitness;
            this.endian = endian;
            this.needed = needed;
        }
    }

    private ElfParser() {}

    public static ElfInfo parse(byte[] data) {
        List<String> out = new ArrayList<>();
        if (data == null || data.length < 64) {
            return new ElfInfo(false, 0, "", out);
        }
        if (!(data[0] == 0x7f && data[1] == 'E' && data[2] == 'L' && data[3] == 'F')) {
            return new ElfInfo(false, 0, "", out);
        }

        int elfClass = data[4] & 0xff;
        boolean is64 = elfClass == 2;
        if (!is64 && elfClass != 1) {
            return new ElfInfo(false, 0, "", out);
        }

        int dataEnc = data[5] & 0xff;
        ByteOrder order = dataEnc == 1 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
        String endian = dataEnc == 1 ? "LE" : "BE";
        ByteBuffer b = ByteBuffer.wrap(data).order(order);

        long phoff;
        int phentsize;
        int phnum;
        if (is64) {
            phoff = b.getLong(32);
            phentsize = b.getShort(54) & 0xffff;
            phnum = b.getShort(56) & 0xffff;
        } else {
            phoff = b.getInt(28) & 0xffffffffL;
            phentsize = b.getShort(42) & 0xffff;
            phnum = b.getShort(44) & 0xffff;
        }

        if (phoff < 0 || phentsize <= 0) {
            return new ElfInfo(true, is64 ? 64 : 32, endian, out);
        }

        long dynOff = -1;
        long dynSize = 0;
        List<long[]> loads = new ArrayList<>();
        for (int i = 0; i < phnum; i++) {
            long pos = phoff + (long) i * phentsize;
            if (pos < 0 || pos + phentsize > data.length) break;
            int o = (int) pos;
            int pType;
            long pOffset;
            long pVaddr;
            long pFilesz;
            if (is64) {
                if (o + 40 > data.length) break;
                pType = b.getInt(o);
                pOffset = b.getLong(o + 8);
                pVaddr = b.getLong(o + 16);
                pFilesz = b.getLong(o + 32);
            } else {
                if (o + 20 > data.length) break;
                pType = b.getInt(o);
                pOffset = b.getInt(o + 4) & 0xffffffffL;
                pVaddr = b.getInt(o + 8) & 0xffffffffL;
                pFilesz = b.getInt(o + 16) & 0xffffffffL;
            }
            if (pType == 1) {
                loads.add(new long[]{pVaddr, pVaddr + pFilesz, pOffset});
            } else if (pType == 2) {
                dynOff = pOffset;
                dynSize = pFilesz;
            }
        }

        if (dynOff < 0 || dynOff >= data.length) {
            return new ElfInfo(true, is64 ? 64 : 32, endian, out);
        }

        int entsize = is64 ? 16 : 8;
        long strtab = -1;
        List<Long> neededOffsets = new ArrayList<>();
        long dynEnd = Math.min(data.length, dynOff + Math.max(0, dynSize));
        for (long o = dynOff; o + entsize <= dynEnd; o += entsize) {
            long tag;
            long val;
            if (is64) {
                tag = b.getLong((int) o);
                val = b.getLong((int) o + 8);
            } else {
                tag = b.getInt((int) o);
                val = b.getInt((int) o + 4) & 0xffffffffL;
            }
            if (tag == 0) break;
            if (tag == 1) neededOffsets.add(val);
            else if (tag == 5) strtab = val;
        }

        if (strtab < 0) {
            return new ElfInfo(true, is64 ? 64 : 32, endian, out);
        }

        long base = -1;
        for (long[] l : loads) {
            if (l[0] <= strtab && strtab < l[1]) {
                base = l[2] + (strtab - l[0]);
                break;
            }
        }
        if (base < 0 || base >= data.length) {
            return new ElfInfo(true, is64 ? 64 : 32, endian, out);
        }

        for (long n : neededOffsets) {
            long s = base + n;
            if (s < 0 || s >= data.length) continue;
            int e = (int) s;
            while (e < data.length && data[e] != 0) e++;
            out.add(new String(data, (int) s, e - (int) s, StandardCharsets.UTF_8));
        }

        return new ElfInfo(true, is64 ? 64 : 32, endian, out);
    }
}
