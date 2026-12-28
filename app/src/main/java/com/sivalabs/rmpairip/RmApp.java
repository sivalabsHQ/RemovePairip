package com.sivalabs.rmpairip;

import android.content.SharedPreferences;

import com.pairip.dumper.BoxApplication;

import java.io.File;

/** Application: dumper's BoxApplication (BlackBox init + dump hook) + Android 14/16 fixes. */
public class RmApp extends BoxApplication {

    private static final String PREFS = "rmpairip_fix";
    private static final String KEY_SUCONF = "shared_user_conf_reset_v1";

    /** true when the process runs 64-bit (arm64-v8a lib is used); false = 32-bit (armeabi-v7a). */
    public static boolean is64Bit() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) return android.os.Process.is64Bit();
        } catch (Throwable ignored) {
        }
        for (String abi : android.os.Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi)) return true;
        }
        return false;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.log(this, "ABI: " + java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS)
                + " process64=" + is64Bit());
        ConnectivityFix.install();
        BroadcastFix.install();
        resetSharedUserConfOnce();
    }

    /**
     * BlackBox's SharedUserSetting.loadSharedUsers() throws a Parcel error (logged as
     * "E Parcel ... loadSharedUsers") when the shared_user_conf file is stale/corrupt, which
     * breaks the virtual package manager. Delete it once so BlackBox rebuilds it.
     */
    private void resetSharedUserConfOnce() {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            if (sp.getBoolean(KEY_SUCONF, false)) return;
            File f = top.niunaijun.blackbox.core.env.BEnvironment.getSharedUserConf();
            if (f != null && f.exists()) f.delete();
            sp.edit().putBoolean(KEY_SUCONF, true).apply();
        } catch (Throwable ignored) {
        }
    }
}
