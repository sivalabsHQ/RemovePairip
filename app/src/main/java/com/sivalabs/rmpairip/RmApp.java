package com.sivalabs.rmpairip;

import android.content.SharedPreferences;

import com.pairip.dumper.BoxApplication;

import java.io.File;

/** Application: dumper's BoxApplication (BlackBox init + dump hook) + Android 14/16 fixes. */
public class RmApp extends BoxApplication {

    private static final String PREFS = "rmpairip_fix";
    private static final String KEY_SUCONF = "shared_user_conf_reset_v1";

    @Override
    public void onCreate() {
        super.onCreate();
        ConnectivityFix.install();
        LocationFix.install();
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
