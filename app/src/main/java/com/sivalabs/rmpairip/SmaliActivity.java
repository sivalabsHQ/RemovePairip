package com.sivalabs.rmpairip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.buddyapps.smalifox.ApkAnalyzerEngine;
import com.buddyapps.smalifox.DexSmaliAnalyzer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Smali Hard (smalifox) screen in our own glass design: analyze an APK / .apks / installed app,
 * list the hits, and patch. Uses the bundled com.buddyapps.smalifox engine (classes7.dex).
 */
public class SmaliActivity extends Activity {

    private static final int REQ_APK = 7001;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private EditText etKeyword;
    private TextView tvStatus;
    private TextView tvResults;
    private TextView tvOptPremium;
    private TextView tvOptBypass;
    private TextView tvOptAds;

    private boolean optPremium = true;
    private boolean optBypass = false;
    private boolean optAds = false;

    private List<File> currentFiles = new ArrayList<>();
    private String currentLabel = "";
    private String currentPkgHint = "";
    private ApkAnalyzerEngine.AnalysisReport report;
    private String reportText = "";
    private String lastResults = "";

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView pill(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(Theme.color(this, R.attr.cText));
        tv.setBackgroundResource(R.drawable.bg_pill_lavender);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.apply(this);
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_glass_bg);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        // header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageButton back = new android.widget.ImageButton(this);
        back.setImageResource(R.drawable.ic_arrow_back);
        back.setBackgroundResource(android.R.color.transparent);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView title = new TextView(this);
        title.setText("Smali Hard");
        title.setTextSize(22);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(Theme.color(this, R.attr.cText));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        tlp.leftMargin = dp(8);
        header.addView(title, tlp);
        root.addView(header);

