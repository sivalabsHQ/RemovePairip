package com.sivalabs.rmpairip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.pairip.dumper.PairipPatcher;

/** Pairip Dumps screen: lists /storage/emulated/0/Pairip/<pkg>/pairip_dump.json with Edit JSON Path + Patch. */
public class ReportsActivity extends Activity {

    static final File DUMP_ROOT = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
    static final File LEGACY_ROOT = new File(Environment.getExternalStorageDirectory(), "Pairip");
    private static final int REQ_DONOR = 3001;
    private static final int REQ_APKS = 3002;
    private static final int REQ_INJECT = 3003;
    private DumpItem pendingInjectItem;
    private DumpItem pendingApksItem;
    private View loadingOverlay;
    private TextView loadingTitleView;
    private TextView loadingMsgView;
    private TextView loadingPercentView;
    private ProgressBar loadingBar;

    static final class DumpItem {
        final String packageName;
        String appName;
        String jsonPath;

        DumpItem(String packageName, String appName, String jsonPath) {
            this.packageName = packageName;
            this.appName = appName;
            this.jsonPath = jsonPath;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    /** runs on the executor; ignored when the activity is already destroyed (executor shut down). */
    private void bg(Runnable r) {
        try {
            executor.execute(r);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<DumpItem> items = new ArrayList<>();

    private View emptyContainer;
    private DumpsAdapter adapter;
    private DumpItem pendingPatch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reports);

        loadingOverlay = findViewById(R.id.loadingOverlay);
        loadingTitleView = findViewById(R.id.tvLoadTitle);
        loadingMsgView = findViewById(R.id.tvLoadMsg);
        loadingPercentView = findViewById(R.id.tvLoadPercent);
        loadingBar = findViewById(R.id.loadingBar);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        emptyContainer = findViewById(R.id.emptyContainer);

        ListView listReports = findViewById(R.id.listReports);
        adapter = new DumpsAdapter();
        listReports.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadDumps();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("dumps", MODE_PRIVATE);
    }

    private void loadDumps() {
        bg(() -> {
            migrateLegacy();
            List<DumpItem> loaded = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (File root : new File[]{DUMP_ROOT, LEGACY_ROOT}) {
                File[] dirs = root.listFiles();
                if (dirs == null) continue;
                for (File d : dirs) {
                    if (!d.isDirectory()) continue;
                    String pkg = d.getName();
                    if (!seen.add(pkg)) continue;
                    File json = new File(d, "pairip_dump.json");
                    if (!json.exists()) continue;
                    // hidden row comes back when a newer dump is written
                    long hiddenAt = 0;
                    try {
                        hiddenAt = prefs().getLong("hidden_" + pkg, 0L);
                    } catch (Throwable ignored) {
                    }
                    if (hiddenAt > 0 && json.lastModified() <= hiddenAt) continue;
                    String prefPath = prefs().getString("json_" + pkg, null);
                    String path = (prefPath != null && new File(prefPath).exists())
                            ? prefPath : json.getAbsolutePath();
                    String name = pkg;
                    try {
                        CharSequence label = getPackageManager().getApplicationLabel(
                                getPackageManager().getApplicationInfo(pkg, 0));
                        if (label != null) name = label.toString();
                    } catch (Exception ignored) {
                    }
                    loaded.add(new DumpItem(pkg, name, path));
                }
            }
            mainHandler.post(() -> {
                items.clear();
                items.addAll(loaded);
                emptyContainer.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                adapter.notifyDataSetChanged();
            });
        });
    }

    /** Dumper code writes to /storage/emulated/0/Pairip/<pkg>/ - move those dumps to sivalabs/pairip/<pkg>/. */
    private void migrateLegacy() {
        File[] dirs = LEGACY_ROOT.listFiles();
        if (dirs == null) return;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File json = new File(d, "pairip_dump.json");
            if (!json.exists()) continue;
            File target = new File(DUMP_ROOT, d.getName());
            if (target.exists()) continue;
            if (!DUMP_ROOT.exists()) DUMP_ROOT.mkdirs();
            if (copyDir(d, target)) {
                // keep the old folder too - nothing is deleted
                AppLog.log(this, "migrated legacy dump " + d.getName() + " (copy)");
            }
        }
    }

