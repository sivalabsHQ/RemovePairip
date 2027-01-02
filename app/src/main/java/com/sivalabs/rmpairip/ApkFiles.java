package com.sivalabs.rmpairip;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Safe APK file replacement: never delete the original first (a failed rename would lose the
 * patched APK), and never overwrite the APK in place (a mid-copy failure truncates it).
 * The new content is copied to &lt;apk&gt;.new and moved over the original atomically.
 */
public final class ApkFiles {

    private ApkFiles() {}

    /** moves src over dst without deleting dst first (API 24+ compatible). */
    public static boolean replace(File src, File dst) {
        try {
            if (src.renameTo(dst)) return true;
            return replaceCopy(src, dst) && src.delete();
        } catch (Throwable t) {
            AppLog.log(null, "replace failed: " + t);
            return false;
        }
    }

    /** copies src over dst safely via dst.new + rename (API 24+ compatible). */
    public static boolean replaceCopy(File src, File dst) {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".new");
        try {
            try (InputStream in = new FileInputStream(src);
                 OutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
            }
            if (tmp.renameTo(dst)) return true;
            // Fallback for filesystems where renameTo won't overwrite an existing file
            File bak = new File(dst.getParentFile(), dst.getName() + ".bak");
            if (bak.exists()) bak.delete();
            if (dst.exists() && !dst.renameTo(bak)) {
                return false;
            }
            if (tmp.renameTo(dst)) {
                if (bak.exists()) bak.delete();
                return true;
            }
            if (bak.exists()) bak.renameTo(dst);
            return false;
        } catch (Throwable t) {
            // keep the new file so nothing is lost; the original is untouched
            return false;
        }
    }

    /** reads all bytes from a file (API 24+ replacement for Files.readAllBytes). */
    public static byte[] readAllBytes(File f) throws Exception {
        try (InputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
            return bos.toByteArray();
        }
    }

    /** writes all bytes to a file (API 24+ replacement for Files.write). */
    public static void writeAllBytes(File f, byte[] data) throws Exception {
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(data);
        }
    }

    /** reads a zip entry and closes its stream (getInputStream holds a native inflater). */
    public static byte[] readEntry(java.util.zip.ZipFile z, java.util.zip.ZipEntry e)
            throws Exception {
        try (InputStream in = z.getInputStream(e)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
            return bos.toByteArray();
        }
    }
}