        // row: open apk / installed app
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(8), 0, 0);
        TextView btnOpen = pill("Open APK / APKS");
        TextView btnInstalled = pill("Installed App");
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p1.rightMargin = dp(5);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        row1.addView(btnOpen, p1);
        row1.addView(btnInstalled, p2);
        root.addView(row1);
        btnOpen.setOnClickListener(v -> pickApk());
        btnInstalled.setOnClickListener(v -> pickInstalledApp());

        // row: keyword + search
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(6), 0, 0);
        etKeyword = new EditText(this);
        etKeyword.setHint("Keyword (e.g. isPro)");
        etKeyword.setHintTextColor(Theme.color(this, R.attr.cText2));
        etKeyword.setTextColor(Theme.color(this, R.attr.cText));
        etKeyword.setTextSize(13);
        etKeyword.setSingleLine(true);
        etKeyword.setInputType(InputType.TYPE_CLASS_TEXT);
        etKeyword.setBackgroundResource(R.drawable.bg_pill_lavender);
        etKeyword.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        kp.rightMargin = dp(5);
        row2.addView(etKeyword, kp);
        TextView btnSearch = pill("Search");
        row2.addView(btnSearch);
        root.addView(row2);
        btnSearch.setOnClickListener(v -> showResults());

        // row: options
        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setPadding(0, dp(6), 0, 0);
        tvOptPremium = pill("Premium");
        tvOptBypass = pill("Play Store Bypass");
        tvOptAds = pill("Remove Ads");
        LinearLayout.LayoutParams o1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        o1.rightMargin = dp(4);
        LinearLayout.LayoutParams o2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        o2.rightMargin = dp(4);
        LinearLayout.LayoutParams o3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        row3.addView(tvOptPremium, o1);
        row3.addView(tvOptBypass, o2);
        row3.addView(tvOptAds, o3);
        root.addView(row3);
        tvOptPremium.setOnClickListener(v -> {
            optPremium = !optPremium;
            paintOptions();
        });
        tvOptBypass.setOnClickListener(v -> {
            optBypass = !optBypass;
            paintOptions();
        });
        tvOptAds.setOnClickListener(v -> {
            optAds = !optAds;
            paintOptions();
        });
        paintOptions();

        // status
        tvStatus = new TextView(this);
        tvStatus.setText("Select an installed app or an .apk / .apks / .xapk file.");
        tvStatus.setTextColor(Theme.color(this, R.attr.cText2));
        tvStatus.setTextSize(13);
        tvStatus.setPadding(dp(4), dp(10), dp(4), dp(6));
        root.addView(tvStatus);

        // results
        tvResults = new TextView(this);
        tvResults.setTextSize(11);
        tvResults.setTypeface(Typeface.MONOSPACE);
        tvResults.setTextColor(Theme.color(this, R.attr.cText));
        tvResults.setTextIsSelectable(true);
        tvResults.setPadding(dp(6), dp(6), dp(6), dp(6));
        ScrollView sv = new ScrollView(this);
        sv.addView(tvResults);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        sv.setLayoutParams(sp);
        root.addView(sv, sp);

        // bottom row: patch + report
        LinearLayout row4 = new LinearLayout(this);
        row4.setOrientation(LinearLayout.HORIZONTAL);
        row4.setPadding(0, dp(8), 0, 0);
        TextView btnPatch = pill("Patch APK");
        TextView btnReport = pill("Report");
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        b1.rightMargin = dp(5);
        row4.addView(btnPatch, b1);
        row4.addView(btnReport);
        root.addView(row4);
        btnPatch.setOnClickListener(v -> patchNow());
        btnReport.setOnClickListener(v -> showReport());

        setContentView(root);
        AppLog.log(this, "SmaliActivity opened");
    }

    private void paintOptions() {
        int on = Theme.color(this, R.attr.cAccent);
        int off = Theme.color(this, R.attr.cText2);
        tvOptPremium.setTextColor(optPremium ? on : off);
        tvOptBypass.setTextColor(optBypass ? on : off);
        tvOptAds.setTextColor(optAds ? on : off);
    }

    private void pickApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_APK);
    }

    private void pickInstalledApp() {
        executor.execute(() -> {
            final List<String> labels = new ArrayList<>();
            final List<String> pkgs = new ArrayList<>();
            final List<String> paths = new ArrayList<>();
            final List<android.graphics.drawable.Drawable> icons = new ArrayList<>();
            try {
                android.content.pm.PackageManager pm = getPackageManager();
                Intent q = new Intent(Intent.ACTION_MAIN);
                q.addCategory(Intent.CATEGORY_LAUNCHER);
                List<android.content.pm.ResolveInfo> ris = pm.queryIntentActivities(q, 0);
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (android.content.pm.ResolveInfo ri : ris) {
                    if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                    android.content.pm.ApplicationInfo ai = ri.activityInfo.applicationInfo;
                    if (ai.packageName == null || !seen.add(ai.packageName)) continue;
                    labels.add(String.valueOf(pm.getApplicationLabel(ai)));
                    pkgs.add(ai.packageName);
                    paths.add(ai.sourceDir);
                    android.graphics.drawable.Drawable d = null;
                    try {
                        d = pm.getApplicationIcon(ai);
                    } catch (Throwable ignored) {
                    }
                    icons.add(d);
                }
            } catch (Throwable ignored) {
            }
            mainHandler.post(() -> showInstalledDialog(labels, pkgs, paths, icons));
        });
    }

    private void showInstalledDialog(final List<String> labels, final List<String> pkgs,
                                     final List<String> paths,
                                     final List<android.graphics.drawable.Drawable> icons) {
        if (labels.isEmpty()) {
            Toast.makeText(this, "No apps found", Toast.LENGTH_LONG).show();
            return;
        }
        final AlertDialog[] dlgRef = new AlertDialog[1];
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        list.setPadding(pad, dp(8), pad, dp(8));
        for (int i = 0; i < labels.size(); i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));
            row.setClickable(true);
            ImageView icon = new ImageView(this);
            if (icons.get(i) != null) icon.setImageDrawable(icons.get(i));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(32), dp(32));
            ilp.rightMargin = dp(12);
            row.addView(icon, ilp);
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView tvLabel = new TextView(this);
            tvLabel.setText(labels.get(i));
            tvLabel.setTextSize(15);
            tvLabel.setTextColor(Theme.color(this, R.attr.cText));
            texts.addView(tvLabel);
            TextView tvPkg = new TextView(this);
            tvPkg.setText(pkgs.get(i));
            tvPkg.setTextSize(11);
            tvPkg.setTextColor(Theme.color(this, R.attr.cText2));
            texts.addView(tvPkg);
            row.addView(texts);
            row.setOnClickListener(v -> {
                // hide the picker first, then analyze (like Smali Hard does)
                try {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                } catch (Throwable ignored) {
                }
                List<File> files = new ArrayList<>();
                files.add(new File(paths.get(idx)));
                analyze(files, labels.get(idx), pkgs.get(idx));
            });
            list.addView(row);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Installed app")
                .setView(sv)
                .setNegativeButton("Cancel", null)
                .create();
        dlgRef[0] = dlg;
        dlg.show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_APK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        executor.execute(() -> {
            try {
                File out = new File(getCacheDir(), "smali_picked.bin");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while (in != null && (n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
                List<File> files = new ArrayList<>();
                files.add(out);
                analyze(files, out.getName(), "");
            } catch (Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Read failed: " + t, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void analyze(final List<File> files, final String label, final String pkgHint) {
        currentFiles = files;
        currentLabel = label;
        currentPkgHint = pkgHint;
        tvStatus.setText("Analyzing " + label + " ...");
        tvResults.setText("");
        report = null;
        reportText = "";
        AppLog.log(this, "smali analyze " + label);
        executor.execute(() -> {
            try {
                DexSmaliAnalyzer.Options opts = new DexSmaliAnalyzer.Options(optPremium, optBypass, optAds);
                ApkAnalyzerEngine.AnalysisReport r = ApkAnalyzerEngine.analyzeFiles(this, files, label, pkgHint,
                        null, opts, status -> mainHandler.post(() -> tvStatus.setText(status)));
                report = r;
                mainHandler.post(() -> {
                    if (r == null) {
                        tvStatus.setText("Analysis returned no report");
                        return;
                    }
                    tvStatus.setText("Analysis done: " + (r.hits != null ? r.hits.size() : 0) + " hits, "
                            + (r.nativeHits != null ? r.nativeHits.size() : 0) + " native hits ("
                            + r.dexCount + " dex, " + r.soCount + " so)");
                    showResults();
                });
            } catch (Throwable t) {
                AppLog.log(this, "smali analyze error: " + t);
                mainHandler.post(() -> tvStatus.setText("Analysis error: " + t));
            }
        });
    }

    private void showResults() {
        if (report == null) {
            tvResults.setText("Run an analysis first.");
            return;
        }
        String kw = etKeyword.getText() == null ? "" : etKeyword.getText().toString().trim().toLowerCase();
        StringBuilder sb = new StringBuilder();
        if (report.packageName != null) sb.append("Package: ").append(report.packageName).append('\n');
        if (report.targetLabel != null) sb.append("Target: ").append(report.targetLabel).append('\n');
        sb.append("Dex: ").append(report.dexCount).append("   .so: ").append(report.soCount).append('\n');
        sb.append("Billing permission: ").append(report.hasBillingPermission).append('\n');
        sb.append('\n');
        int shown = 0;
        if (report.hits != null) {
            for (Object o : report.hits) {
                String line = describeHit(o);
                if (kw.length() > 0 && !line.toLowerCase().contains(kw)) continue;
                sb.append(line).append('\n');
                if (++shown >= 400) break;
            }
        }
        if (report.nativeHits != null && kw.length() == 0) {
            sb.append("\n-- native --\n");
            int n = 0;
            for (Object o : report.nativeHits) {
                sb.append(describeNativeHit(o)).append('\n');
                if (++n >= 200) break;
            }
        }
        sb.append('\n').append(shown).append(" shown");
        lastResults = sb.toString();
        tvResults.setText(lastResults);
        reportText = lastResults;
    }

    private String describeHit(Object o) {
        try {
            java.lang.reflect.Field f = o.getClass().getField("badge");
            Object badge = f.get(o);
            String cls = "";
            try {
                cls = String.valueOf(o.getClass().getField("classDesc").get(o));
            } catch (Throwable ignored) {
            }
            String dex = "";
            try {
                dex = String.valueOf(o.getClass().getField("dexName").get(o));
            } catch (Throwable ignored) {
            }
            return "[" + badge + "] " + cls + "   (" + dex + ")";
        } catch (Throwable t) {
            return String.valueOf(o);
        }
    }

    private String field(Object o, String name) {
        try {
            java.lang.reflect.Field f = o.getClass().getField(name);
            Object v = f.get(o);
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable t) {
            return "";
        }
    }

    private String describeNativeHit(Object o) {
        String badge = field(o, "badge");
        String title = field(o, "title");
        String symbol = field(o, "symbolName");
        String so = field(o, "soBaseName");
        String loc = field(o, "locationHint");
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(badge.isEmpty() ? "native" : badge).append("] ");
        if (!title.isEmpty()) sb.append(title).append("  ");
        if (!symbol.isEmpty()) sb.append(symbol).append("  ");
        if (!so.isEmpty()) sb.append("(").append(so).append(")  ");
        if (!loc.isEmpty()) sb.append(loc);
        if (sb.length() == 0) sb.append(String.valueOf(o));
        return sb.toString();
    }

    private void showReport() {
        if (report == null) {
            Toast.makeText(this, "Run an analysis first", Toast.LENGTH_LONG).show();
            return;
        }
        String text = reportText.length() > 0 ? reportText : lastResults;
        new AlertDialog.Builder(this)
                .setTitle("Report")
                .setMessage(text)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("smali report", text));
                        Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                })
                .show();
    }

    private void patchNow() {
        if (report == null) {
            Toast.makeText(this, "Run an analysis first", Toast.LENGTH_LONG).show();
            return;
        }
        final String name = report.packageName != null ? report.packageName
                : (currentLabel != null ? currentLabel : "smali");
        final File dir = new File(new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip"), name);
        dir.mkdirs();
        final File out = new File(dir, name + "_smalifox.apk");
        tvStatus.setText("Patching ...");
        AppLog.log(this, "smali patch " + name);
        executor.execute(() -> {
            try {
                ApkAnalyzerEngine.PatchResult r = ApkAnalyzerEngine.patchAndExport(this, currentFiles, report, out,
                        status -> mainHandler.post(() -> tvStatus.setText(status)));
                mainHandler.post(() -> {
                    if (r != null && r.outputFile != null) {
                        tvStatus.setText("Patched: " + r.outputFile.getAbsolutePath()
                                + "  (methods " + r.patchedMethods + ", dex " + r.patchedDexCount
                                + ", so " + r.patchedSoCount + ")");
                        Toast.makeText(this, "Patched: " + r.outputFile.getName(), Toast.LENGTH_LONG).show();
                    } else {
                        tvStatus.setText("Patch returned no output");
                    }
                });
            } catch (Throwable t) {
                AppLog.log(this, "smali patch error: " + t);
                mainHandler.post(() -> tvStatus.setText("Patch error: " + t));
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