    private static boolean copyDir(File src, File dst) {
        try {
            if (!dst.exists() && !dst.mkdirs()) return false;
            File[] children = src.listFiles();
            if (children == null) return false;
            for (File c : children) {
                File t = new File(dst, c.getName());
                if (c.isDirectory()) {
                    if (!copyDir(c, t)) return false;
                } else {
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
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Only hides the entry from this list - the pairip_dump.json and the patched APK on disk are
     * never deleted.
     */
    private void confirmDelete(DumpItem item) {
        new AlertDialog.Builder(this)
                .setTitle("Remove from list?")
                .setMessage(item.packageName + "\n" + item.jsonPath
                        + "\n\nThe JSON and the patched APK stay on disk.")
                .setPositiveButton("Remove", (d, w) -> {
                    prefs().edit().putLong("hidden_" + item.packageName, System.currentTimeMillis()).apply();
                    Toast.makeText(this, "Removed from list (files kept)", Toast.LENGTH_SHORT).show();
                    loadDumps();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        return f.delete();
    }

    private void editJsonPath(DumpItem item) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(item.jsonPath);
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.edit_json_path))
                .setView(et)
                .setPositiveButton("Save", (d, w) -> {
                    item.jsonPath = et.getText().toString().trim();
                    prefs().edit().putString("json_" + item.packageName, item.jsonPath).apply();
                    adapter.notifyDataSetChanged();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showLoading(String title, String msg) {
        AppLog.log(this, "loading: " + title + " - " + msg);
        mainHandler.post(() -> {
            if (loadingOverlay == null) return;
            if (loadingTitleView != null) loadingTitleView.setText(title);
            if (loadingMsgView != null) loadingMsgView.setText(msg);
            if (loadingBar != null) loadingBar.setProgress(0);
            if (loadingPercentView != null) loadingPercentView.setText("0%");
            loadingOverlay.setVisibility(View.VISIBLE);
        });
    }

    private void updateLoading(int percent, String msg) {
        mainHandler.post(() -> {
            if (loadingOverlay == null || loadingOverlay.getVisibility() != View.VISIBLE) return;
            if (loadingMsgView != null) loadingMsgView.setText(msg);
            if (loadingBar != null) loadingBar.setProgress(percent);
            if (loadingPercentView != null) loadingPercentView.setText(percent + "%");
        });
    }

    private void hideLoading() {
        mainHandler.post(() -> {
            if (loadingOverlay != null) loadingOverlay.setVisibility(View.GONE);
        });
    }

    private void showResultDialog(final File file) {
        bg(() -> {
            int left = DexScan.countVmRunnerInvokes(file.getAbsolutePath());
            AppLog.log(this, "patch result " + file.getName() + " vmrunnerLeft=" + left);
            File signed = null;
            try {
                File out = new File(file.getParentFile(),
                        file.getName().replace(".apk", "") + "_signed.apk");
                signed = ApkSignerUtil.sign(ReportsActivity.this, file, out);
            } catch (Throwable ignored) {
            }
            final File s = signed;
            mainHandler.post(() -> showResultDialogUi(s != null ? s : file, left, s != null));
        });
    }

    private void showResultDialogUi(final File file, final int vmRunnerLeft) {
        showResultDialogUi(file, vmRunnerLeft, false);
    }

    private void showResultDialogUi(final File file, final int vmRunnerLeft, final boolean signed) {
        mainHandler.post(() -> {
            View v = LayoutInflater.from(this).inflate(R.layout.dialog_result, null);
            TextView tvPath = v.findViewById(R.id.tvResultPath);
            tvPath.setText(file.getAbsolutePath());
            TextView tvNote = v.findViewById(R.id.tvResultNote);
            if (tvNote != null) {
                final boolean rooted = RootCheck.isRooted();
                tvNote.setText((signed
                        ? (rooted
                        ? "Signed (v2/v3) - tap Install (root) to install it now"
                        : "Signed (v2/v3) - unroot phone: uninstall the original app first, then"
                        + " install this APK from the folder (tap Open Location)")
                        : "Unsigned APK - sign it before installing (e.g. apksigner / MT Manager)")
                        + "\nTap Open Location to open the folder in the file manager"
                        + (vmRunnerLeft > 0
                        ? "\n\nPairIP: " + vmRunnerLeft + " VMRunner call(s) left un-restored"
                        + " - the dump JSON was incomplete, the app may not open."
                        + "\nRun the auto dump (row tap) again, then patch again."
                        : "\n\nPairIP: no VMRunner calls left - patch complete"));
            }
            TextView btnOpen = v.findViewById(R.id.btnResultOpen);
            TextView btnClose = v.findViewById(R.id.btnResultClose);
            AlertDialog dlg = new AlertDialog.Builder(this).setView(v).create();
            btnClose.setOnClickListener(x -> dlg.dismiss());
            btnOpen.setOnClickListener(x -> {
                dlg.dismiss();
                if (signed && RootCheck.isRooted()) {
                    Toast.makeText(this, "Installing...", Toast.LENGTH_SHORT).show();
                    bg(() -> {
                        final String r = RootShell.install(file.getAbsolutePath());
                        AppLog.log(this, "root install " + file.getName() + ": " + r);
                        mainHandler.post(() -> Toast.makeText(this,
                                r.contains("Success") ? "Installed" : ("Install: " + r),
                                Toast.LENGTH_LONG).show());
                    });
                } else {
                    openLocation(file);
                }
            });
            try {
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
                }
            } catch (Throwable ignored) {
            }
            dlg.show();
        });
    }

    /** Root flow: install the injected APK, launch the app, wait, then collect the JSON. */
    private void autoInstallAndDump(final DumpItem item, final DumpLibBundle.Parts parts) {
        showLoading("Dump lib", "Installing the injected APK...");
        bg(() -> {
            try {
                String out = RootShell.uninstall(item.packageName);
                AppLog.log(this, "root uninstall: " + out);
                mainHandler.post(() -> updateLoading(30, "Installing..."));
                java.util.List<String> paths = new java.util.ArrayList<>();
                for (File f : parts.all) paths.add(f.getAbsolutePath());
                String ins = RootShell.installMultiple(paths);
                AppLog.log(this, "root install: " + ins);
                if (!ins.contains("Success")) {
                    java.util.List<String> orig = new java.util.ArrayList<>();
                    for (File f : parts.originals) orig.add(f.getAbsolutePath());
                    String back = RootShell.installMultiple(orig);
                    AppLog.log(this, "install failed, original restored: " + back);
                    mainHandler.post(() -> {
                        hideLoading();
                        new AlertDialog.Builder(this)
                                .setTitle("Install failed")
                                .setMessage(ins + "\n\nOriginal app restored: " + back)
                                .setPositiveButton("OK", null)
                                .show();
                    });
                    return;
                }
                mainHandler.post(() -> updateLoading(45, "Launching the app..."));
                RootShell.launch(item.packageName);
                Thread.sleep(20000);
                RootShell.forceStop(item.packageName);
                Thread.sleep(2000);
                mainHandler.post(() -> updateLoading(80, "Collecting the dump..."));
                int entries = PairipJniDump.collect(this, item.packageName);
                AppLog.log(this, "auto dump (root): entries=" + entries);
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, entries > 0
                            ? "Dump ready · entries " + entries + " - now Patch APK"
                            : "No dump collected - check Log", Toast.LENGTH_LONG).show();
                    loadDumps();
                });
            } catch (Throwable t) {
                AppLog.log(this, "auto install/dump failed: " + t);
                mainHandler.post(() -> {
                    hideLoading();
                    Toast.makeText(this, "Failed: " + t, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    /** Open the patched file's folder: system "Open with" chooser / file manager list. */
    private void openLocation(File file) {
        File parent = file.getParentFile();
        String rel = "sivalabs/pairip/" + (parent != null ? parent.getName() : "");
        FolderOpener.open(this, rel);
    }

    /** The patched APK for this package, if a patch was already done. */
    private File findPatchedFile(String pkg) {
        File[] roots = {DUMP_ROOT, LEGACY_ROOT};
        for (File root : roots) {
            File dir = new File(root, pkg);
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (f.getName().endsWith("_patched.apk")) return f;
            }
        }
        return null;
    }

    private void patch(DumpItem item) {
        AppLog.log(this, "patch " + item.packageName + " json=" + item.jsonPath);
        File outDir = new File(DUMP_ROOT, item.packageName);
        if (!outDir.exists()) outDir.mkdirs();
        final File out = new File(outDir, item.packageName + "_patched.apk");
        final File json = new File(item.jsonPath);
        if (!json.exists()) {
            Toast.makeText(this, "JSON not found: " + item.jsonPath, Toast.LENGTH_LONG).show();
            return;
        }
        showLoading("Patching " + item.appName, "Starting...");
        runPatch(item, item.packageName, null, out, json);
    }

    private void runPatch(DumpItem item, String pkg, Uri uri, File out, File json) {
        bg(() -> {
            try {
                PairipPatcher.convertApksToApk(pkg, uri, out, json, this,
                        new PairipPatcher.Callback() {
                            @Override
                            public void onProgress(int percent, String message) {
                                updateLoading(percent, message);
                            }

                            @Override
                            public void onDone(File file) {
                                // the patcher removes libpairipcore.so but some apps (SoLoader) still
                                // load it in Application.onCreate -> put the original one back
                                try {
                                    PairipLibFix.restore(ReportsActivity.this, file, pkg, uri);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    VmRunnerStub.stub(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    ManifestCleanup.clean(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    ManifestCleanup.ensureInternet(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    ManifestCleanup.fixPairipManifest(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    ManifestCleanup.removePairipResources(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    LicenseCheckStub.apply(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    ExtractedMethodRestore.restore(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                try {
                                    PairipClassCleanup.removeUnused(ReportsActivity.this, file);
                                } catch (Throwable ignored) {
                                }
                                hideLoading();
                                loadDumps();
                                showResultDialog(file);
                            }

                            @Override
                            public void onError(Exception e) {
                                hideLoading();
                                String msg = String.valueOf(e == null ? null : e.getMessage());
                                boolean needFile = msg.contains("Invalid split APK set")
                                        || msg.contains("App not found on system")
                                        || msg.contains("Failed to get ApplicationInfo");
                                if (needFile && uri == null) {
                                    mainHandler.post(() -> pickApks(item));
                                } else {
                                    mainHandler.post(() -> Toast.makeText(ReportsActivity.this,
                                            "Patch failed: " + e, Toast.LENGTH_LONG).show());
                                }
                            }
                        });
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Patch failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    /** picks the .apks and injects the PairipJNI dump lib into its base.apk. */
    private void pickInject(DumpItem item) {
        pendingInjectItem = item;
        new AlertDialog.Builder(this)
                .setTitle("Dump lib inject")
                .setMessage("Select the original .apks / .xapk. Its base.apk gets"
                        + " System.loadLibrary(\"PairipDumper\") in com.pairip.application.Application"
                        + " + lib/<abi>/libPairipDumper.so for all 4 ABIs.\n\nInstall the result"
                        + " with the signature check disabled (CorePatch / LSPosed), run the app,"
                        + " then the dump lands in MT2/dictionary and is collected here.")
                .setPositiveButton("Choose File", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_INJECT);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickApks(DumpItem item) {
        pendingApksItem = item;
        new AlertDialog.Builder(this)
                .setTitle("Select the original .apks file")
                .setMessage("App not installed / single APK - select the original .apks / .apkm / .xapk bundle to patch.")
                .setPositiveButton("Choose File", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_APKS);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_APKS && resultCode == RESULT_OK && data != null && data.getData() != null
                && pendingApksItem != null) {
            final DumpItem item = pendingApksItem;
            pendingApksItem = null;
            File outDir = new File(DUMP_ROOT, item.packageName);
            if (!outDir.exists()) outDir.mkdirs();
            File out = new File(outDir, item.packageName + "_patched.apk");
            showLoading("Patching " + item.appName, "Preparing APKS...");
            runPatch(item, null, data.getData(), out, new File(item.jsonPath));
            return;
        }
        if (requestCode == REQ_INJECT && resultCode == RESULT_OK && data != null
                && data.getData() != null && pendingInjectItem != null) {
            final DumpItem item = pendingInjectItem;
            pendingInjectItem = null;
            final Uri uri = data.getData();
            showLoading("Dump lib inject", "Reading the bundle...");
            bg(() -> {
                try {
                    File cached = new File(getCacheDir(), "inject_in.zip");
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream os = new FileOutputStream(cached)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while (in != null && (n = in.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    File outDir = new File(DUMP_ROOT, item.packageName);
                    final DumpLibBundle.Parts parts =
                            DumpLibBundle.build(ReportsActivity.this, cached, outDir, item.packageName);
                    mainHandler.post(() -> {
                        hideLoading();
                        if (parts == null) {
                            Toast.makeText(this, DumpLibInject.lastError != null
                                    ? "Inject failed: " + DumpLibInject.lastError
                                    : "Inject failed - com.pairip.application.Application"
                                    + " not found in the picked file", Toast.LENGTH_LONG).show();
                        } else {
                            final boolean root = RootCheck.isRooted();
                            if (!root) {
                                getSharedPreferences("rootneed", MODE_PRIVATE).edit()
                                        .putBoolean(item.packageName, true).apply();
                            }
                            new AlertDialog.Builder(this)
                                    .setTitle(root ? "Dump lib injected" : "Root device needed")
                                    .setMessage(parts.base.getAbsolutePath()
                                            + "\n\n" + parts.all.size() + " apk(s): injected base +"
                                            + " re-signed splits"
                                            + (root
                                            ? "\n\nTap Install & Run: the app is installed and opened,"
                                            + " the dump lands in MT2/dictionary and is collected"
                                            + " automatically."
                                            : "\n\nThis phone is not rooted, so the app cannot be"
                                            + " installed and launched automatically.\n"
                                            + "1) Install it with the signature check disabled"
                                            + " (CorePatch / LSPosed)\n2) Open the app and let it run"
                                            + " (the dump is written to MT2/dictionary)\n3) Come back,"
                                            + " tap the row - the JSON is collected automatically."))
                                    .setPositiveButton(root ? "Install & Run" : "Open Location",
                                            (d2, w2) -> {
                                                if (root) {
                                                    autoInstallAndDump(item, parts);
                                                } else {
                                                    openLocation(parts.base);
                                                }
                                            })
                                    .setNegativeButton("Close", null)
                                    .show();
                        }
                    });
                } catch (Throwable t) {
                    mainHandler.post(() -> {
                        hideLoading();
                        Toast.makeText(this, "Inject failed: " + t, Toast.LENGTH_LONG).show();
                    });
                }
            });
            return;
        }
        if (requestCode != REQ_DONOR || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (pendingPatch == null) return;
        final DumpItem item = pendingPatch;
        final Uri uri = data.getData();
        Toast.makeText(this, "Patching...", Toast.LENGTH_SHORT).show();
        bg(() -> {
            try {
                File donor = new File(getCacheDir(), "donor.apk");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream os = new FileOutputStream(donor)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while (in != null && (n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
                File target = new File(getPackageManager().getApplicationInfo(item.packageName, 0).sourceDir);
                File outDir = new File(DUMP_ROOT, item.packageName);
                if (!outDir.exists()) outDir.mkdirs();
                File out = new File(outDir, item.packageName + "_patched.apk");
                String summary = ApkLogic.patchLibs(target, donor, out);
                mainHandler.post(() -> Toast.makeText(this, summary, Toast.LENGTH_LONG).show());
            } catch (Exception ex) {
                mainHandler.post(() -> Toast.makeText(this, "Patch failed: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    /** Number of PairIP VM entries in a dump JSON (a small dump = incomplete patch). */
    private int countDumpEntries(String path) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(new File(path).toPath());
            String s = new String(b, java.nio.charset.StandardCharsets.UTF_8);
            int c = 0, i = 0;
            while ((i = s.indexOf("\"type\"", i)) >= 0) {
                c++;
                i += 6;
            }
            return c;
        } catch (Throwable t) {
            return -1;
        }
    }

    private final class DumpsAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(ReportsActivity.this)
                        .inflate(R.layout.item_report_card, parent, false);
            }
            DumpItem item = items.get(position);
            TextView tvName = convertView.findViewById(R.id.tvReportAppName);
            TextView tvPkg = convertView.findViewById(R.id.tvReportPackage);
            TextView tvPath = convertView.findViewById(R.id.tvReportPath);
            View btnDelete = convertView.findViewById(R.id.btnDeleteReport);
            View btnEdit = convertView.findViewById(R.id.btnCopyPath);
            View btnPatch = convertView.findViewById(R.id.btnViewReport);
            View btnOpenPatched = convertView.findViewById(R.id.btnOpenPatched);

            tvName.setText("App Name : " + item.appName);
            tvPkg.setText("Package : " + item.packageName);
            int entries = countDumpEntries(item.jsonPath);
            tvPath.setText("Json Path : " + item.jsonPath
                    + (entries >= 0 ? "\nEntries : " + entries : ""));

            View btnDumpLib = convertView.findViewById(R.id.btnDumpLib);
            if (btnDumpLib != null) btnDumpLib.setOnClickListener(v -> pickInject(item));
            btnDelete.setOnClickListener(v -> confirmDelete(item));
            btnEdit.setOnClickListener(v -> editJsonPath(item));
            btnPatch.setOnClickListener(v -> patch(item));
            btnPatch.setOnLongClickListener(v -> {
                pickApks(item);
                return true;
            });
            File patched = findPatchedFile(item.packageName);
            if (patched != null) {
                btnOpenPatched.setVisibility(View.VISIBLE);
                btnOpenPatched.setOnClickListener(v -> openLocation(patched));
            } else {
                btnOpenPatched.setVisibility(View.GONE);
            }
            return convertView;
        }
    }
}
