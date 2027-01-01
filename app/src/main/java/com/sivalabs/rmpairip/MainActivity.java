package com.sivalabs.rmpairip;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.widget.LinearLayout;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipFile;
import java.util.zip.ZipEntry;
import java.util.Enumeration;
import com.pairip.dumper.PairipPatcher;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.GmsCore;
import top.niunaijun.blackbox.entity.pm.InstallResult;

/** Main screen: PairIP apps only, Uninstall/Install GMS pill, Dumps pill, Install/Remove action. */
public class MainActivity extends Activity {

    static final String PAIRIP_APP_CLASS = "com.pairip.application.Application";
    private static final int REQ_FILE = 5001;
    private static final int REQ_MERGE = 5002;
    private static final int REQ_DUMPLIB = 5003;
    private static final int REQ_STORAGE_PERM = 5004;
    private AppRow pendingDumpLibRow;
    private static final String ACTION_INSTALL_RESULT = "com.sivalabs.rmpairip.INSTALL_RESULT";
    private BroadcastReceiver installReceiver;
    static final File DUMP_ROOT = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
    static final File LEGACY_ROOT = new File(Environment.getExternalStorageDirectory(), "Pairip");

    static final class AppRow {
        final String appName;
        final String packageName;
        final Drawable icon;
        final boolean installed;
        final boolean vInstalled;
        final boolean hasPatch;
        final boolean pairip;
        final int kind; // 1 = LicenseCheck only, 2 = PairIP VM (dumpable)

        AppRow(String appName, String packageName, Drawable icon, boolean installed, boolean vInstalled,
               boolean hasPatch, boolean pairip) {
            this.appName = appName;
            this.packageName = packageName;
            this.icon = icon;
            this.installed = installed;
            this.vInstalled = vInstalled;
            this.hasPatch = hasPatch;
            this.pairip = pairip;
            this.kind = pairip ? 2 : 0;
        }

