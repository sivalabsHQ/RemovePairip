package com.sivalabs.rmpairip;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;

import java.io.File;

/**
 * When an app is uninstalled (PACKAGE_REMOVED, not an update), delete its dump folder:
 * /storage/emulated/0/sivalabs/pairip/<pkg> and the legacy /storage/emulated/0/Pairip/<pkg>.
 */
public class UninstallCleanupReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent == null || !Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())) return;
            // an app update also sends PACKAGE_REMOVED with EXTRA_REPLACING - keep the folder then
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            Uri data = intent.getData();
            if (data == null) return;
            String pkg = data.getSchemeSpecificPart();
            if (pkg == null || pkg.isEmpty() || pkg.equals(context.getPackageName())) return;

            File root = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
            File dir = new File(root, pkg);
            boolean deleted = deleteDir(dir);
            File legacy = new File(new File(Environment.getExternalStorageDirectory(), "Pairip"), pkg);
            deleted |= deleteDir(legacy);
            AppLog.log(context, "uninstall cleanup " + pkg + " deleted=" + deleted);
        } catch (Throwable ignored) {
        }
    }

    private static boolean deleteDir(File dir) {
        if (dir == null || !dir.exists()) return false;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) deleteDir(f);
                else f.delete();
            }
        }
        return dir.delete();
    }
}
