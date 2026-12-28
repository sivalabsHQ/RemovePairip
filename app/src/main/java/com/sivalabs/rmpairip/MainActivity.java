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
    static final String GMS_PACKAGE = "com.google.android.gms";
    private static final int REQ_FILE = 5001;
    private Uri pickedUri;
    private String pickedPkg;
    private String pickedLabel;
    static final File DUMP_ROOT = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
    static final File LEGACY_ROOT = new File(Environment.getExternalStorageDirectory(), "Pairip");

    static final class AppRow {
        final String appName;
        final String packageName;
        final Drawable icon;
        final boolean installed;
        final boolean vInstalled;
        final boolean hasPatch;

        AppRow(String appName, String packageName, Drawable icon, boolean installed, boolean vInstalled, boolean hasPatch) {
            this.appName = appName;
            this.packageName = packageName;
            this.icon = icon;
            this.installed = installed;
            this.vInstalled = vInstalled;
            this.hasPatch = hasPatch;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<AppRow> rows = new ArrayList<>();

    private ProgressBar progressBar;
    private TextView tvEmpty;
    private TextView tvGmsLabel;
    private TextView tvReportsLabel;
    private AppAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        progressBar = findViewById(R.id.progressBar);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvGmsLabel = findViewById(R.id.btnGms).findViewById(R.id.tvGmsLabel);
        tvReportsLabel = findViewById(R.id.tvReportsLabel);
        ListView listApps = findViewById(R.id.listApps);

        adapter = new AppAdapter();
        listApps.setAdapter(adapter);

        listApps.setOnItemClickListener((parent, view, position, id) -> {
            AppRow row = rows.get(position);
            launchVirtual(row);
        });

        TextView btnTheme = findViewById(R.id.btnTheme);
        btnTheme.setText(Theme.isLight(this) ? "Light Theme" : "Dark Theme");
        btnTheme.setOnClickListener(v -> Theme.toggle(this));
        findViewById(R.id.btnFile).setOnClickListener(v -> pickFile());

        findViewById(R.id.btnGms).setOnClickListener(v -> toggleGms());
        findViewById(R.id.btnReports).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, ReportsActivity.class)));

        requestAllFilesAccess();
        loadPairipApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateGmsLabel();
        loadPairipApps();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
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
        if (requestCode != REQ_FILE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        executor.execute(() -> {
            try {
                File cached = copyToCache(uri);
                String pkg = resolvePackageName(cached);
                String label = pkg;
                if (pkg != null) {
                    try {
                        PackageInfo api = getPackageManager().getPackageArchiveInfo(cached.getAbsolutePath(), 0);
                        if (api != null && api.applicationInfo != null) {
                            CharSequence l = getPackageManager().getApplicationLabel(api.applicationInfo);
                            if (l != null) label = l.toString();
                        }
                    } catch (Throwable ignored) {
                    }
                }
                final String fp = pkg;
                final String fl = label != null ? label : cached.getName();
                mainHandler.post(() -> showFileDialog(uri, fp, fl));
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Read failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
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
     * A single .apk is installed as is.
     * An .apks/.apkm/.xapk bundle -> extract its APKs, merge them into one APK (ApkBundle) so the
     * container app has all its splits (libs, resources), and install that.
     */
    private File apkForInstall(File cached) {
        try {
            PackageInfo pi = getPackageManager().getPackageArchiveInfo(cached.getAbsolutePath(), 0);
            if (pi != null) return cached;
        } catch (Throwable ignored) {
        }
        File dir = new File(getCacheDir(), "bundle_apks");
        File merged = new File(getCacheDir(), "merged_install.apk");
        try {
            deleteTree(dir);
            if (!dir.mkdirs() && !dir.exists()) return cached;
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
            if (count == 0) return cached;
            if (count == 1) {
                File only = dir.listFiles()[0];
                if (only != null && only.isFile()) return only;
            }
            try {
                com.reandroid.apk.ApkBundle bundle = new com.reandroid.apk.ApkBundle();
                bundle.loadApkDirectory(dir);
                com.reandroid.apk.ApkModule module = bundle.mergeModules();
                if (module != null) {
                    if (merged.exists()) merged.delete();
                    module.writeApk(merged);
                    if (merged.exists() && merged.length() > 0) {
                        File baseApk = new File(dir, "base.apk");
                        File signed = copySignature(baseApk, merged);
                        return signed != null ? signed : merged;
                    }
                }
            } catch (Throwable ignored) {
            }
            File base = new File(dir, "base.apk");
            if (base.exists()) return base;
            File[] files = dir.listFiles();
            if (files != null && files.length > 0) return files[0];
            return cached;
        } catch (Throwable t) {
            return cached;
        }
    }

    /**
     * The merged APK is unsigned - PairIP's native lib checks the APK certificate and crashes
     * when it is missing. Copy the original META-INF signature files from base.apk into it so
     * getPackageInfo() reports the original certificate.
     */
    private File copySignature(File baseApk, File merged) {
        if (baseApk == null || !baseApk.exists()) return null;
        try {
            java.util.LinkedHashMap<String, byte[]> meta = new java.util.LinkedHashMap<>();
            try (ZipFile zf = new ZipFile(baseApk)) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (!e.getName().startsWith("META-INF/")) continue;
                    try (InputStream in = zf.getInputStream(e)) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        meta.put(e.getName(), bos.toByteArray());
                    }
                }
            }
            if (meta.isEmpty()) return null;
            File out = new File(getCacheDir(), "merged_signed.apk");
            if (out.exists()) out.delete();
            try (ZipFile zf = new ZipFile(merged);
                 OutputStream os = new FileOutputStream(out)) {
                ZipWriter zw = new ZipWriter(os);
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.getName().startsWith("META-INF/")) continue;
                    try (InputStream in = zf.getInputStream(e)) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        zw.add(e.getName(), bos.toByteArray(), false);
                    }
                }
                for (java.util.Map.Entry<String, byte[]> m : meta.entrySet()) {
                    zw.add(m.getKey(), m.getValue(), false);
                }
                zw.finish();
            }
            return (out.exists() && out.length() > 0) ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void deleteTree(File f) {
        if (f == null) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        f.delete();
    }

    private void showFileDialog(final Uri uri, final String pkg, final String label) {
        pickedUri = uri;
        pickedPkg = pkg;
        pickedLabel = label;
        new android.app.AlertDialog.Builder(this)
                .setTitle(label)
                .setMessage(pkg != null ? pkg + "\n\nChoose an action" : "Choose an action")
                .setPositiveButton("Dump JSON (Container)", (d, w) -> fileDump(uri, pkg))
                .setNeutralButton("Patch APK", (d, w) -> filePatch(uri, pkg))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Install the picked file into the BlackBox container and launch it -> dump hook writes pairip_dump.json. */
    private void fileDump(final Uri uri, final String pkg) {
        Toast.makeText(this, "Installing in container...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                File cached = copyToCache(uri);
                File apk = apkForInstall(cached);
                InstallResult res = BlackBoxCore.get().installPackageAsUser(apk, 0);
                boolean ok = res != null && res.success;
                String p = (pkg != null && !pkg.isEmpty()) ? pkg : (res != null ? res.packageName : null);
                mainHandler.post(() -> Toast.makeText(this,
                        ok ? "Installed in container: " + p : "Install failed: " + (res != null ? res.msg : "unknown"),
                        Toast.LENGTH_LONG).show());
                if (ok && p != null) {
                    BlackBoxCore.get().stopPackage(p, 0);
                    BlackBoxCore.get().launchApk(p, 0);
                }
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Dump failed: " + t, Toast.LENGTH_LONG).show());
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
        Toast.makeText(this, "Patching " + pkg + "...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                PairipPatcher.convertApksToApk(null, uri, out, json, this, new PairipPatcher.Callback() {
                    @Override public void onProgress(int percent, String message) {
                        mainHandler.post(() -> Toast.makeText(MainActivity.this,
                                message + " (" + percent + "%)", Toast.LENGTH_SHORT).show());
                    }
                    @Override public void onDone(File file) {
                        mainHandler.post(() -> Toast.makeText(MainActivity.this,
                                "Patched: " + file.getAbsolutePath(), Toast.LENGTH_LONG).show());
                    }
                    @Override public void onError(Exception e) {
                        mainHandler.post(() -> Toast.makeText(MainActivity.this,
                                "Patch failed: " + e, Toast.LENGTH_LONG).show());
                    }
                });
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Patch failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void requestAllFilesAccess() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        } catch (Exception ignored) {
        }
    }

    private void toggleGms() {
        if (GmsCore.isInstalledGoogleService(0)) {
            uninstallGms();
        } else {
            installGms();
        }
    }

    private void uninstallGms() {
        Toast.makeText(this, "Uninstalling GMS...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                GmsCore.uninstallGApps(0);
                mainHandler.post(() -> {
                    Toast.makeText(this, "GMS Uninstalled", Toast.LENGTH_SHORT).show();
                    updateGmsLabel();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "GMS uninstall failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void installGms() {
        Toast.makeText(this, "Installing GMS...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                InstallResult r = GmsCore.installGApps(0);
                mainHandler.post(() -> {
                    Toast.makeText(this, r.success ? "GMS Installed" : "GMS Install Failed: " + r.msg, Toast.LENGTH_LONG).show();
                    updateGmsLabel();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "GMS install failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void updateGmsLabel() {
        if (tvGmsLabel == null) return;
        boolean supported = GmsCore.isSupportGms();
        findViewById(R.id.btnGms).setVisibility(supported ? View.VISIBLE : View.GONE);
        if (supported) {
            tvGmsLabel.setText(GmsCore.isInstalledGoogleService(0) ? R.string.uninstall_gms : R.string.install_gms);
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

        executor.execute(() -> {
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

                if (!isPairipApp(pm, ai)) continue;

                CharSequence label = pm.getApplicationLabel(ai);
                String name = label != null ? label.toString() : pkg;
                Drawable icon = pm.getApplicationIcon(ai);
                boolean hasPatch = findPatchedApk(pkg) != null;
                boolean vInstalled = false;
                try { vInstalled = BlackBoxCore.get().isInstalled(pkg, 0); } catch (Throwable ignored) {}
                loaded.add(new AppRow(name, pkg, icon, true, vInstalled, hasPatch));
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
                    loaded.add(new AppRow(pkg, pkg, null, false, false, true));
                }
            }

            Collections.sort(loaded, (a, b) -> a.appName.compareToIgnoreCase(b.appName));

            mainHandler.post(() -> {
                progressBar.setVisibility(View.GONE);
                rows.clear();
                rows.addAll(loaded);
                tvEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                if (rows.isEmpty()) {
                    tvEmpty.setText("No PairIP apps found on your phone.");
                }
                updateGmsLabel();
                adapter.notifyDataSetChanged();
            });
        });
    }

    /** PairIP app = application class com.pairip.application.Application, or libpairipcore.so in the APK. */
    private boolean isPairipApp(PackageManager pm, ApplicationInfo ai) {
        if (PAIRIP_APP_CLASS.equals(ai.className)) return true;
        try (ZipFile z = new ZipFile(ai.sourceDir)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.endsWith("libpairipcore.so")) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private File findPatchedApk(String pkg) {
        for (File root : new File[]{DUMP_ROOT, LEGACY_ROOT}) {
            File dir = new File(root, pkg);
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (f.getName().endsWith("_patched.apk")) return f;
            }
        }
        return null;
    }

    private File findDumpDir(String pkg) {
        for (File root : new File[]{DUMP_ROOT, LEGACY_ROOT}) {
            File dir = new File(root, pkg);
            if (new File(dir, "pairip_dump.json").exists()) return dir;
        }
        return null;
    }

    private void launchVirtual(AppRow row) {
        Toast.makeText(this, "Launching " + row.appName + " (Headless Mode)", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                BlackBoxCore.get().stopPackage(row.packageName, 0);
                boolean ok = BlackBoxCore.get().launchApk(row.packageName, 0);
                if (!ok) {
                    mainHandler.post(() -> Toast.makeText(this, "Launch failed: " + row.packageName, Toast.LENGTH_LONG).show());
                }
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Launch failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void uninstallVirtual(AppRow row) {
        executor.execute(() -> {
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
        executor.execute(() -> {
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
            vh.tvPackageName.setText(row.packageName);
            if (row.icon != null) vh.imgAppIcon.setImageDrawable(row.icon);

            if (row.vInstalled) {
                vh.tvAction.setText(R.string.remove);
                vh.tvAction.setTextColor(Theme.color(MainActivity.this, R.attr.cRed));
                vh.tvAction.setOnClickListener(v -> uninstallVirtual(row));
            } else {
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
