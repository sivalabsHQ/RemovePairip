package com.sivalabs.rmpairip;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Safe APK file replacement: never delete the original first (a failed rename would lose the
 * patched APK), and never overwrite the APK in place (a mid-copy failure truncates it).
 * The new content is copied to &lt;apk&gt;.new and moved over the original atomically.
 */
public final class ApkFiles {

    private ApkFiles() {}

    /** moves src over dst without deleting dst first. */
    public static boolean replace(File src, File dst) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Throwable t) {
            AppLog.log(null, "replace failed: " + t);
            return false;
        }
    }

    /** copies src over dst atomically: dst.new + move (the old dst stays until the move). */
    public static boolean replaceCopy(File src, File dst) {
        File tmp = new File(dst.getParentFile(), dst.getName() + ".new");
        try {
            try (InputStream in = new FileInputStream(src);
                 OutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
            }
            try {
                Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable atomicFail) {
                Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Throwable t) {
            // keep the new file so nothing is lost; the original is untouched
            return false;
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
