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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipFile;

/** Main screen: PairIP apps only, Uninstall/Install GMS pill, Dumps pill, Install/Remove action. */
public class MainActivity extends Activity {

    static final String PAIRIP_APP_CLASS = "com.pairip.application.Application";
    static final String GMS_PACKAGE = "com.google.android.gms";
    static final File DUMP_ROOT = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
    static final File LEGACY_ROOT = new File(Environment.getExternalStorageDirectory(), "Pairip");

    static final class AppRow {
        final String appName;
        final String packageName;
        final Drawable icon;
        final boolean installed;
        final boolean hasPatch;

        AppRow(String appName, String packageName, Drawable icon, boolean installed, boolean hasPatch) {
            this.appName = appName;
            this.packageName = packageName;
            this.icon = icon;
            this.installed = installed;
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
            if (row.installed) {
                uninstallApp(row);
            } else {
                installPatched(row);
            }
        });

        findViewById(R.id.btnGms).setOnClickListener(v -> toggleGms());
        findViewById(R.id.btnReports).setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, ReportsActivity.class)));

        requestAllFilesAccess();
        loadPairipApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tvGmsLabel != null) {
            tvGmsLabel.setText(isInstalled(GMS_PACKAGE) ? R.string.uninstall_gms : R.string.install_gms);
        }
        loadPairipApps();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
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
        if (isInstalled(GMS_PACKAGE)) {
            uninstallGms();
        } else {
            installGms();
        }
    }

    private void uninstallGms() {
        Toast.makeText(this, "Uninstalling GMS...", Toast.LENGTH_SHORT).show();
        try {
            Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + GMS_PACKAGE));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        // fallback: pm uninstall --user 0 (works when the app has shell/root rights)
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"pm", "uninstall", "--user", "0", GMS_PACKAGE});
            int code = p.waitFor();
            Toast.makeText(this, code == 0 ? "GMS uninstalled" : "GMS uninstall failed (" + code + ")", Toast.LENGTH_LONG).show();
        } catch (Exception ex) {
            Toast.makeText(this, "GMS uninstall failed: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
        loadPairipApps();
    }

    private void installGms() {
        Toast.makeText(this, "Installing GMS...", Toast.LENGTH_SHORT).show();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + GMS_PACKAGE)));
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + GMS_PACKAGE)));
        } catch (Exception ex) {
            Toast.makeText(this, "No browser / Play Store: " + ex.getMessage(), Toast.LENGTH_LONG).show();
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
                loaded.add(new AppRow(name, pkg, icon, true, hasPatch));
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
                    loaded.add(new AppRow(pkg, pkg, null, false, true));
                }
            }

            Collections.sort(loaded, (a, b) -> a.appName.compareToIgnoreCase(b.appName));

            boolean gmsInstalled = isInstalled(GMS_PACKAGE);

            mainHandler.post(() -> {
                progressBar.setVisibility(View.GONE);
                rows.clear();
                rows.addAll(loaded);
                tvEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                if (rows.isEmpty()) {
                    tvEmpty.setText("No PairIP apps found on your phone.");
                }
                tvGmsLabel.setText(gmsInstalled ? R.string.uninstall_gms : R.string.install_gms);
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

    private void uninstallApp(AppRow row) {
        Toast.makeText(this, "Removing " + row.appName, Toast.LENGTH_SHORT).show();
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + row.packageName)));
        } catch (Exception ex) {
            Toast.makeText(this, "Uninstall failed: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void installPatched(AppRow row) {
        File apk = findPatchedApk(row.packageName);
        if (apk == null) {
            Toast.makeText(this, "No patched APK yet", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Uri uri = ApkProvider.uriFor(apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ex) {
            Toast.makeText(this, "Install failed: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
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

            if (row.installed) {
                vh.tvAction.setText(R.string.remove);
                vh.tvAction.setTextColor(getColor(R.color.status_red));
            } else {
                vh.tvAction.setText(R.string.install);
                vh.tvAction.setTextColor(getColor(R.color.status_green));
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
