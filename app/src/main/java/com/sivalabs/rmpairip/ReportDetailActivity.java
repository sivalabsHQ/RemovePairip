package com.sivalabs.rmpairip;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Read-only detailed APK inspection view with ELF DT_NEEDED dependencies, permissions, and JSON export. */
public class ReportDetailActivity extends Activity {

    public static final String EXTRA_PACKAGE_NAME = "package_name";
    public static final String EXTRA_APK_PATH = "apk_path";
    public static final String EXTRA_DISPLAY_NAME = "display_name";
    public static final String EXTRA_REPORT_PATH = "report_path";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ProgressBar progress;
    private LinearLayout container;
    private TextView tvHeaderTitle;

    private InspectorEngine.ApkReport currentReport;
    private String currentJson = "";
    private File tempPickedApk;
    private File currentApkFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_report_detail);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnShareTop).setOnClickListener(v -> shareJson());

        progress = findViewById(R.id.detailProgress);
        container = findViewById(R.id.detailContainer);
        tvHeaderTitle = findViewById(R.id.tvHeaderTitle);

        String pkg = getIntent().getStringExtra(EXTRA_PACKAGE_NAME);
        String apkPath = getIntent().getStringExtra(EXTRA_APK_PATH);
        String displayName = getIntent().getStringExtra(EXTRA_DISPLAY_NAME);
        String reportPath = getIntent().getStringExtra(EXTRA_REPORT_PATH);

        if (reportPath != null) {
            tvHeaderTitle.setText("Saved Report");
            loadSavedReport(new File(reportPath));
        } else if (apkPath != null) {
            tempPickedApk = new File(apkPath);
            inspectApkFile(tempPickedApk, displayName);
        } else if (pkg != null) {
            inspectInstalled(pkg);
        } else {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
        if (tempPickedApk != null && tempPickedApk.exists() && tempPickedApk.getName().startsWith("picked_")) {
            //noinspection ResultOfMethodCallIgnored
            tempPickedApk.delete();
        }
    }

    private void inspectInstalled(String pkg) {
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                InspectorEngine.ApkReport r = InspectorEngine.inspectInstalledApp(this, pkg);
                try {
                    currentApkFile = new File(getPackageManager().getApplicationInfo(pkg, 0).sourceDir);
                } catch (Exception ignored) {
                    currentApkFile = null;
                }
                String json = r.toPrettyJson();
                Drawable icon = safeLoadIcon(pkg);
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    currentReport = r;
                    currentJson = json;
                    renderReport(r, json, icon, InspectorEngine.findReportFile(this, r.packageName) != null);
                });
            } catch (Exception ex) {
                showError(ex);
            }
        });
    }

    private void inspectApkFile(File apkFile, String displayName) {
        currentApkFile = apkFile;
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                InspectorEngine.ApkReport r = InspectorEngine.inspectApkFile(this, apkFile, displayName);
                String json = r.toPrettyJson();
                Drawable icon = safeLoadIcon(r.packageName);
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    currentReport = r;
                    currentJson = json;
                    renderReport(r, json, icon, false);
                });
            } catch (Exception ex) {
                showError(ex);
            }
        });
    }

    private void loadSavedReport(File file) {
        progress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                String json = InspectorEngine.readUtf8(file);
                InspectorEngine.ApkReport r = parseReportJson(json);
                Drawable icon = safeLoadIcon(r.packageName);
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    currentReport = r;
                    currentJson = json;
                    renderReport(r, json, icon, true);
                });
            } catch (Exception ex) {
                showError(ex);
            }
        });
    }

    private InspectorEngine.ApkReport parseReportJson(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        InspectorEngine.ApkReport r = new InspectorEngine.ApkReport();
        r.appName = o.optString("appName", "Unknown");
        r.packageName = o.optString("packageName", "unknown");
        r.versionName = o.optString("versionName", "-");
        r.versionCode = o.optLong("versionCode", 0);
        r.minSdk = o.optInt("minSdk", 0);
        r.targetSdk = o.optInt("targetSdk", 0);
        r.sourceLabel = o.optString("source", "Saved Report");
        r.totalSizeBytes = o.optLong("totalSizeBytes", 0);
        r.splitCount = o.optInt("splitCount", 0);
        r.totalEntries = o.optInt("totalEntries", 0);
        r.assetCount = o.optInt("assetCount", 0);
        r.resCount = o.optInt("resCount", 0);
        r.sha256 = o.optString("sha256", "-");
        r.inspectedAt = o.optString("inspectedAt", "");
        r.hasManifest = o.optBoolean("hasManifest", false);
        r.hasSignatureV1 = o.optBoolean("hasV1SignatureMeta", false);

        JSONArray abis = o.optJSONArray("abis");
        if (abis != null) {
            for (int i = 0; i < abis.length(); i++) r.abis.add(abis.optString(i));
        }
        JSONArray dex = o.optJSONArray("dexFiles");
        if (dex != null) {
            for (int i = 0; i < dex.length(); i++) {
                JSONObject d = dex.optJSONObject(i);
                if (d != null) {
                    r.dexFiles.add(new InspectorEngine.DexFileInfo(d.optString("name"), d.optLong("sizeBytes")));
                }
            }
        }
        JSONArray libs = o.optJSONArray("nativeLibs");
        if (libs != null) {
            for (int i = 0; i < libs.length(); i++) {
                JSONObject l = libs.optJSONObject(i);
                if (l == null) continue;
                List<String> needed = new ArrayList<>();
                JSONArray n = l.optJSONArray("dtNeeded");
                if (n != null) {
                    for (int j = 0; j < n.length(); j++) needed.add(n.optString(j));
                }
                r.nativeLibs.add(new InspectorEngine.NativeLib(
                        l.optString("path"),
                        l.optString("abi"),
                        l.optString("name"),
                        l.optLong("sizeBytes"),
                        l.optInt("bitness"),
                        needed
                ));
            }
        }
        JSONArray perms = o.optJSONArray("permissions");
        if (perms != null) {
            for (int i = 0; i < perms.length(); i++) r.permissions.add(perms.optString(i));
        }
        return r;
    }

    private Drawable safeLoadIcon(String pkg) {
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException e) {
            return getDrawable(R.drawable.ic_apk);
        }
    }

    private void showError(Exception ex) {
        mainHandler.post(() -> {
            progress.setVisibility(View.GONE);
            TextView tv = new TextView(this);
            tv.setText("Could not inspect APK:\n" + ex.getMessage());
            tv.setTextColor(getColor(R.color.status_red));
            tv.setTextSize(14f);
            tv.setPadding(dp(12), dp(24), dp(12), dp(12));
            container.removeAllViews();
            container.addView(tv);
        });
    }

    private void renderReport(InspectorEngine.ApkReport r, String json, Drawable icon, boolean alreadySaved) {
        container.removeAllViews();

        // Hero Card
        LinearLayout hero = createCard(R.drawable.bg_card_lavender, 18);
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView iv = new ImageView(this);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(54), dp(54));
        iv.setLayoutParams(ivLp);
        iv.setBackgroundResource(R.drawable.bg_circle_icon);
        iv.setClipToOutline(true);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageDrawable(icon);
        headerRow.addView(iv);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        colLp.setMarginStart(dp(14));
        titleCol.setLayoutParams(colLp);

        TextView tvName = text(r.appName, 19, R.color.text_primary, true);
        TextView tvPkg = text(r.packageName, 13, R.color.text_secondary, false);
        TextView tvVer = text("v" + r.versionName + "  (" + r.versionCode + ")", 13, R.color.accent_purple, false);
        tvPkg.setPadding(0, dp(2), 0, 0);
        tvVer.setPadding(0, dp(2), 0, 0);
        titleCol.addView(tvName);
        titleCol.addView(tvPkg);
        titleCol.addView(tvVer);
        headerRow.addView(titleCol);
        hero.addView(headerRow);

        // Metric chips grid (2 rows)
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(14), 0, 0);
        row1.addView(metricChip("Size", InspectorEngine.formatSize(r.totalSizeBytes)));
        row1.addView(spacer(dp(8)));
        row1.addView(metricChip("SDK", "min " + r.minSdk + " / tgt " + r.targetSdk));
        hero.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(8), 0, 0);
        row2.addView(metricChip("DEX", String.valueOf(r.dexFiles.size())));
        row2.addView(spacer(dp(8)));
        row2.addView(metricChip("Native", r.nativeLibs.size() + " .so"));
        row2.addView(spacer(dp(8)));
        row2.addView(metricChip("Assets", String.valueOf(r.assetCount)));
        hero.addView(row2);

        addWithBottomMargin(hero, 12);

        // Action Pills
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        TextView btnSave = pillButton(
                alreadySaved ? "Saved ✓" : getString(R.string.save_report),
                R.drawable.bg_pill_purple,
                0xFFFFFFFF
        );
        btnSave.setOnClickListener(v -> {
            if (currentReport == null) return;
            executor.execute(() -> {
                try {
                    File saved = InspectorEngine.saveReport(this, currentReport);
                    mainHandler.post(() -> {
                        btnSave.setText("Saved ✓");
                        Toast.makeText(this, "Saved to " + saved.getName(), Toast.LENGTH_SHORT).show();
                    });
                } catch (Exception ex) {
                    mainHandler.post(() ->
                            Toast.makeText(this, "Save failed: " + ex.getMessage(), Toast.LENGTH_LONG).show()
                    );
                }
            });
        });

        TextView btnShare = pillButton(
                getString(R.string.share_json),
                R.drawable.bg_pill_lavender,
                getColor(R.color.text_primary)
        );
        btnShare.setOnClickListener(v -> shareJson());

        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        b1Lp.setMarginEnd(dp(6));
        btnSave.setLayoutParams(b1Lp);

        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        b2Lp.setMarginStart(dp(6));
        btnShare.setLayoutParams(b2Lp);

        actions.addView(btnSave);
        actions.addView(btnShare);
        addWithBottomMargin(actions, 14);

        // Summary Card
        LinearLayout sumCard = createCard(R.drawable.bg_card_report, 16);
        sumCard.addView(sectionTitle("APK Summary"));
        sumCard.addView(kvRow("Source", r.sourceLabel));
        sumCard.addView(kvRow("Total Entries", String.valueOf(r.totalEntries)));
        sumCard.addView(kvRow("Split APKs", String.valueOf(r.splitCount)));
        sumCard.addView(kvRow("Resource Files", String.valueOf(r.resCount)));
        sumCard.addView(kvRow("ABIs", r.abis.isEmpty() ? "None (DEX only)" : join(r.abis)));
        sumCard.addView(kvRow("Manifest", r.hasManifest ? "Present" : "Missing"));
        sumCard.addView(kvRow("V1 Signature Meta", r.hasSignatureV1 ? "Present" : "Not present"));
        sumCard.addView(kvRow("Inspected At", r.inspectedAt));
        sumCard.addView(kvRow("Base SHA-256", r.sha256.length() > 24
                ? r.sha256.substring(0, 24) + "…"
                : r.sha256));
        addWithBottomMargin(sumCard, 12);

        // Native Libraries Card
        LinearLayout libsCard = createCard(R.drawable.bg_card_report, 16);
        libsCard.addView(sectionTitle("Native Libraries (" + r.nativeLibs.size() + ")"));
        if (r.nativeLibs.isEmpty()) {
            libsCard.addView(text("No native .so libraries found in this APK.", 13, R.color.text_secondary, false));
        } else {
            for (int i = 0; i < r.nativeLibs.size(); i++) {
                InspectorEngine.NativeLib lib = r.nativeLibs.get(i);
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(0, i == 0 ? dp(4) : dp(10), 0, dp(4));

                String header = lib.name + "  (" + lib.abi
                        + (lib.bitness > 0 ? ", " + lib.bitness + "-bit" : "")
                        + ", " + InspectorEngine.formatSize(lib.sizeBytes) + ")";
                item.addView(text(header, 14, R.color.text_primary, true));

                String neededText = lib.needed.isEmpty()
                        ? "DT_NEEDED: none"
                        : "DT_NEEDED: " + join(lib.needed);
                TextView tvDeps = text(neededText, 12, R.color.text_secondary, false);
                tvDeps.setTypeface(Typeface.MONOSPACE);
                tvDeps.setPadding(0, dp(2), 0, 0);
                item.addView(tvDeps);
                libsCard.addView(item);

                if (i < r.nativeLibs.size() - 1) {
                    libsCard.addView(divider());
                }
            }
        }
        addWithBottomMargin(libsCard, 12);

        // DEX Files Card
        LinearLayout dexCard = createCard(R.drawable.bg_card_report, 16);
        dexCard.addView(sectionTitle("DEX Files (" + r.dexFiles.size() + ")"));
        if (r.dexFiles.isEmpty()) {
            dexCard.addView(text("No root DEX files found.", 13, R.color.text_secondary, false));
        } else {
            for (InspectorEngine.DexFileInfo d : r.dexFiles) {
                dexCard.addView(kvRow(d.name, InspectorEngine.formatSize(d.sizeBytes)));
            }
        }
        addWithBottomMargin(dexCard, 12);

        // Permissions Card
        LinearLayout permCard = createCard(R.drawable.bg_card_report, 16);
        permCard.addView(sectionTitle("Permissions (" + r.permissions.size() + ")"));
        if (r.permissions.isEmpty()) {
            permCard.addView(text("No requested permissions declared.", 13, R.color.text_secondary, false));
        } else {
            StringBuilder pb = new StringBuilder();
            for (int i = 0; i < r.permissions.size(); i++) {
                if (i > 0) pb.append('\n');
                pb.append("• ").append(r.permissions.get(i));
            }
            TextView tvPerms = text(pb.toString(), 12, R.color.text_secondary, false);
            tvPerms.setTypeface(Typeface.MONOSPACE);
            tvPerms.setLineSpacing(dp(2), 1f);
            tvPerms.setTextIsSelectable(true);
            permCard.addView(tvPerms);
        }
        addWithBottomMargin(permCard, 12);

        // PairIP Card
        LinearLayout pairipCard = createCard(R.drawable.bg_card_report, 16);
        pairipCard.addView(sectionTitle("PairIP"));
        if (currentApkFile != null && currentApkFile.exists()) {
            try {
                TextView tvPairip = text(ApkLogic.analyze(currentApkFile), 12, R.color.text_primary, false);
                tvPairip.setTypeface(Typeface.MONOSPACE);
                tvPairip.setTextIsSelectable(true);
                pairipCard.addView(tvPairip);
            } catch (Exception ex) {
                pairipCard.addView(text("PairIP analyse failed: " + ex, 12, R.color.text_secondary, false));
            }
        } else {
            pairipCard.addView(text("APK file not available for PairIP analysis.", 12, R.color.text_secondary, false));
        }
        addWithBottomMargin(pairipCard, 12);

        // Raw JSON Preview Card
        LinearLayout jsonCard = createCard(R.drawable.bg_card_report, 16);
        jsonCard.addView(sectionTitle("JSON Report Preview"));
        TextView tvJson = text(json, 11, R.color.text_primary, false);
        tvJson.setTypeface(Typeface.MONOSPACE);
        tvJson.setTextIsSelectable(true);
        tvJson.setLineSpacing(dp(1), 1f);
        jsonCard.addView(tvJson);
        addWithBottomMargin(jsonCard, 8);
    }

    private void shareJson() {
        if (currentJson == null || currentJson.isEmpty()) {
            Toast.makeText(this, "No report loaded", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT,
                (currentReport != null ? currentReport.appName : "APK") + " Inspection Report");
        send.putExtra(Intent.EXTRA_TEXT, currentJson);
        startActivity(Intent.createChooser(send, "Share Inspection Report"));
    }

    private LinearLayout createCard(int bgRes, int padDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(bgRes);
        int p = dp(padDp);
        card.setPadding(p, p, p, p);
        return card;
    }

    private TextView sectionTitle(String title) {
        TextView tv = text(title, 16, R.color.accent_purple, true);
        tv.setPadding(0, 0, 0, dp(8));
        return tv;
    }

    private TextView metricChip(String label, String value) {
        TextView tv = new TextView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tv.setLayoutParams(lp);
        tv.setBackgroundResource(R.drawable.bg_chip_lavender);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        tv.setText(label + "\n" + value);
        tv.setTextSize(12f);
        tv.setTextColor(getColor(R.color.text_primary));
        tv.setLineSpacing(dp(2), 1f);
        return tv;
    }

    private TextView pillButton(String label, int bgRes, int textColor) {
        TextView tv = new TextView(this);
        tv.setBackgroundResource(bgRes);
        tv.setGravity(Gravity.CENTER);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(15f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private LinearLayout kvRow(String key, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView k = text(key, 13, R.color.text_secondary, false);
        k.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.44f));

        TextView v = text(value, 13, R.color.text_primary, false);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f));
        v.setGravity(Gravity.END);
        v.setTextIsSelectable(true);

        row.addView(k);
        row.addView(v);
        return row;
    }

    private View divider() {
        View d = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
        lp.setMargins(0, dp(4), 0, 0);
        d.setLayoutParams(lp);
        d.setBackgroundColor(getColor(R.color.surface_lavender_stroke));
        return d;
    }

    private View spacer(int widthPx) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(widthPx, 1));
        return v;
    }

    private TextView text(String s, float sp, int colorRes, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(getColor(colorRes));
        if (bold) tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return tv;
    }

    private void addWithBottomMargin(View v, int marginBottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.bottomMargin = dp(marginBottomDp);
        container.addView(v, lp);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
