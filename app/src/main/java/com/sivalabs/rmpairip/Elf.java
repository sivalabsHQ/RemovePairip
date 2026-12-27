package com.sivalabs.rmpairip;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Reads the DT_NEEDED table of an ELF shared library (32/64-bit, LE/BE). */
public final class Elf {

    private Elf() {}

    public static List<String> needed(byte[] data) {
        List<String> out = new ArrayList<>();
        if (data == null || data.length < 64) return out;
        if (!(data[0] == 0x7f && data[1] == 'E' && data[2] == 'L' && data[3] == 'F')) return out;

        boolean is64 = data[4] == 2;
        ByteOrder order = data[5] == 1 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
        ByteBuffer b = ByteBuffer.wrap(data).order(order);

        long phoff;
        int phentsize, phnum;
        if (is64) {
            phoff = b.getLong(32);
            phentsize = b.getShort(54) & 0xffff;
            phnum = b.getShort(56) & 0xffff;
        } else {
            phoff = b.getInt(28) & 0xffffffffL;
            phentsize = b.getShort(42) & 0xffff;
            phnum = b.getShort(44) & 0xffff;
        }

        long dynOff = -1, dynSize = 0;
        List<long[]> loads = new ArrayList<>();
        for (int i = 0; i < phnum; i++) {
            int o = (int) (phoff + (long) i * phentsize);
            if (o + phentsize > data.length) break;
            int pType;
            long pOffset, pVaddr, pFilesz;
            if (is64) {
                pType = b.getInt(o);
                pOffset = b.getLong(o + 8);
                pVaddr = b.getLong(o + 16);
                pFilesz = b.getLong(o + 32);
            } else {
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
        if (dynOff < 0) return out;

        int entsize = is64 ? 16 : 8;
        long strtab = -1;
        List<Long> needed = new ArrayList<>();
        for (long o = dynOff; o + entsize <= dynOff + dynSize && o + entsize <= data.length; o += entsize) {
            long tag, val;
            if (is64) {
                tag = b.getLong((int) o);
                val = b.getLong((int) o + 8);
            } else {
                tag = b.getInt((int) o);
                val = b.getInt((int) o + 4) & 0xffffffffL;
            }
            if (tag == 0) break;
            if (tag == 1) needed.add(val);
            else if (tag == 5) strtab = val;
        }
        if (strtab < 0) return out;

        long base = -1;
        for (long[] l : loads) {
            if (l[0] <= strtab && strtab < l[1]) {
                base = l[2] + (strtab - l[0]);
                break;
            }
        }
        if (base < 0) return out;

        for (long n : needed) {
            long s = base + n;
            if (s < 0 || s >= data.length) continue;
            int e = (int) s;
            while (e < data.length && data[e] != 0) e++;
            out.add(new String(data, (int) s, e - (int) s, StandardCharsets.UTF_8));
        }
        return out;
    }
}
