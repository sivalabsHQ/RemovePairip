package com.pairip.dumper;
import android.content.Context;
import android.net.Uri;
import java.io.File;
public class PairipPatcher {
    public interface Callback {
        void onDone(File file);
        void onError(Exception e);
        void onProgress(int percent, String message);
    }
    public static void convertApksToApk(String packageName, Uri apkUri, File outFile, File jsonFile, Context context, Callback callback) {}
}
