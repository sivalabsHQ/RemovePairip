package com.sivalabs.rmpairip;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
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

/** Main screen listing installed user apps with Pick APK and Saved Reports actions. */
public class MainActivity extends Activity {

    private static final int REQ_PICK_APK = 1001;

    static final class AppRow {
        final String appName;
        final String packageName;
        final Drawable icon;

        AppRow(String appName, String packageName, Drawable icon) {
            this.appName = appName;
            this.packageName = packageName;
            this.icon = icon;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<AppRow> rows = new ArrayList<>();
    private final Set<String> savedPackages = new HashSet<>();

    private ProgressBar progressBar;
    private TextView tvEmpty;
    private TextView tvReportsLabel;
    private AppAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        progressBar = findViewById(R.id.progressBar);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvReportsLabel = findViewById(R.id.tvReportsLabel);
        ListView listApps = findViewById(R.id.listApps);

        adapter = new AppAdapter();
        listApps.setAdapter(adapter);

        listApps.setOnItemClickListener((parent, view, position, id) -> {
            AppRow row = rows.get(position);
            Intent i = new Intent(MainActivity.this, ReportDetailActivity.class);
            i.putExtra(ReportDetailActivity.EXTRA_PACKAGE_NAME, row.packageName);
            startActivity(i);
        });

        findViewById(R.id.btnPickApk).setOnClickListener(v -> openApkPicker());
        findViewById(R.id.btnReports).setOnClickListener(v -> {
            Intent i = new Intent(MainActivity.this, ReportsActivity.class);
            startActivity(i);
        });

        loadInstalledApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSavedState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void refreshSavedState() {
        executor.execute(() -> {
            List<InspectorEngine.SavedReportItem> saved = InspectorEngine.listSavedReports(this);
            Set<String> pkgs = new HashSet<>();
            for (InspectorEngine.SavedReportItem item : saved) {
                pkgs.add(item.packageName);
            }
            mainHandler.post(() -> {
                savedPackages.clear();
                savedPackages.addAll(pkgs);
                tvReportsLabel.setText(pkgs.isEmpty()
                        ? getString(R.string.reports)
                        : getString(R.string.reports) + " (" + pkgs.size() + ")");
                adapter.notifyDataSetChanged();
            });
        });
    }

    private void loadInstalledApps() {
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

                CharSequence label = pm.getApplicationLabel(ai);
                String name = label != null ? label.toString() : pkg;
                Drawable icon = pm.getApplicationIcon(ai);
                loaded.add(new AppRow(name, pkg, icon));
            }

            Collections.sort(loaded, (a, b) -> a.appName.compareToIgnoreCase(b.appName));

            mainHandler.post(() -> {
                progressBar.setVisibility(View.GONE);
                rows.clear();
                rows.addAll(loaded);
                tvEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                adapter.notifyDataSetChanged();
                refreshSavedState();
            });
        });
    }

    private void openApkPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        String[] mimes = new String[]{
                "application/vnd.android.package-archive",
                "application/octet-stream",
                "*/*"
        };
        intent.putExtra(Intent.EXTRA_MIME_TYPES, mimes);
        try {
            startActivityForResult(intent, REQ_PICK_APK);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_APK || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        String displayName = queryDisplayName(uri);
        Toast.makeText(this, "Reading APK...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                File cacheApk = new File(getCacheDir(), "picked_" + System.currentTimeMillis() + ".apk");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(cacheApk)) {
                    if (in == null) throw new IllegalStateException("Cannot open file stream");
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                mainHandler.post(() -> {
                    Intent i = new Intent(MainActivity.this, ReportDetailActivity.class);
                    i.putExtra(ReportDetailActivity.EXTRA_APK_PATH, cacheApk.getAbsolutePath());
                    i.putExtra(ReportDetailActivity.EXTRA_DISPLAY_NAME, displayName);
                    startActivity(i);
                });
            } catch (Exception ex) {
                mainHandler.post(() ->
                        Toast.makeText(MainActivity.this, "Failed to read APK: " + ex.getMessage(), Toast.LENGTH_LONG).show()
                );
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && !name.trim().isEmpty()) return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return "selected.apk";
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
            vh.imgAppIcon.setImageDrawable(row.icon);

            boolean isSaved = savedPackages.contains(row.packageName);
            if (isSaved) {
                vh.tvAction.setText(R.string.saved);
                vh.tvAction.setTextColor(getColor(R.color.accent_purple));
            } else {
                vh.tvAction.setText(R.string.inspect);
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