        AppRow(String appName, String packageName, Drawable icon, boolean installed, boolean vInstalled,
               boolean hasPatch, boolean pairip, int kind) {
            this.appName = appName;
            this.packageName = packageName;
            this.icon = icon;
            this.installed = installed;
            this.vInstalled = vInstalled;
            this.hasPatch = hasPatch;
            this.pairip = pairip;
            this.kind = kind;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<AppRow> rows = new ArrayList<>();

    private ProgressBar progressBar;
    private View loadingOverlay;
    private TextView loadingTitleView;
    private TextView loadingMsgView;
    private TextView loadingPercentView;
    private ProgressBar loadingBar;
    private TextView tvEmpty;
    private TextView tvAppCount;
    private AppAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        progressBar = findViewById(R.id.progressBar);
        loadingOverlay = findViewById(R.id.loadingOverlay);
        loadingTitleView = findViewById(R.id.tvLoadTitle);
        loadingMsgView = findViewById(R.id.tvLoadMsg);
        loadingPercentView = findViewById(R.id.tvLoadPercent);
        loadingBar = findViewById(R.id.loadingBar);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvAppCount = findViewById(R.id.tvAppCount);
        ListView listApps = findViewById(R.id.listApps);

        adapter = new AppAdapter();
        listApps.setAdapter(adapter);

        listApps.setOnItemClickListener((parent, view, position, id) -> {
            AppRow row = rows.get(position);
            launchVirtual(row);
        });

        resumePendingDump();
        ensureDumpRoot();
        refreshRootStatus();
        JavaDump.install(this);

        TextView btnTheme = findViewById(R.id.btnTheme);
        btnTheme.setText(Theme.isLight(this) ? "Light Theme" : "Dark Theme");
        btnTheme.setOnClickListener(v -> Theme.toggle(this));
        findViewById(R.id.btnFile).setOnClickListener(v -> pickFile());
        findViewById(R.id.btnSmali).setOnClickListener(v -> openSmaliHard());
        findViewById(R.id.btnMerge).setOnClickListener(v -> pickMergeFile());
        findViewById(R.id.btnLog).setOnClickListener(v -> showAppLog());


        findViewById(R.id.btnReports).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, ReportsActivity.class)));

        installReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    // the system asks us to show the confirmation dialog
                    Intent confirm = null;
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        confirm = i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                    } else {
                        confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    }
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try {
                            startActivity(confirm);
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this, "Confirm dialog failed: " + t,
                                    Toast.LENGTH_LONG).show();
                        }
                    } else {
                        Toast.makeText(MainActivity.this, "No confirmation intent from installer",
                                Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                if (status == PackageInstaller.STATUS_SUCCESS) {
                    Toast.makeText(MainActivity.this, "Installed on phone", Toast.LENGTH_LONG).show();
                } else {
                    String readable = installStatusText(status);
                    String detail = msg == null ? "" : msg;
                    if (detail.contains("NO_MATCHING_ABIS")) {
                        readable = "This APK is built for another CPU type (ABI) - e.g. 32-bit only on a 64-bit phone";
                    }
                    Toast.makeText(MainActivity.this, readable + "\n" + detail, Toast.LENGTH_LONG).show();
                    log("install failed: " + status + " " + detail);
                }
                loadPairipApps();
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_INSTALL_RESULT);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, filter);
        }

        requestAllFilesAccess();
        checkFreshInstallCleanup();
        loadPairipApps();
        log("device ABI " + RmApp.appAbi(this) + " (" + RmApp.abiClass(this)
                + ") - ABI order: " + RmApp.abiOrder()
                + " · canonical: " + java.util.Arrays.toString(RmApp.CANONICAL_ABIS));
        if (RmApp.isArm32(this)) {
            log("32-bit ARM device: container uses the armeabi-v7a native lib");
        } else if (RmApp.isX86Device(this)) {
            log("x86 emulator: no container lib for this ABI - dump goes through Dump lib"
                    + " inject (pairipjni x86 / x86_64)");
        }
        if (!RmApp.containerLibPresent(this)) {
            log("container native lib missing for ABI " + RmApp.appAbi(this)
                    + " - dump goes through Dump lib inject");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkFreshInstallCleanup(); // retry once the storage permission is granted
        loadPairipApps();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            if (installReceiver != null) unregisterReceiver(installReceiver);
        } catch (Throwable ignored) {
        }
        executor.shutdownNow();
    }

    private void showLoading(String title, String msg) {
        AppLog.log(this, "showLoading: " + title);
        if (loadingOverlay == null) return;
        if (loadingTitleView != null) loadingTitleView.setText(title);
        if (loadingMsgView != null) loadingMsgView.setText(msg);
        if (loadingBar != null) loadingBar.setProgress(0);
        if (loadingPercentView != null) loadingPercentView.setText("0%");
        loadingOverlay.setVisibility(View.VISIBLE);
    }

    private void updateLoading(int percent, String msg) {
        if (loadingOverlay == null || loadingOverlay.getVisibility() != View.VISIBLE) return;
        if (loadingMsgView != null) loadingMsgView.setText(msg);
        if (loadingBar != null) loadingBar.setProgress(percent);
        if (loadingPercentView != null) loadingPercentView.setText(percent + "%");
    }

    /** true while a PairIP dump is running - the loading screen must stay up until it ends. */
    private volatile boolean dumpBusy = false;

    private void hideLoading() {
        if (dumpBusy) {
            AppLog.log(this, "hideLoading blocked (dump running)");
            return; // a dump is running: the overlay stays until it finishes
        }
        if (loadingOverlay != null) loadingOverlay.setVisibility(View.GONE);
    }

    /** runs on the executor; ignored when the activity is already destroyed (executor shut down). */
    private void bg(Runnable r) {
        try {
            executor.execute(r);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    private void log(String msg) {
        AppLog.log(this, msg);
    }

    /** App log dialog (file based - works when Android 17 blocks logcat). */
    private void showAppLog() {
        final String text = AppLog.read(this);
        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextIsSelectable(true);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad, pad, pad);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new android.app.AlertDialog.Builder(this)
                .setTitle("App log")
                .setView(sv)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("rmpairip log", text));
                        Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show();
                    } catch (Throwable t) {
                        Toast.makeText(this, "Copy failed: " + t, Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Clear", (d, w) -> {
                    AppLog.clear(this);
                    Toast.makeText(this, "Log cleared", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    /** Open a folder: system "Open with" chooser / file manager list. */
    private void openFolder(String rel) {
        FolderOpener.open(this, rel);
    }

    private static String installStatusText(int status) {
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return "Install blocked by the system";
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return "Install cancelled";
            case PackageInstaller.STATUS_FAILURE_INVALID:
                return "Invalid APK (corrupt or bad signature)";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return "Conflicts with an installed app (same package, different signature)";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "Not enough storage";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "Incompatible with this device";
            default:
                return "Install failed (status " + status + ")";
        }
    }

    /** ABIs of the native libs inside the picked APKs (empty = no native libs). */
    private java.util.Set<String> abisOf(java.util.List<File> apks) {
        java.util.Set<String> abis = new java.util.HashSet<>();
        for (File f : apks) {
            try (ZipFile z = new ZipFile(f)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.startsWith("lib/") && n.endsWith(".so")) {
                        String[] parts = n.split("/");
                        if (parts.length > 1) abis.add(parts[1]);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return abis;
    }

    private void pickMergeFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_MERGE);
    }

    /**
     * Merge an .apks bundle into one APK and drop the PairIP LicenseCheck components
     * (com.pairip.licensecheck.LicenseActivity / LicenseContentProvider) from the manifest -
     * the same manifest sanitize Smali Fox's apkpatcher Merger does.
     */
    private void mergeApks(final Uri uri) {
        log("mergeApks " + uri);
        showLoading("Merging APKs", "Extracting bundle...");
        bg(() -> {
            try {
                File cached = copyToCache(uri);
                File dir = extractBundle(cached);
                if (dir == null) {
                    mainHandler.post(() -> {
                        hideLoading();
                        Toast.makeText(this, "Not an .apks bundle", Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                mainHandler.post(() -> updateLoading(30, "Merging modules..."));
                com.reandroid.apk.ApkBundle bundle = new com.reandroid.apk.ApkBundle();
                bundle.loadApkDirectory(dir);
                com.reandroid.apk.ApkModule module = bundle.mergeModules();
                mainHandler.post(() -> updateLoading(60, "Sanitizing manifest..."));
                com.reandroid.arsc.chunk.xml.AndroidManifestBlock manifest = module.getAndroidManifest();
                String pkg = null;
                if (manifest != null) {
                    pkg = manifest.getPackageName();
                    try {
                        manifest.setExtractNativeLibs(Boolean.TRUE);
                    } catch (Throwable ignored) {
                    }
                    com.reandroid.arsc.chunk.xml.ResXmlElement app = manifest.getApplicationElement();
                    if (app != null) {
                        app.removeElementsIf(el -> {
                            String n = com.reandroid.arsc.chunk.xml.AndroidManifestBlock.getAndroidNameValue(el);
                            return n != null && n.contains("com.pairip.licensecheck");
                        });
                    }
                }
                mainHandler.post(() -> updateLoading(80, "Writing merged APK..."));
                String name = pkg != null ? pkg : "merged";
                File outDir = new File(DUMP_ROOT, name);
                outDir.mkdirs();
                File out = new File(outDir, name + "_merged.apk");
                module.writeApk(out);
                try {
                    module.close();
                } catch (Throwable ignored) {
                }
                final String outPath = out.getAbsolutePath();
                final long size = out.length();
                mainHandler.post(() -> {
                    updateLoading(100, "Done");
                    hideLoading();
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("Merged APK")
                            .setMessage(outPath + "\n" + (size / 1024) + " KB\nPairIP LicenseCheck components removed")
                            .setPositiveButton("Close", null)
                            .setNeutralButton("Open Location", (d, w) -> openFolder("sivalabs/pairip/" + name))
                            .show();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Merge failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /** Opens the bundled Smali Hard (smalifox) analyzer/patcher UI. */
    private void openSmaliHard() {
        log("openSmaliHard");
        try {
            startActivity(new Intent(this, SmaliActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, "Smali Hard failed: " + t, Toast.LENGTH_LONG).show();
        }
    }

    private void pickFile() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_FILE);
        } catch (Throwable t) {
            Toast.makeText(this, "Picker failed: " + t, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQ_MERGE) {
            mergeApks(data.getData());
            return;
        }
        if (requestCode == REQ_DUMPLIB) {
            runDumpLibInject(data.getData());
            return;
        }
        if (requestCode != REQ_FILE) return;
        // simple flow: pick a file -> install it on the phone right away; the app then shows in
        // the list and the normal Install (container) -> row tap (launch) -> dump flow runs.
        installOnPhone(data.getData());
    }

    private File copyToCache(Uri uri) throws Exception {
        File out = new File(getCacheDir(), "picked_file.bin");
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while (in != null && (n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        return out;
    }

    private String resolvePackageName(File file) {
        try {
            PackageInfo pi = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
            if (pi != null) return pi.packageName;
        } catch (Throwable ignored) {
        }
        try (ZipFile zf = new ZipFile(file)) {
            ZipEntry base = null, first = null;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.endsWith(".apk")) continue;
                if (n.equals("base.apk")) { base = e; break; }
                if (first == null) first = e;
            }
            ZipEntry pick = base != null ? base : first;
            if (pick == null) return null;
            File tmp = new File(getCacheDir(), "picked_base.apk");
            try (InputStream in = zf.getInputStream(pick);
                 OutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            PackageInfo pi = getPackageManager().getPackageArchiveInfo(tmp.getAbsolutePath(), 0);
            return pi != null ? pi.packageName : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Install the picked file into the BlackBox container.
     * - single .apk  -> install as is (original signature kept)
     * - .apks/.apkm/.xapk bundle -> install its base.apk (original, signed - the merged APK fails
     *   the signature check / crashes PairIP) and copy the split .so files into the virtual app's
     *   lib dir so the app's native libs are found.
     */
    private File extractBundle(File cached) {
        try {
            File dir = new File(getCacheDir(), "bundle_apks");
            deleteTree(dir);
            if (!dir.mkdirs() && !dir.exists()) return null;
            int count = 0;
            try (ZipFile zf = new ZipFile(cached)) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (!n.endsWith(".apk")) continue;
                    File out = new File(dir, new File(n).getName());
                    try (InputStream in = zf.getInputStream(e);
                         OutputStream os = new FileOutputStream(out)) {
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                    }
                    count++;
                }
            }
            return count > 0 ? dir : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Copy the split APKs' .so files into the virtual app's lib dirs.
     * BlackBox's ApplicationInfo.nativeLibraryDir is BEnvironment.getAppLibDir(pkg)
     * (…/localhost/data/app/<pkg>/lib) while getDataLibDir(pkg, userId) is a different path,
     * so write both.
     */
    private String copySplitLibs(File bundleDir, String pkg) {
        int copied = 0;
        StringBuilder info = new StringBuilder();
        java.util.List<File> targets = new java.util.ArrayList<>();
        try {
            File dataLib = top.niunaijun.blackbox.core.env.BEnvironment.getDataLibDir(pkg, 0);
            if (dataLib != null) targets.add(dataLib);
        } catch (Throwable ignored) {
        }
        try {
            File appLib = top.niunaijun.blackbox.core.env.BEnvironment.getAppLibDir(pkg);
            if (appLib != null) targets.add(appLib);
        } catch (Throwable ignored) {
        }
        if (targets.isEmpty()) return "no lib dir";
        try {
            File[] apks = bundleDir.listFiles();
            if (apks == null) return "no apks";
            for (File apk : apks) {
                try (ZipFile zf = new ZipFile(apk)) {
                    Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        String n = e.getName();
                        if (!n.endsWith(".so")) continue;
                        // only the ABI this device runs: a 64-bit process must not get a 32-bit ELF
                        if (!n.startsWith("lib/" + RmApp.appAbi(this) + "/")) continue;
                        byte[] data;
                        try (InputStream in = zf.getInputStream(e)) {
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[65536];
                            int r;
                            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                            data = bos.toByteArray();
                        }
                        for (File dir : targets) {
                            if (!dir.exists() && !dir.mkdirs()) continue;
                            File out = new File(dir, new File(n).getName());
                            try (OutputStream os = new FileOutputStream(out)) {
                                os.write(data);
                            }
                            copied++;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            return "error: " + t;
        }
        for (File d : targets) info.append(d.getAbsolutePath()).append(' ');
        return copied + " libs -> " + info;
    }

    private static void deleteTree(File f) {
        if (f == null) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        f.delete();
    }

    /**
     * Install the picked file on the phone itself (system installer, split-aware).
     * The original signatures are kept, so PairIP accepts the install and the app's splits
     * (libs / resources) are present - needed before the container "Install" + row tap.
     */
    private void installOnPhone(final Uri uri) {
        log("installOnPhone " + uri);
        showLoading("Installing on phone", "Preparing APKs...");
        bg(() -> {
            try {
                File cached = copyToCache(uri);
                PackageInfo pi = null;
                try {
                    pi = getPackageManager().getPackageArchiveInfo(cached.getAbsolutePath(), 0);
                } catch (Throwable ignored) {
                }
                java.util.List<File> apks = new java.util.ArrayList<>();
                if (pi != null) {
                    apks.add(cached);
                } else {
                    File dir = extractBundle(cached);
                    if (dir == null) {
                        mainHandler.post(() -> {
                            hideLoading();
                            Toast.makeText(this, "Not an APK or .apks bundle", Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                    File[] fs = dir.listFiles();
                    if (fs != null) for (File f : fs) if (f.getName().endsWith(".apk")) apks.add(f);
                }
                if (apks.isEmpty()) {
                    mainHandler.post(() -> {
                        hideLoading();
                        Toast.makeText(this, "No APK in file", Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                // ABI check: installing a 32-bit-only APK on a 64-bit-only phone always fails
                java.util.Set<String> abis = abisOf(apks);
                if (!abis.isEmpty()) {
                    boolean match = false;
                    for (String d : android.os.Build.SUPPORTED_ABIS) {
                        if (abis.contains(d)) {
                            match = true;
                            break;
                        }
                    }
                    if (!match) {
                        final String have = android.os.Build.SUPPORTED_ABIS.length > 0
                                ? android.os.Build.SUPPORTED_ABIS[0] : "?";
                        final String apkAbi = String.valueOf(abis);
                        mainHandler.post(() -> {
                            hideLoading();
                            new android.app.AlertDialog.Builder(this)
                                    .setTitle("ABI mismatch")
                                    .setMessage("This APK is built for " + apkAbi
                                            + "\nThis phone runs " + have
                                            + "\n\nIt cannot be installed here (INSTALL_FAILED_NO_MATCHING_ABIS)."
                                            + " Use a 32-bit phone for an armeabi-v7a APK.")
                                    .setPositiveButton("Close", null)
                                    .show();
                        });
                        log("install aborted: ABI mismatch apk=" + apkAbi + " device=" + have);
                        return;
                    }
                }
                PackageInstaller installer = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                // the session size must be set: some OEMs reject commit() with
                // STATUS_FAILURE_STORAGE (-4) when it is 0
                long totalBytes = 0;
                for (File f : apks) totalBytes += f.length();
                params.setSize(totalBytes);
                int id = installer.createSession(params);
                PackageInstaller.Session session = null;
                try {
                    session = installer.openSession(id);
                } catch (Throwable t) {
                    // a session id that is never opened must be abandoned (session limit)
                    try {
                        installer.abandonSession(id);
                    } catch (Throwable ignored) {
                    }
                    throw t;
                }
                try {
                    int n = 0;
                    for (File f : apks) {
                        try (java.io.InputStream in = new java.io.FileInputStream(f);
                             java.io.OutputStream out = session.openWrite(f.getName(), 0, f.length())) {
                            byte[] buf = new byte[65536];
                            int r;
                            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                            session.fsync(out);
                        }
                        n++;
                        final int done = n;
                        mainHandler.post(() -> updateLoading(20 + done * 60 / apks.size(),
                                "Writing " + done + "/" + apks.size() + " APKs..."));
                    }
                    Intent resultIntent = new Intent(ACTION_INSTALL_RESULT).setPackage(getPackageName());
                    android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(this, id, resultIntent,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE);
                    session.commit(pending.getIntentSender());
                } catch (Throwable t) {
                    // never leave the session open (it holds a full copy of the APKs)
                    try {
                        installer.abandonSession(id);
                    } catch (Throwable ignored) {
                    }
                    throw t;
                } finally {
                    try {
                        session.close();
                    } catch (Throwable ignored) {
                    }
                }
                final int total = apks.size();
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Install prompt: " + total + " APKs - confirm the install dialog",
                            Toast.LENGTH_LONG).show();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Install failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /** Install the picked file into the BlackBox container and launch it -> dump hook writes pairip_dump.json. */
    private void fileDump(final Uri uri, final String pkg) {
        showLoading("Dumping " + (pkg != null ? pkg : "APK"), "Installing in container...");
        bg(() -> {
            try {
                File cached = copyToCache(uri);
                PackageInfo pi = null;
                try {
                    pi = getPackageManager().getPackageArchiveInfo(cached.getAbsolutePath(), 0);
                } catch (Throwable ignored) {
                }
                File apkToInstall;
                File bundleDir = null;
                if (pi != null) {
                    apkToInstall = cached;
                } else {
                    bundleDir = extractBundle(cached);
                    if (bundleDir == null) {
                        mainHandler.post(() -> {
                            hideLoading();
                            Toast.makeText(this, "Not an APK or .apks bundle", Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                    File base = new File(bundleDir, "base.apk");
                    if (!base.exists()) {
                        // never take a split (config.*) as the base apk
                        base = null;
                        File[] fs = bundleDir.listFiles();
                        if (fs != null) {
                            for (File f : fs) {
                                if (f.isFile() && f.getName().endsWith(".apk")
                                        && !f.getName().contains("config.")) { base = f; break; }
                            }
                            if (base == null) {
                                for (File f : fs) {
                                    if (f.isFile() && f.getName().startsWith("base")
                                            && f.getName().endsWith(".apk")) { base = f; break; }
                                }
                            }
                        }
                    }
                    apkToInstall = base;
                }
                if (apkToInstall == null) {
                    mainHandler.post(() -> {
                        hideLoading();
                        Toast.makeText(this, "No APK found in file", Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                InstallResult res = BlackBoxCore.get().installPackageAsUser(apkToInstall, 0);
                boolean ok = res != null && res.success;
                String p = (pkg != null && !pkg.isEmpty()) ? pkg : (res != null ? res.packageName : null);
                if (ok && p != null) {
                    mainHandler.post(() -> updateLoading(70, "Copying native libs..."));
                    final String libInfo = bundleDir != null ? copySplitLibs(bundleDir, p) : "single apk";
                    mainHandler.post(() -> Toast.makeText(this, "Libs: " + libInfo, Toast.LENGTH_LONG).show());
                    mainHandler.post(() -> updateLoading(90, "Launching app in container..."));
                    BlackBoxCore.get().stopPackage(p, 0);
                    final String since = new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS",
                            java.util.Locale.US).format(new java.util.Date());
                    android.content.Intent li = null;
                    try {
                        li = BlackBoxCore.getBPackageManager().getLaunchIntentForPackage(p, 0);
                    } catch (Throwable ignored) {
                    }
                    boolean launched = false;
                    String how = "launchIntent=null";
                    if (li != null) {
                        try {
                            BlackBoxCore.get().startActivity(li, 0);
                            launched = true;
                            how = "launchIntent=ok";
                        } catch (Throwable t) {
                            how = "startActivity error: " + t;
                        }
                    } else {
                        // no launcher intent from the virtual package manager -> build one from the APK manifest
                        try {
                            PackageInfo api = getPackageManager().getPackageArchiveInfo(
                                    apkToInstall.getAbsolutePath(), PackageManager.GET_ACTIVITIES);
                            if (api != null && api.activities != null && api.activities.length > 0) {
                                android.content.Intent i2 = new android.content.Intent(android.content.Intent.ACTION_MAIN);
                                i2.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
                                i2.setClassName(p, api.activities[0].name);
                                BlackBoxCore.get().startActivity(i2, 0);
                                launched = true;
                                how = "fallback activity=" + api.activities[0].name;
                            } else {
                                how = "no activities in apk manifest";
                            }
                        } catch (Throwable t) {
                            how = "fallback error: " + t;
                        }
                    }
                    final boolean launchedF = launched;
                    final String howF = how;
                    final boolean inst = BlackBoxCore.get().isInstalled(p, 0);
                    mainHandler.post(() -> {
                        hideLoading();
                        Toast.makeText(this, "Launched " + p + (launchedF ? "" : " (launch failed: " + howF + ")"),
                                Toast.LENGTH_LONG).show();
                    });

                } else {
                    mainHandler.post(() -> {
                        hideLoading();
                        Toast.makeText(this,
                                "Install failed: " + (res != null ? res.msg : "unknown"), Toast.LENGTH_LONG).show();
                    });
                }
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Dump failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /** Patch the picked file with its existing pairip_dump.json. */
    private void filePatch(final Uri uri, final String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            Toast.makeText(this, "Cannot read package name from file", Toast.LENGTH_LONG).show();
            return;
        }
        final File dir = new File(DUMP_ROOT, pkg);
        final File json = new File(dir, "pairip_dump.json");
        if (!json.exists()) {
            Toast.makeText(this, "No dump JSON for " + pkg + " - run Dump JSON first", Toast.LENGTH_LONG).show();
            return;
        }
        if (!dir.exists()) dir.mkdirs();
        final File out = new File(dir, pkg + "_patched.apk");
        showLoading("Patching " + pkg, "Starting...");
        bg(() -> {
            try {
                PairipPatcher.convertApksToApk(null, uri, out, json, this, new PairipPatcher.Callback() {
                    @Override public void onProgress(int percent, String message) {
                        mainHandler.post(() -> updateLoading(percent, message));
                    }
                    @Override public void onDone(File file) {
                        mainHandler.post(() -> {
                            hideLoading();
                            Toast.makeText(MainActivity.this,
                                    "Patched: " + file.getAbsolutePath(), Toast.LENGTH_LONG).show();
                        });
                    }
                    @Override public void onError(Exception e) {
                        mainHandler.post(() -> {
                            hideLoading();
                            Toast.makeText(MainActivity.this,
                                    "Patch failed: " + e, Toast.LENGTH_LONG).show();
                        });
                    }
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Patch failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void requestAllFilesAccess() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("rmpairip_fix", MODE_PRIVATE);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                if (Environment.isExternalStorageManager()) return; // already granted - no popup
                if (sp.getBoolean("asked_all_files", false)) {
                    log("all files access missing (already asked once, not prompting again)");
                    return;
                }
                sp.edit().putBoolean("asked_all_files", true).apply();
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
            // Android 9/10 (LDPlayer 9 is Android 9): WRITE_EXTERNAL_STORAGE is a runtime permission,
            // without it the sivalabs folder can never be created
            if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED) return; // already granted - no popup
            if (sp.getBoolean("asked_storage", false)) {
                log("storage permission missing (already asked once, not prompting again)");
                return;
            }
            sp.edit().putBoolean("asked_storage", true).apply();
            requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_PERM);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_STORAGE_PERM) return;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        log("storage permission: " + (granted ? "granted" : "denied"));
        ensureDumpRoot();
    }

    /** Creates /storage/emulated/0/sivalabs/pairip and logs whether it worked. */
    private void ensureDumpRoot() {
        try {
            boolean ok = DUMP_ROOT.isDirectory() || DUMP_ROOT.mkdirs();
            log("sivalabs folder " + DUMP_ROOT.getAbsolutePath() + ": "
                    + (ok ? "ready" : "FAILED (storage permission?)"));
        } catch (Throwable t) {
            log("sivalabs folder failed: " + t);
        }
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void loadPairipApps() {
        progressBar.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);

        bg(() -> {
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN);
            query.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);

            Set<String> seen = new HashSet<>();
            List<AppRow> loaded = new ArrayList<>();
            String selfPkg = getPackageName();

            for (ResolveInfo ri : resolved) {
                if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                String pkg = ai.packageName;
                if (pkg == null || pkg.equals(selfPkg) || !seen.add(pkg)) continue;

                boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isUpdatedSystem = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                if (isSystem && !isUpdatedSystem) continue;

                int kind = pairipKind(ai);
                if (kind == 0) continue;

                String name = pkg;
                Drawable icon = null;
                try {
                    CharSequence label = pm.getApplicationLabel(ai);
                    if (label != null) name = label.toString();
                    icon = pm.getApplicationIcon(ai);
                } catch (Throwable ignored) {
                    // the app was uninstalled between the query and the loop
                }
                boolean hasPatch = findPatchedApk(pkg) != null;
                boolean vInstalled = false;
                try { vInstalled = BlackBoxCore.get().isInstalled(pkg, 0); } catch (Throwable ignored) {}
                loaded.add(new AppRow(name, pkg, icon, true, vInstalled, hasPatch, true, kind));
            }

            // packages that have a dump folder but are not installed -> Install
            for (File root : new File[]{DUMP_ROOT, LEGACY_ROOT}) {
                File[] dirs = root.listFiles();
                if (dirs == null) continue;
                for (File d : dirs) {
                    if (!d.isDirectory()) continue;
                    String pkg = d.getName();
                    if (pkg.equals(selfPkg) || seen.contains(pkg)) continue;
                    File patched = findPatchedApk(pkg);
                    if (patched == null) continue;
                    seen.add(pkg);
                    loaded.add(new AppRow(pkg, pkg, null, false, false, true, true));
                }
            }

            Collections.sort(loaded, (a, b) -> a.appName.compareToIgnoreCase(b.appName));

            mainHandler.post(() -> {
                progressBar.setVisibility(View.GONE);
                rows.clear();
                rows.addAll(loaded);
                tvEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                if (tvAppCount != null) {
                    tvAppCount.setText(rows.isEmpty() ? "" : rows.size() + (rows.size() == 1 ? " app" : " apps"));
                }
                if (rows.isEmpty()) {
                    tvEmpty.setText("No PairIP apps found on your phone.");
                }
                        adapter.notifyDataSetChanged();
            });
        });
    }

    /**
     * 0 = not PairIP, 1 = PairIP LicenseCheck only (no VM -> nothing to dump), 2 = PairIP VM
     * (libpairipcore.so present -> the dump hook can produce pairip_dump.json).
     */
    private int pairipKind(ApplicationInfo ai) {
        boolean hasLib = false;
        java.util.List<String> paths = new java.util.ArrayList<>();
        if (ai.sourceDir != null) paths.add(ai.sourceDir);
        if (ai.splitSourceDirs != null) {
            for (String sp : ai.splitSourceDirs) if (sp != null) paths.add(sp);
        }
        for (String path : paths) {
            try (ZipFile z = new ZipFile(path)) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.endsWith("libpairipcore.so")) {
                        hasLib = true;
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
            if (hasLib) break;
        }
        if (hasLib) return 2;
        if (PAIRIP_APP_CLASS.equals(ai.className)) return 1;
        return 0;
    }

    /** PairIP app = application class com.pairip.application.Application, or libpairipcore.so in the APK. */
    private File findPatchedApk(String pkg) {
        File best = null;
        for (File root : new File[]{DUMP_ROOT, LEGACY_ROOT}) {
            File dir = new File(root, pkg);
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName();
                if (!n.endsWith("_patched.apk") && !n.endsWith("_patched_signed.apk")) continue;
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
        }
        return best;
    }

    private File findDumpDir(String pkg) {
        for (File root : new File[]{DUMP_ROOT, LEGACY_ROOT}) {
            File dir = new File(root, pkg);
            if (new File(dir, "pairip_dump.json").exists()) return dir;
        }
        return null;
    }

    private void launchVirtual(AppRow row) {
        log("launchVirtual " + row.packageName);
        final String pkg = row.packageName;
        if (!row.installed) {
            // dump-only row: the app is not on the phone at all
            log("launchVirtual: " + pkg + " is not installed on the phone");
            new android.app.AlertDialog.Builder(this)
                    .setTitle("App not installed")
                    .setMessage(row.appName + "\n\nThis app is not installed on the phone"
                            + " (only its dump folder exists). Install it first (Pick File),"
                            + " then press Install on the row.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        if (!row.vInstalled) {
            // the app must be installed into the container before it can be launched
            log("launchVirtual: " + pkg + " is not installed in the container - Install first");
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Install first")
                    .setMessage(row.appName + "\n\nPress the Install button on this row first -"
                            + " the app has to be installed into the container before it can be"
                            + " launched for the dump.\n\n(The Install button = install this app"
                            + " into the container.)")
                    .setPositiveButton("Install now", (d, w) -> installVirtual(row))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        if (!RmApp.containerLibPresent(this)) {
            startDumpLibFlow(row);
            return;
        }
        dumpBusy = true;
        showLoading("Dumping " + row.appName, "Launching in container...");
        bg(() -> {
            try {
                mainHandler.post(() -> updateLoading(10, "Stopping old process..."));
                BlackBoxCore.get().stopPackage(pkg, 0);
                mainHandler.post(() -> updateLoading(25, "Launching in container..."));
                PairipJniDump.mark();
                boolean ok = BlackBoxCore.get().launchApk(pkg, 0);
                if (!ok) {
                    mainHandler.post(() -> {
                        dumpBusy = false;
                        hideLoading();
                        Toast.makeText(this, "Launch failed: " + pkg
                                + " - the container could not start the app (see Log)", Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                mainHandler.post(() -> updateLoading(40, "Capturing PairIP dump..."));
                if (!RmApp.isArm64(this)) {
                    // 32-bit: no native dump hook - the Java side dump (JavaDump) writes the JSON
                    // right after the virtual Application is created
                    try {
                        // cache the junk class list here (the scan can fail inside the virtual
                        // process where BlackBox hooks the PackageManager)
                        java.util.TreeSet<String> jn = JunkClasses.junkNames(this, pkg);
                        if (!jn.isEmpty()) {
                            File jd = new File(new File(DUMP_ROOT, pkg), "junk_classes.txt");
                            jd.getParentFile().mkdirs();
                            StringBuilder sb = new StringBuilder();
                            for (String n : jn) sb.append(n).append('\n');
                            java.nio.file.Files.write(jd.toPath(), sb.toString().getBytes("UTF-8"));
                            log("cached " + jn.size() + " junk class names for " + pkg);
                        }
                    } catch (Throwable t) {
                        log("junk cache failed: " + t);
                    }
                    try {
                        Thread.sleep(12000);
                    } catch (InterruptedException ignored) {
                    }
                    try {
                        BlackBoxCore.get().stopPackage(pkg, 0);
                    } catch (Throwable ignored) {
                    }
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ignored) {
                    }
                    int entries = Math.max(dumpEntries(pkg), PairipJniDump.collect(this, pkg));
                    if (entries == 0) {
                        // the VM may init a bit later - give it a second window
                        try {
                            PairipJniDump.mark();
                            BlackBoxCore.get().launchApk(pkg, 0);
                            Thread.sleep(10000);
                            BlackBoxCore.get().stopPackage(pkg, 0);
                            Thread.sleep(2000);
                        } catch (Throwable ignored) {
                        }
                        entries = Math.max(dumpEntries(pkg), PairipJniDump.collect(this, pkg));
                    }
                    final int entries2 = entries;
                    final boolean rootedNow = RootCheck.isRootedBlocking();
                    log("32-bit java dump: entries=" + entries2);
                    mainHandler.post(() -> {
                        dumpBusy = false;
                        hideLoading();
                        if (entries2 > 0) {
                            Toast.makeText(this, "Dump ready · entries " + entries2
                                    + " - patch pannalaam", Toast.LENGTH_LONG).show();
                        } else if (rootedNow && findRow(pkg) != null) {
                            // rooted 32-bit phone: no popup, use the Dump lib path directly
                            log("32-bit: container dump empty - rooted, switching to Dump lib");
                            startDumpLibFlow(findRow(pkg));
                        } else {
                            show32BitDumpHelp(pkg);
                        }
                    });
                    return;
                }
                autoDumpQueue(pkg);
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    dumpBusy = false;
                    hideLoading();
                    Toast.makeText(this, "Launch failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /**
     * 32-bit phones have no PairIP dump hook (it is native, arm64 only). The JSON of the same app
     * version is identical on both ABIs, so a dump taken on a 64-bit phone can be used to patch
     * the 32-bit APK.
     */
    private void show32BitDumpHelp(final String pkg) {
        log("32-bit: no dump hook - JSON from a 64-bit dump is needed for " + pkg);
        new android.app.AlertDialog.Builder(this)
                .setTitle("32-bit phone")
                .setMessage("The PairIP dump hook is in the 64-bit native lib only, so the dump"
                        + " cannot run on a 32-bit phone.\n\nDump the same app on a 64-bit phone,"
                        + " then copy its pairip_dump.json to:\n/storage/emulated/0/sivalabs/pairip/"
                        + pkg + "/pairip_dump.json\n\nThe patch itself works on 32-bit"
                        + " (Dumps → Patch APK).")
                .setPositiveButton("Open Dumps", (d, w) ->
                        startActivity(new Intent(MainActivity.this, ReportsActivity.class)))
                .setNegativeButton("OK", null)
                .show();
    }

    /** the dump JSON of a package - sivalabs/pairip first, then the dumper's legacy /Pairip. */
    private File dumpJsonFile(String pkg) {
        File f = new File(new File(DUMP_ROOT, pkg), "pairip_dump.json");
        if (f.exists()) return f;
        File legacyDir = new File(LEGACY_ROOT, pkg);
        File legacy = new File(legacyDir, "pairip_dump.json");
        if (!legacy.exists()) return null;
        // the dumper writes to /storage/emulated/0/Pairip/<pkg> - copy it to our folder
        try {
            File dir = new File(DUMP_ROOT, pkg);
            dir.mkdirs();
            File[] children = legacyDir.listFiles();
            if (children != null) {
                for (File c : children) {
                    if (c.isDirectory()) continue;
                    File t = new File(dir, c.getName());
                    if (t.exists() && t.lastModified() >= c.lastModified()) continue;
                    java.io.FileInputStream in = new java.io.FileInputStream(c);
                    java.io.FileOutputStream out = new java.io.FileOutputStream(t);
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    } finally {
                        try { in.close(); } catch (Exception ignored) {}
                        try { out.close(); } catch (Exception ignored) {}
                    }
                }
            }
            log("copied legacy dump " + pkg + " -> " + dir);
            if (f.exists()) return f;
        } catch (Throwable ignored) {
        }
        return legacy;
    }

    /** root checker: shows "Root: rooted / not rooted" under the title. */
    private void refreshRootStatus() {
        bg(() -> {
            final boolean rooted = RootCheck.isRootedBlocking();
            AppLog.log(MainActivity.this, "root check: " + (rooted ? "rooted" : "not rooted"));
            mainHandler.post(() -> {
                TextView tv = findViewById(R.id.tvRootStatus);
                if (tv == null) return;
                tv.setText(rooted ? "Root: rooted" : "Root: not rooted");
                tv.setTextColor(Theme.color(MainActivity.this,
                        rooted ? R.attr.cGreen : R.attr.cRed));
            });
        });
    }

    /**
     * A reinstall wipes our private prefs -> no "install_seen" key. Then offer to clean the old
     * /storage/emulated/0/sivalabs folder (dumps + patched APKs from the previous install).
     */
    private void checkFreshInstallCleanup() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("rmpairip_fix", MODE_PRIVATE);
            if (sp.getBoolean("install_seen", false)) return;
            // the old folders are invisible until the storage permission is granted - do not
            // mark the install as seen yet, the check is retried from onResume / the permission
            // callback once the access is there
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                if (!android.os.Environment.isExternalStorageManager()) return;
            } else if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            sp.edit().putBoolean("install_seen", true).apply();
            final File root = new File(android.os.Environment.getExternalStorageDirectory(), "sivalabs");
            final File mt2 = new File(android.os.Environment.getExternalStorageDirectory(), "MT2/dictionary");
            final File legacy = new File(android.os.Environment.getExternalStorageDirectory(), "Pairip");
            // countFiles walks whole folders - keep it off the UI thread
            bg(() -> {
                try {
                    // clear the old log right before counting (the app's own log file is not
                    // "old data" - it must not make the count non-zero on a clean install)
                    try {
                        AppLog.clear(this);
                    } catch (Throwable ignored) {
                    }
                    clearCacheDirs();
                    final int n = countFiles(root, true) + countFiles(mt2) + countFiles(legacy);
                    log("fresh install: old files = " + n + " (sivalabs, MT2/dictionary, Pairip)");
                    if (n == 0) return;
                    mainHandler.post(() -> new android.app.AlertDialog.Builder(this)
                            .setTitle("Old data found")
                            .setMessage(root.getAbsolutePath() + "\n\n" + n + " old file(s) from a"
                                    + " previous install (dumps + patched APKs, also"
                                    + " MT2/dictionary and Pairip).\n\nDelete them?")
                            .setPositiveButton("Delete", (d, w) -> bg(() -> {
                                deleteTree(root);
                                deleteTree(mt2);
                                deleteTree(legacy);
                                ensureDumpRoot(); // the log folder must exist again
                                log("fresh install cleanup: deleted sivalabs, MT2/dictionary, Pairip");
                                mainHandler.post(() -> {
                                    Toast.makeText(this, "Old files cleaned", Toast.LENGTH_SHORT).show();
                                    // the list still shows the rows built from the deleted folders -
                                    // refresh it now (no need to close and reopen the app)
                                    loadPairipApps();
                                });
                            }))
                            .setNegativeButton("Keep", null)
                            .show());
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** our own temp files (picked bundles, inject parts, vmstub, ...) - safe to drop. */
    private void clearCacheDirs() {
        try {
            File[] c = getCacheDir().listFiles();
            if (c != null) for (File f : c) deleteTree(f);
        } catch (Throwable ignored) {
        }
    }


    private static int countFiles(File f) {
        return countFiles(f, false);
    }

    /** @param skipOwnLog ignore rmpairip.log (the app writes it itself, it is not old data). */
    private static int countFiles(File f, boolean skipOwnLog) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return (skipOwnLog && "rmpairip.log".equals(f.getName())) ? 0 : 1;
        int n = 0;
        File[] c = f.listFiles();
        if (c != null) for (File x : c) n += countFiles(x, skipOwnLog);
        return n;
    }

    /**
     * The virtual app's native crash kills this process mid-dump. The pending package is kept in
     * prefs, so the queue continues after the restart (max 3 restarts per package).
     */
    private void resumePendingDump() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences(RESUME_PREFS, MODE_PRIVATE);
            final String pkg = sp.getString("pkg", null);
            if (pkg == null) return;
            if (sp.getInt("tries", 0) >= 3) {
                sp.edit().remove("pkg").putInt("tries", 0).apply();
                return;
            }
            mainHandler.postDelayed(() -> {
                dumpBusy = true;
                showLoading("Dumping", "Resuming after restart...");
                bg(() -> {
                    // count the try only when the runnable actually starts: a recreated activity
                    // shuts the executor down and would otherwise burn a try for nothing
                    android.content.SharedPreferences sp2 =
                            getSharedPreferences(RESUME_PREFS, MODE_PRIVATE);
                    int t = sp2.getInt("tries", 0) + 1;
                    sp2.edit().putInt("tries", t).apply();
                    log("resume dump after restart: " + pkg + " (try " + t + ")");
                    final int entries = dumpEntries(pkg);
                    if (entries > 0) {
                        getSharedPreferences(RESUME_PREFS, MODE_PRIVATE).edit()
                                .remove("pkg").putInt("tries", 0).apply();
                        mainHandler.post(() -> {
                            hideLoading();
                            Toast.makeText(this, "Dump ready · entries " + entries,
                                    Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                    autoDumpQueue(pkg, true);
                });
            }, 1500);
        } catch (Throwable ignored) {
        }
    }

    /** entries in the pairip_dump.json of a package (0 = no file yet). */
    private int dumpEntries(String pkg) {
        try {
            File f = dumpJsonFile(pkg);
            if (f == null || !f.exists()) return 0;
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            int c = 0, i = 0;
            while ((i = s.indexOf("\"type\"", i)) >= 0) {
                c++;
                i += 6;
            }
            return c;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Auto dump queue: the container app usually dies early (PairIP anti-tamper), so relaunch it
     * in rounds - each round adds the classes it reached to the dump. Runs on the executor.
     */
    private static final String RESUME_PREFS = "dumpresume";

    private void autoDumpQueue(String pkg) {
        autoDumpQueue(pkg, false);
    }

    private void autoDumpQueue(String pkg, boolean resuming) {
        if (!RmApp.containerLibPresent(this)) {
            log("auto dump skipped: no libPairipDumper.so for ABI " + RmApp.appAbi(this));
            getSharedPreferences(RESUME_PREFS, MODE_PRIVATE).edit().remove("pkg").apply();
            return;
        }
        // a user-started dump resets the restart counter; a resume must NOT reset it, or the
        // "max 3 restarts" guard can never trigger and the app re-dumps forever
        if (resuming) {
            getSharedPreferences(RESUME_PREFS, MODE_PRIVATE).edit()
                    .putString("pkg", pkg).apply();
        } else {
            getSharedPreferences(RESUME_PREFS, MODE_PRIVATE).edit()
                    .putString("pkg", pkg).putInt("tries", 0).apply();
        }
        final int rounds = 5;
        int last = -1;
        // keep the full-screen loading screen up for the whole dump (the activity may have been
        // recreated by a container crash, which hides it)
        dumpBusy = true;
        mainHandler.post(() -> showLoading("Dumping " + pkg,
                "Waiting for the PairIP VM · round 1/" + rounds));
        for (int round = 1; round <= rounds; round++) {
            try {
                Thread.sleep(15000);
            } catch (InterruptedException ignored) {
            }
            // stop the container process first so the dumper flushes pairip_dump.json
            try {
                BlackBoxCore.get().stopPackage(pkg, 0);
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException ignored) {
            }
            int entries = Math.max(dumpEntries(pkg), PairipJniDump.collect(this, pkg));
            log("auto dump round " + round + "/" + rounds + ": entries=" + entries);
            final int r = round, e = entries;
            mainHandler.post(() -> {
                String msg = "Round " + r + "/" + rounds + " · entries " + e;
                showLoading("Dumping " + pkg, msg);
                updateLoading(40 + r * 10, msg);
            });
            if (entries > last) last = entries;
            else if (round >= 2) break; // no growth -> the app dies at the same point
            try {
                PairipJniDump.mark();
                BlackBoxCore.get().launchApk(pkg, 0);
            } catch (Throwable ignored) {
            }
        }
        final int total = dumpEntries(pkg);
        getSharedPreferences(RESUME_PREFS, MODE_PRIVATE).edit().remove("pkg").apply();
        log("auto dump finished: entries=" + total);
        final boolean rooted = RootCheck.isRootedBlocking();
        mainHandler.post(() -> {
            updateLoading(100, "Dump finished · entries " + total);
            dumpBusy = false;
            hideLoading();
            String msg = "Auto dump finished · entries " + total;
            if (total == 0 && RmApp.isArm32(this)) {
                msg = "32-bit phone: the PairIP dump hook lives only in the 64-bit native lib"
                        + " (libPairipDumper.so is arm64-only) - dump needs a 64-bit device.";
                log("32-bit dump unsupported: no dump hook in the armeabi-v7a native lib");
            } else if (total == 0) {
                // the container run died before the PairIP VM initialised
                if (rooted) {
                    // root is there - no "root needed" popup: switch to the Dump lib path
                    getSharedPreferences("rootneed", MODE_PRIVATE).edit()
                            .putBoolean(pkg, false).apply();
                    log("container dump failed for " + pkg + " - rooted, switching to Dump lib");
                    final AppRow row = findRow(pkg);
                    if (row != null) {
                        Toast.makeText(this, "Container dump failed - using Dump lib instead",
                                Toast.LENGTH_SHORT).show();
                        startDumpLibFlow(row);
                        return;
                    }
                    msg = "Container dump failed - root is available, use Dump lib";
                } else {
                    getSharedPreferences("rootneed", MODE_PRIVATE).edit()
                            .putBoolean(pkg, true).apply();
                    msg = "Dump failed (entries 0): this app's PairIP anti-tamper kills the container."
                            + " Root phone needed - container dump cannot do it.";
                    log("dump failed for " + pkg + ": root phone needed (container anti-tamper)");
                }
            } else {
                getSharedPreferences("rootneed", MODE_PRIVATE).edit()
                        .putBoolean(pkg, false).apply();
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            if (total == 0 && RmApp.isArm64(this) && !rooted) {
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Root phone needed")
                        .setMessage(pkg + "\n\nThe app's PairIP anti-tamper kills the container"
                                + " before its VM starts, so no dump can be captured here.\n\n"
                                + "A rooted phone is needed for this app. The row is marked"
                                + " \"root phone needed\".")
                        .setPositiveButton("OK", null)
                        .show();
            }
        });
    }

    /**
     * x86_64 / x86: the container's native lib (libPairipDumper.so) has no build for this ABI,
     * so the container process dies at NativeCore.<clinit> (UnsatisfiedLinkError). The dump on
     * these ABIs goes through Dump lib inject (pairipjni has an x86_64 build).
     */
    private AppRow findRow(String pkg) {
        try {
            for (AppRow r : rows) if (r.packageName.equals(pkg)) return r;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void startDumpLibFlow(final AppRow row) {
        log("container unsupported on ABI " + RmApp.appAbi(this) + " - dump lib inject path");
        getSharedPreferences("rootneed", MODE_PRIVATE).edit()
                .putBoolean(row.packageName, false).apply();
        // the target app is installed on the phone: use its own base + splits, no picker
        java.util.List<File> installed = installedApks(row.packageName);
        if (!installed.isEmpty()) {
            log("dumplib: using installed apks " + installed.size());
            runDumpLibInjectApks(row, installed);
            return;
        }
        pendingDumpLibRow = row;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_DUMPLIB);
        } catch (Throwable t) {
            Toast.makeText(this, "Picker failed: " + t, Toast.LENGTH_LONG).show();
        }
    }

    /** the installed app's base.apk + split APKs (sourceDir / splitSourceDirs). */
    private java.util.List<File> installedApks(String pkg) {
        java.util.List<File> out = new java.util.ArrayList<>();
        try {
            android.content.pm.ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.sourceDir != null) out.add(new File(ai.sourceDir));
            if (ai.splitSourceDirs != null) {
                for (String s : ai.splitSourceDirs) if (s != null) out.add(new File(s));
            }
        } catch (Throwable t) {
            log("installed apks lookup failed: " + t);
        }
        return out;
    }

    /** creates sivalabs/pairip/<pkg> or shows the storage-permission toast. */
    private boolean ensureOutDir(final File outDir) {
        if (outDir.isDirectory() || outDir.mkdirs()) return true;
        log("dumplib inject: cannot create " + outDir);
        mainHandler.post(() -> {
            hideLoading();
            Toast.makeText(this, "Cannot create " + outDir
                    + " - grant storage permission (All files access / Storage)",
                    Toast.LENGTH_LONG).show();
        });
        return false;
    }

    /** x86_64: inject from the installed app's own apks (no .apks picker). */
    private void runDumpLibInjectApks(final AppRow row, final java.util.List<File> apks) {
        final String pkg = row.packageName;
        showLoading("Dump lib inject", "Reading the installed app...");
        bg(() -> {
            try {
                File outDir = new File(DUMP_ROOT, pkg);
                if (!ensureOutDir(outDir)) return;
                mainHandler.post(() -> updateLoading(20,
                        "Injecting the " + RmApp.appAbi(this) + " dump lib..."));
                final DumpLibBundle.Parts parts =
                        DumpLibBundle.buildFromApks(this, apks, outDir, pkg);
                finishDumpLibInject(row, parts);
            } catch (Throwable t) {
                log("dumplib inject failed: " + t);
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Dump lib inject failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void runDumpLibInject(final Uri uri) {
        final AppRow row = pendingDumpLibRow;
        pendingDumpLibRow = null;
        if (row == null) return;
        final String pkg = row.packageName;
        showLoading("Dump lib inject", "Reading the bundle...");
        bg(() -> {
            try {
                File cached = copyToCache(uri);
                File outDir = new File(DUMP_ROOT, pkg);
                if (!ensureOutDir(outDir)) return;
                mainHandler.post(() -> updateLoading(20,
                        "Injecting the " + RmApp.appAbi(this) + " dump lib..."));
                final DumpLibBundle.Parts parts = DumpLibBundle.build(this, cached, outDir, pkg);
                finishDumpLibInject(row, parts);
            } catch (Throwable t) {
                log("dumplib inject failed: " + t);
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Dump lib inject failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /** runs on the executor thread: sign check -> root install -> launch -> collect the dump. */
    private void finishDumpLibInject(final AppRow row, final DumpLibBundle.Parts parts) {
        final String pkg = row.packageName;
        if (parts == null) {
            mainHandler.post(() -> {
                hideLoading();
                Toast.makeText(this, (DumpLibInject.lastError != null
                        ? "Inject failed: " + DumpLibInject.lastError
                        : "Inject failed - com.pairip.application.Application"
                        + " not found in the base apk"), Toast.LENGTH_LONG).show();
            });
            return;
        }
        log("dumplib inject: " + parts.base + " (" + parts.all.size() + " apk(s))");
        if (!RootCheck.isRootedBlocking()) {
            getSharedPreferences("rootneed", MODE_PRIVATE).edit()
                    .putBoolean(pkg, true).apply();
            mainHandler.post(() -> {
                hideLoading();
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Root device needed")
                        .setMessage(parts.base.getAbsolutePath()
                                + "\n\nThis phone is not rooted, so the injected APK cannot be"
                                + " installed and launched automatically.\n\nUse a rooted device,"
                                + " or install it manually with the signature check disabled,"
                                + " open the app, then tap the row again. The row is marked"
                                + " \"root needed\".")
                        .setPositiveButton("OK", null)
                        .show();
                loadPairipApps();
            });
            return;
        }
        mainHandler.post(() -> updateLoading(50, "Installing " + row.appName + " as root..."));
        log("root uninstall: " + RootShell.uninstall(pkg));
        java.util.List<String> paths = new java.util.ArrayList<>();
        for (File f : parts.all) paths.add(f.getAbsolutePath());
        String ins = RootShell.installMultiple(paths);
        log("root install: " + ins);
        if (!ins.contains("Success")) {
            // never leave the app uninstalled: put the untouched original back
            java.util.List<String> orig = new java.util.ArrayList<>();
            for (File f : parts.originals) orig.add(f.getAbsolutePath());
            String back = RootShell.installMultiple(orig);
            log("install failed, original restored: " + back);
            mainHandler.post(() -> {
                hideLoading();
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Install failed")
                        .setMessage(ins + "\n\nOriginal app restored: " + back)
                        .setPositiveButton("OK", null)
                        .show();
            });
            return;
        }
        // let the target app write the dump to /sdcard/MT2/dictionary (Android 9 needs the grant)
        RootShell.sh("pm grant " + pkg + " android.permission.WRITE_EXTERNAL_STORAGE");
        RootShell.sh("pm grant " + pkg + " android.permission.READ_EXTERNAL_STORAGE");
        RootShell.sh("mkdir -p /sdcard/MT2/dictionary && chmod 777 /sdcard/MT2 /sdcard/MT2/dictionary");
        log("dump dir: " + RootShell.sh("ls -ld /sdcard/MT2/dictionary").trim());
        mainHandler.post(() -> updateLoading(70, "Running " + row.appName + "..."));
        PairipJniDump.mark();
        RootShell.launch(pkg);
        try {
            Thread.sleep(3000);
        } catch (InterruptedException ignored) {
        }
        log("launched " + pkg + " pid=" + RootShell.sh("pidof " + pkg).trim());
        try {
            Thread.sleep(17000);
        } catch (InterruptedException ignored) {
        }
        log("after 20s pid=" + RootShell.sh("pidof " + pkg).trim());
        String lc = RootShell.sh("logcat -d -t 400 2>/dev/null | grep -iE 'webvideo|pairip|AndroidRuntime|FATAL' | tail -25");
        log("logcat: " + lc);
        RootShell.forceStop(pkg);
        try {
            Thread.sleep(2000);
        } catch (InterruptedException ignored) {
        }
        mainHandler.post(() -> updateLoading(90, "Collecting the dump..."));
        int entries = PairipJniDump.collect(this, pkg);
        log("dumplib inject dump: entries=" + entries);
        mainHandler.post(() -> {
            hideLoading();
            Toast.makeText(this, entries > 0
                    ? "Dump ready · entries " + entries + " - now Patch APK"
                    : "No dump collected - check Log", Toast.LENGTH_LONG).show();
            loadPairipApps();
        });
    }

    private void uninstallVirtual(AppRow row) {
        bg(() -> {
            try {
                BlackBoxCore.get().uninstallPackageAsUser(row.packageName, 0);
                mainHandler.post(() -> {
                    Toast.makeText(this, "Removed " + row.appName, Toast.LENGTH_SHORT).show();
                    loadPairipApps();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Remove failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void installVirtual(AppRow row) {
        log("installVirtual " + row.packageName);
        bg(() -> {
            try {
                InstallResult r = BlackBoxCore.get().installPackageAsUser(row.packageName, 0);
                mainHandler.post(() -> {
                    Toast.makeText(this, r.success ? "Installed " + row.appName : "Install failed: " + r.msg, Toast.LENGTH_LONG).show();
                    loadPairipApps();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Install failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private final class AppAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder vh;
            if (convertView == null) {
                convertView = LayoutInflater.from(MainActivity.this)
                        .inflate(R.layout.item_app_card, parent, false);
                vh = new ViewHolder(convertView);
                convertView.setTag(vh);
            } else {
                vh = (ViewHolder) convertView.getTag();
            }

            AppRow row = rows.get(position);
            vh.tvAppName.setText(row.appName);
            boolean rootNeeded = getSharedPreferences("rootneed", MODE_PRIVATE)
                    .getBoolean(row.packageName, false);
            // the container needs the app installed first - say so on the row
            String installHint = (row.installed && !row.vInstalled) ? " · install first" : "";
            vh.tvPackageName.setText(row.kind == 2
                    ? row.packageName + "\nPairIP VM" + installHint
                        + (rootNeeded ? " · root phone needed" : "")
                    : row.kind == 1 ? row.packageName + "\nLicenseCheck only" + installHint
                    : row.packageName + installHint);
            vh.imgAppIcon.setImageDrawable(row.icon); // null clears a recycled row's icon

            if (!row.installed) {
                // dump-only row: the app is not on the phone, so installPackageAsUser(pkg)
                // can never work - install the patched apk instead (or hide the action)
                final File patched = findPatchedApk(row.packageName);
                if (patched != null) {
                    vh.tvAction.setVisibility(View.VISIBLE);
                    vh.tvAction.setText(R.string.install);
                    vh.tvAction.setTextColor(Theme.color(MainActivity.this, R.attr.cGreen));
                    vh.tvAction.setOnClickListener(v -> installOnPhone(Uri.fromFile(patched)));
                } else {
                    vh.tvAction.setVisibility(View.GONE);
                }
            } else if (row.vInstalled) {
                vh.tvAction.setVisibility(View.VISIBLE);
                vh.tvAction.setText(R.string.remove);
                vh.tvAction.setTextColor(Theme.color(MainActivity.this, R.attr.cRed));
                vh.tvAction.setOnClickListener(v -> uninstallVirtual(row));
            } else {
                vh.tvAction.setVisibility(View.VISIBLE);
                vh.tvAction.setText(R.string.install);
                vh.tvAction.setTextColor(Theme.color(MainActivity.this, R.attr.cGreen));
                vh.tvAction.setOnClickListener(v -> installVirtual(row));
            }
            return convertView;
        }
    }

    private static final class ViewHolder {
        final ImageView imgAppIcon;
        final TextView tvAppName;
        final TextView tvPackageName;
        final TextView tvAction;

        ViewHolder(View v) {
            imgAppIcon = v.findViewById(R.id.imgAppIcon);
            tvAppName = v.findViewById(R.id.tvAppName);
            tvPackageName = v.findViewById(R.id.tvPackageName);
            tvAction = v.findViewById(R.id.tvAction);
        }
    }
}
