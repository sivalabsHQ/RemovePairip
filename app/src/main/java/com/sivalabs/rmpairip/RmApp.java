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

    /**
     * ABIs this device can run, in the order they must be tried:
     *  x86_64 emulator -> x86_64, x86, arm64-v8a, armeabi-v7a (ARM through translation)
     *  arm64 device    -> arm64-v8a, armeabi-v7a
     *  arm32 device    -> armeabi-v7a only
     * Build.SUPPORTED_ABIS already gives the device's own preference order; the fallbacks a
     * 64-bit device / emulator can also run are appended.
     */
    /**
     * canonical ABI order (used whenever a list has to be sorted): x86_64, x86, arm64-v8a,
     * armeabi-v7a - emulator ABIs first, then 64-bit ARM, then 32-bit ARM.
     */
    public static final String[] CANONICAL_ABIS = {"x86_64", "x86", "arm64-v8a", "armeabi-v7a"};

    public static java.util.List<String> abiOrder() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        try {
            for (String a : android.os.Build.SUPPORTED_ABIS) out.add(a);
        } catch (Throwable ignored) {
        }
        // No invented fallbacks: Build.SUPPORTED_ABIS is the device's own list in preference
        // order. A 64-bit-only phone lists only arm64-v8a (it cannot run armeabi-v7a), and an
        // x86_64 emulator lists only x86_64 / x86 unless its ARM translation adds the ARM ABIs.
        return new java.util.ArrayList<>(out);
    }

    /** the ABI class of this device: "arm64" | "arm32" | "x86_64" | "x86". */
    public static String abiClass(Context ctx) {
        String abi = appAbi(ctx);
        if (abi == null) return "?";
        if (abi.startsWith("arm64")) return "arm64";
        if (abi.startsWith("armeabi")) return "arm32";
        if (abi.equals("x86_64")) return "x86_64";
        if (abi.equals("x86")) return "x86";
        return abi;
    }

    /** true on a 64-bit ARM device (the only one with the PairIP dump hook in the container). */
    public static boolean isArm64(Context ctx) {
        return "arm64".equals(abiClass(ctx));
    }

    public static boolean isArm32(Context ctx) {
        return "arm32".equals(abiClass(ctx));
    }

    public static boolean isX86Device(Context ctx) {
        String c = abiClass(ctx);
        return c != null && c.startsWith("x86");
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
            if (dir != null && new File(dir, "libPairipDumper.so").exists()) return true;
            // check the other ABIs this device can run, in the device's preference order
            if (dir != null) {
                File parent = new File(dir).getParentFile();
                if (parent != null) {
                    for (String abi : abiOrder()) {
                        File f = new File(new File(parent, abi), "libPairipDumper.so");
                        if (f.exists()) return true;
                    }
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Which native libs are present for the ABIs this device can run (device order):
     * dump = libPairipDumper.so (container + dump hook, ARM only), jni = libpairipjni.so
     * (PairipJNI self-dumper, all 4 ABIs).
     */
    public static String libsSummary(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            File dir = new File(ctx.getApplicationInfo().nativeLibraryDir);
            File parent = dir.getParentFile();
            if (parent != null) {
                for (String abi : abiOrder()) {
                    File d = new File(parent, abi);
                    boolean dump = new File(d, "libPairipDumper.so").exists();
                    boolean jni = new File(d, "libpairipjni.so").exists();
                    if (dump || jni) {
                        sb.append(abi).append("(dump=").append(dump ? "Y" : "N")
                                .append(",jni=").append(jni ? "Y" : "N").append(") ");
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return sb.toString().trim();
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
                + " abi=" + appAbi(this) + " class=" + abiClass(this)
                + " process64=" + is64Bit() + " emulator=" + isEmulator()
                + " sdk=" + android.os.Build.VERSION.SDK_INT
                + " page=" + pageSizeKb() + "KB"
                + " libs: " + libsSummary(this));
        installCrashLogger();
        // the container starts a proxy process per virtual app - only the main process probes su
        try {
            if (getPackageName().equals(currentProcessName())) RootCheck.warmUp();
        } catch (Throwable ignored) {
        }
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
            // a background looper: saveDumps writes the whole json (never on the UI thread)
            android.os.HandlerThread ht = new android.os.HandlerThread("dump-resave");
            ht.start();
            final android.os.Handler h = new android.os.Handler(ht.getLooper());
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
                    if (++n < 18) h.postDelayed(this, 5000); // every 5 s for 90 s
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

    /** the name of the current process (null when it cannot be read). */
    public static String currentProcessName() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.FileReader("/proc/self/cmdline"))) {
            String line = r.readLine();
            if (line != null) return line.trim();
        } catch (Throwable ignored) {
        }
        return null;
    }
}
