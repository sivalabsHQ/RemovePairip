package com.sivalabs.rmpairip;

import android.content.Context;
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

    /** true on an emulator (BlueStacks etc.) - PairIP checks the build fingerprint there. */
    public static boolean isEmulator() {
        try {
            String fp = android.os.Build.FINGERPRINT;
            String model = android.os.Build.MODEL;
            return (fp != null && (fp.startsWith("generic") || fp.contains("vbox") || fp.contains("emulator")))
                    || (model != null && (model.contains("sdk") || model.contains("Emulator")
                    || model.contains("BlueStacks") || model.contains("Android SDK built for")));
        } catch (Throwable t) {
            return false;
        }
    }

    /** The app's own ABI, from its native library folder (…/lib/x86_64 → "x86_64"). */
    public static String appAbi(Context ctx) {
        try {
            String dir = ctx.getApplicationInfo().nativeLibraryDir;
            if (dir != null && !dir.isEmpty()) return new File(dir).getName();
        } catch (Throwable ignored) {
        }
        return android.os.Build.SUPPORTED_ABIS.length > 0 ? android.os.Build.SUPPORTED_ABIS[0] : "?";
    }

    /**
     * true when the BlackBox container's native lib (libPairipDumper.so) is present for this
     * app's ABI. It is built for arm64-v8a and armeabi-v7a only, so on x86 / x86_64 emulators
     * the container cannot start - the x86_64 dump path is Dump lib inject (pairipjni).
     */
    public static boolean containerLibPresent(Context ctx) {
        try {
            String dir = ctx.getApplicationInfo().nativeLibraryDir;
            return dir != null && new File(dir, "libPairipDumper.so").exists();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onCreate() {
        try {
            super.onCreate();
        } catch (Throwable t) {
            // e.g. on an x86 emulator the BlackBox native lib cannot load - keep the app usable
            AppLog.log(this, "container init failed: " + t);
        }
        AppLog.log(this, "ABI: " + java.util.Arrays.toString(android.os.Build.SUPPORTED_ABIS)
                + " process64=" + is64Bit() + " emulator=" + isEmulator()
                + " sdk=" + android.os.Build.VERSION.SDK_INT
                + " page=" + pageSizeKb() + "KB");
        installCrashLogger();
        JavaDump.install(this);
        PairipJniDump.load(this);
        ConnectivityFix.install();
        BroadcastFix.install();
        resetSharedUserConfOnce();
        scheduleDumpResave();
    }

    /**
     * Virtual apps run inside this process - log their crash stack to rmpairip.log so the reason
     * a container app dies before the dump is visible without logcat.
     */
    private void installCrashLogger() {
        try {
            final Thread.UncaughtExceptionHandler prev =
                    Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                try {
                    StringBuilder sb = new StringBuilder("CRASH " + t.getName() + ": " + e);
                    StackTraceElement[] st = e.getStackTrace();
                    for (int i = 0; i < Math.min(st.length, 14); i++) {
                        sb.append("\n    at ").append(st[i]);
                    }
                    Throwable c = e.getCause();
                    if (c != null) sb.append("\n  cause: ").append(c);
                    AppLog.log(RmApp.this, sb.toString());
                } catch (Throwable ignored) {
                }
                if (prev != null) prev.uncaughtException(t, e);
            });
        } catch (Throwable ignored) {
        }
    }

    /**
     * The dumper writes pairip_dump.json right after the virtual Application's onCreate, so a
     * big app (many VMRunner calls) gives an incomplete dump. Re-save the dump every 5 s for
     * ~90 s so classes reached later in the run are captured too.
     */
    private void scheduleDumpResave() {
        try {
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            final Runnable r = new Runnable() {
                int n = 0;

                @Override
                public void run() {
                    try {
                        java.util.List dumps = com.pairip.dumper.DumpManager.getDumps(RmApp.this);
                        if (dumps != null && !dumps.isEmpty()) {
                            com.pairip.dumper.DumpManager.saveDumps(RmApp.this, dumps);
                        }
                    } catch (Throwable ignored) {
                    }
                    if (++n < 45) h.postDelayed(this, 2000);
                }
            };
            h.postDelayed(r, 2000);
        } catch (Throwable ignored) {
        }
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

    /** memory page size in KB (16 KB pages arrive with Android 15+ devices). */
    public static int pageSizeKb() {
        try {
            long ps = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
            return (int) (ps / 1024);
        } catch (Throwable t) {
            return 4;
        }
    }
}
