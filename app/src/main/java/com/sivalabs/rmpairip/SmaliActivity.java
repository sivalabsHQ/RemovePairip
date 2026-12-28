package com.sivalabs.rmpairip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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
 * Smali Hard screen (our glass design) using the bundled smalifox engine:
 * Open APK/APKS or an installed app -> scan -> hit cards with select / check all / filters ->
 * Patch APK.
 */
public class SmaliActivity extends Activity {

    private static final int REQ_APK = 7001;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // views
    private EditText etKeyword;
    private EditText etFilter;
    private TextView tvStatus;
    private ProgressBar progress;
    private TextView btnCancel;
    private TextView tvSelInfo;
    private TextView btnCheckAll;
    private TextView btnPatch;
    private TextView tvSummary;
    private LinearLayout chipsRow;
    private LinearLayout cardsBox;

    private TextView tvOptPremium;
    private TextView tvOptBypass;
    private TextView tvOptAds;

    private boolean optPremium = true;
    private boolean optBypass = false;
    private boolean optAds = false;
    private boolean detailed = false;
    private String categoryFilter = "All";
    private boolean running = false;

    private List<File> currentFiles = new ArrayList<>();
    private String currentLabel = "";
    private String currentPkgHint = "";
    private ApkAnalyzerEngine.AnalysisReport report;
    private String reportText = "";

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
        tv.setPadding(dp(12), dp(11), dp(12), dp(11));
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.apply(this);
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_glass_bg);
        root.setPadding(dp(12), dp(12), dp(12), dp(8));

        // ---- header ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        android.widget.ImageButton back = new android.widget.ImageButton(this);
        back.setImageResource(R.drawable.ic_arrow_back);
        back.setBackgroundResource(android.R.color.transparent);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(36), dp(36)));

        TextView title = new TextView(this);
        title.setText("Smali Hard");
        title.setTextSize(20);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(Theme.color(this, R.attr.cText));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        tlp.leftMargin = dp(6);
        header.addView(title, tlp);

        TextView btnSig = pill("Signature");
        btnSig.setTextSize(11);
        btnSig.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(4);
        header.addView(btnSig, slp);
        btnSig.setOnClickListener(v -> showSignature());

        TextView btnHist = pill("History");
        btnHist.setTextSize(11);
        btnHist.setPadding(dp(10), dp(6), dp(10), dp(6));
        header.addView(btnHist);
        btnHist.setOnClickListener(v -> showHistory());
        root.addView(header);

        TextView subtitle = new TextView(this);
        subtitle.setText("Smart Premium Scanner, Play Store Bypass, Ad Remover & Patcher");
        subtitle.setTextSize(11);
        subtitle.setTextColor(Theme.color(this, R.attr.cText2));
        subtitle.setPadding(dp(4), 0, 0, dp(6));
        root.addView(subtitle);

        // ---- row: open apk / installed app ----
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnOpen = pill("Open APK / APKS");
        TextView btnInstalled = pill("Installed App");
        LinearLayout.LayoutParams p1 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p1.rightMargin = dp(5);
        row1.addView(btnOpen, p1);
        row1.addView(btnInstalled, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(row1);
        btnOpen.setOnClickListener(v -> pickApk());
        btnInstalled.setOnClickListener(v -> pickInstalledApp());

        // ---- row: keyword + search + auto ----
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(6), 0, 0);
        etKeyword = new EditText(this);
        etKeyword.setHint("Keyword (e.g. isPro, premium)");
        etKeyword.setHintTextColor(Theme.color(this, R.attr.cText2));
        etKeyword.setTextColor(Theme.color(this, R.attr.cText));
        etKeyword.setTextSize(13);
        etKeyword.setSingleLine(true);
        etKeyword.setInputType(InputType.TYPE_CLASS_TEXT);
        etKeyword.setBackgroundResource(R.drawable.bg_pill_lavender);
        etKeyword.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams kp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        kp.rightMargin = dp(5);
        row2.addView(etKeyword, kp);
        TextView btnSearch = pill("Search");
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        srp.rightMargin = dp(5);
        row2.addView(btnSearch, srp);
        TextView btnAuto = pill("Auto");
        row2.addView(btnAuto);
        root.addView(row2);
        btnSearch.setOnClickListener(v -> renderCards());
        btnAuto.setOnClickListener(v -> autoSelect());

        // ---- options ----
        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setPadding(0, dp(6), 0, 0);
        tvOptPremium = pill("Premium");
        tvOptBypass = pill("Play Store Bypass");
        tvOptAds = pill("Remove Ads");
        LinearLayout.LayoutParams o1 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        o1.rightMargin = dp(4);
        LinearLayout.LayoutParams o2 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        o2.rightMargin = dp(4);
        row3.addView(tvOptPremium, o1);
        row3.addView(tvOptBypass, o2);
        row3.addView(tvOptAds, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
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

        // ---- status card ----
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackgroundResource(R.drawable.bg_card_lavender);
        statusCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        scp.topMargin = dp(8);
        root.addView(statusCard, scp);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        tvStatus = new TextView(this);
        tvStatus.setText("Select an installed app or an .apk / .apks file.");
        tvStatus.setTextSize(13);
        tvStatus.setTextColor(Theme.color(this, R.attr.cText));
        statusRow.addView(tvStatus, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        btnCancel = pill("Cancel");
        btnCancel.setTextSize(11);
        btnCancel.setPadding(dp(10), dp(5), dp(10), dp(5));
        btnCancel.setVisibility(View.GONE);
        statusRow.addView(btnCancel);
        statusCard.addView(statusRow);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgress(0);
        progress.setVisibility(View.GONE);
        statusCard.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(14)));
        btnCancel.setOnClickListener(v -> cancelAnalysis());

        // ---- filter chips ----
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(chipsRow);
        LinearLayout.LayoutParams csp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        csp.topMargin = dp(8);
        root.addView(chipScroll, csp);

        // ---- selection row ----
        LinearLayout selRow = new LinearLayout(this);
        selRow.setOrientation(LinearLayout.HORIZONTAL);
        selRow.setGravity(Gravity.CENTER_VERTICAL);
        selRow.setPadding(0, dp(6), 0, 0);
        tvSelInfo = new TextView(this);
        tvSelInfo.setText("All · 0/0 selected");
        tvSelInfo.setTextSize(12);
        tvSelInfo.setTextColor(Theme.color(this, R.attr.cText2));
        selRow.addView(tvSelInfo, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        btnCheckAll = pill("Check all");
        btnCheckAll.setTextSize(11);
        btnCheckAll.setPadding(dp(10), dp(5), dp(10), dp(5));
        selRow.addView(btnCheckAll);
        root.addView(selRow);
        btnCheckAll.setOnClickListener(v -> checkAll());

        // ---- filter row ----
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, dp(6), 0, 0);
        etFilter = new EditText(this);
        etFilter.setHint("Filter shown results...");
        etFilter.setHintTextColor(Theme.color(this, R.attr.cText2));
        etFilter.setTextColor(Theme.color(this, R.attr.cText));
        etFilter.setTextSize(13);
        etFilter.setSingleLine(true);
        etFilter.setBackgroundResource(R.drawable.bg_pill_lavender);
        etFilter.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams fp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        fp.rightMargin = dp(5);
        filterRow.addView(etFilter, fp);
        TextView btnDetailed = pill("Detailed");
        filterRow.addView(btnDetailed);
        root.addView(filterRow);
        btnDetailed.setOnClickListener(v -> {
            detailed = !detailed;
            btnDetailed.setTextColor(detailed ? Theme.color(this, R.attr.cAccent)
                    : Theme.color(this, R.attr.cText));
            renderCards();
        });
        etFilter.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {}

            @Override
            public void afterTextChanged(android.text.Editable s) {
                renderCards();
            }
        });

        // ---- cards ----
        cardsBox = new LinearLayout(this);
        cardsBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(cardsBox);
        LinearLayout.LayoutParams svlp = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        svlp.topMargin = dp(6);
        root.addView(sv, svlp);

        // ---- bottom ----
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(0, dp(6), 0, 0);
        btnPatch = pill("Patch APK (0)");
        TextView btnReport = pill("Report");
        LinearLayout.LayoutParams b1 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        b1.rightMargin = dp(5);
        bottom.addView(btnPatch, b1);
        bottom.addView(btnReport);
        root.addView(bottom);
        btnPatch.setOnClickListener(v -> patchNow());
        btnReport.setOnClickListener(v -> showReport());

        setContentView(root);
        AppLog.log(this, "SmaliActivity opened");
    }

    private void paintOptions() {
        int on = Theme.color(this, R.attr.cAccent);
        int off = Theme.color(this, R.attr.cText2);
        tvOptPremium.setTextColor(optPremium ? on : off);
        tvOptPremium.setText(optPremium ? "✓ Premium" : "+ Premium");
        tvOptBypass.setTextColor(optBypass ? on : off);
        tvOptBypass.setText(optBypass ? "✓ Play Store Bypass" : "+ Play Store Bypass");
        tvOptAds.setTextColor(optAds ? on : off);
        tvOptAds.setText(optAds ? "✓ Remove Ads" : "+ Remove Ads");
    }

    // ---------- reflection helpers on the smalifox hit objects ----------

    private Object f(Object o, String name) {
        try {
            return o.getClass().getField(name).get(o);
        } catch (Throwable t) {
            return null;
        }
    }

    private String fs(Object o, String name) {
        Object v = f(o, name);
        return v == null ? "" : String.valueOf(v);
    }

    private boolean fb(Object o, String name) {
        Object v = f(o, name);
        return v instanceof Boolean && (Boolean) v;
    }

    /** The smalifox Hit fields are public FINAL - setAccessible(true) is needed to change them. */
    private void setBool(Object o, String name, boolean val) {
        try {
            java.lang.reflect.Field fl = o.getClass().getField(name);
            fl.setAccessible(true);
            fl.setBoolean(o, val);
        } catch (Throwable t) {
            AppLog.log(this, "setBool " + name + " failed: " + t);
        }
    }

    private void setObj(Object o, String name, Object val) {
        try {
            java.lang.reflect.Field fl = o.getClass().getField(name);
            fl.setAccessible(true);
            fl.set(o, val);
        } catch (Throwable t) {
            AppLog.log(this, "setObj " + name + " failed: " + t);
        }
    }

    // ---------- picking ----------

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
        list.setPadding(dp(16), dp(8), dp(16), dp(8));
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

    // ---------- analysis ----------

    private void cancelAnalysis() {
        running = false;
        mainHandler.post(() -> {
            tvStatus.setText("Cancelled");
            progress.setVisibility(View.GONE);
            btnCancel.setVisibility(View.GONE);
        });
    }

    private void analyze(final List<File> files, final String label, final String pkgHint) {
        currentFiles = files;
        currentLabel = label;
        currentPkgHint = pkgHint;
        report = null;
        reportText = "";
        running = true;
        categoryFilter = "All";
        cardsBox.removeAllViews();
        tvSummary = null;
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        btnCancel.setVisibility(View.VISIBLE);
        tvStatus.setText("Analyzing " + label + " ...");
        btnPatch.setText("Patch APK (0)");
        AppLog.log(this, "smali analyze " + label);
        executor.execute(() -> {
            try {
                DexSmaliAnalyzer.Options opts = new DexSmaliAnalyzer.Options(optPremium, optBypass, optAds);
                ApkAnalyzerEngine.AnalysisReport r = ApkAnalyzerEngine.analyzeFiles(this, files, label, pkgHint,
                        null, opts, status -> mainHandler.post(() -> {
                            if (!running) return;
                            tvStatus.setText(status);
                            int p = progress.getProgress();
                            progress.setProgress(Math.min(100, p + 3));
                        }));
                report = r;
                mainHandler.post(() -> {
                    running = false;
                    progress.setVisibility(View.GONE);
                    btnCancel.setVisibility(View.GONE);
                    if (r == null) {
                        tvStatus.setText("Analysis returned no report");
                        return;
                    }
                    tvStatus.setText("Analysis done: " + hitsCount(r) + " hits, " + nativeCount(r) + " native");
                    buildChips();
                    renderCards();
                });
            } catch (Throwable t) {
                running = false;
                AppLog.log(this, "smali analyze error: " + t);
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    btnCancel.setVisibility(View.GONE);
                    tvStatus.setText("Analysis error: " + t);
                });
            }
        });
    }

    private List<Object> hitList() {
        List<Object> out = new ArrayList<>();
        if (report == null) return out;
        try {
            List l = (List) report.hits;
            if (l != null) for (Object o : l) out.add(o);
        } catch (Throwable ignored) {
        }
        return out;
    }

    private int hitsCount(ApkAnalyzerEngine.AnalysisReport r) {
        try {
            return r.hits == null ? 0 : r.hits.size();
        } catch (Throwable t) {
            return 0;
        }
    }

    private int nativeCount(ApkAnalyzerEngine.AnalysisReport r) {
        try {
            return r.nativeHits == null ? 0 : r.nativeHits.size();
        } catch (Throwable t) {
            return 0;
        }
    }

    private String catName(Object hit) {
        Object cat = f(hit, "category");
        return cat == null ? "" : String.valueOf(cat);
    }

    private boolean matchesCategory(Object hit, String filter) {
        if ("All".equals(filter)) return true;
        String cat = catName(hit).toUpperCase();
        String badge = fs(hit, "badge").toUpperCase();
        String s = cat + " " + badge;
        if ("Gates".equals(filter)) return s.contains("GATE");
        if ("Billing".equals(filter)) return s.contains("BILLING");
        if ("Items".equals(filter)) return s.contains("MODEL") || s.contains("PREFS") || s.contains("CUSTOM")
                || s.contains("ITEM");
        if ("Native .so".equals(filter)) return false;
        if ("Signature".equals(filter)) return s.contains("SIGNATURE");
        return true;
    }

    private void buildChips() {
        chipsRow.removeAllViews();
        List<Object> all = hitList();
        int gates = 0, billing = 0, items = 0, nativeN = nativeCount(report);
        for (Object h : all) {
            String c = catName(h).toUpperCase();
            if (c.contains("GATE")) gates++;
            else if (c.contains("BILLING")) billing++;
            else items++;
        }
        String[] names = {"All", "Gates", "Billing", "Items", "Native .so"};
        int[] counts = {all.size(), gates, billing, items, nativeN};
        for (int i = 0; i < names.length; i++) {
            final String name = names[i];
            TextView chip = pill(name + " (" + counts[i] + ")");
            chip.setTextSize(12);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            boolean sel = name.equals(categoryFilter);
            chip.setTextColor(sel ? Theme.color(this, R.attr.cAccent) : Theme.color(this, R.attr.cText2));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = dp(5);
            chipsRow.addView(chip, cp);
            chip.setOnClickListener(v -> {
                categoryFilter = name;
                buildChips();
                renderCards();
            });
        }
    }

    private void renderCards() {
        cardsBox.removeAllViews();
        if (report == null) return;

        // summary line
        TextView sum = new TextView(this);
        StringBuilder sb = new StringBuilder();
        sb.append(report.targetLabel != null ? report.targetLabel : currentLabel);
        sb.append(" · ").append(report.dexCount).append(" DEX · ").append(report.soCount).append(" SO");
        if (report.packageName != null) sb.append(" · ").append(report.packageName);
        sum.setText(sb.toString());
        sum.setTextSize(12);
        sum.setTextColor(Theme.color(this, R.attr.cText2));
        sum.setPadding(dp(2), dp(2), dp(2), dp(6));
        cardsBox.addView(sum);

        String kw = etKeyword.getText() == null ? "" : etKeyword.getText().toString().trim().toLowerCase();
        String flt = etFilter.getText() == null ? "" : etFilter.getText().toString().trim().toLowerCase();

        int shown = 0, selected = 0, total = 0;
        for (Object h : hitList()) {
            if (!matchesCategory(h, categoryFilter)) continue;
            total++;
            if (fb(h, "autoChecked")) selected++;
            String hay = (fs(h, "title") + " " + fs(h, "classDesc") + " " + fs(h, "reason") + " "
                    + fs(h, "badge")).toLowerCase();
            if (kw.length() > 0 && !hay.contains(kw)) continue;
            if (flt.length() > 0 && !hay.contains(flt)) continue;
            cardsBox.addView(buildCard(h));
            shown++;
            if (shown >= 300) break;
        }

        tvSelInfo.setText(categoryFilter + " · " + selected + "/" + total + " selected");
        btnPatch.setText("Patch APK (" + selected + ")");
        btnPatch.setTextColor(selected > 0 ? Theme.color(this, R.attr.cAccent) : Theme.color(this, R.attr.cText2));
        btnCheckAll.setText("Check all (" + total + ")");

        if (shown == 0) {
            TextView none = new TextView(this);
            none.setText("No results");
            none.setTextSize(13);
            none.setTextColor(Theme.color(this, R.attr.cText2));
            none.setPadding(dp(2), dp(16), dp(2), dp(2));
            cardsBox.addView(none);
        }
    }

    private View buildCard(final Object h) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card_lavender);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = dp(8);
        card.setLayoutParams(cp);

        // top row: badge + select button
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(this);
        badge.setText(fs(h, "badge"));
        badge.setTextSize(11);
        badge.setTextColor(Theme.color(this, R.attr.cAccent));
        top.addView(badge, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        final boolean checked = fb(h, "autoChecked");
        final TextView sel = new TextView(this);
        sel.setText(checked ? "✓ Selected" : "+ Select");
        sel.setTextSize(11);
        sel.setTextColor(checked ? Theme.color(this, R.attr.cGreen) : Theme.color(this, R.attr.cText));
        sel.setBackgroundResource(R.drawable.bg_pill_lavender);
        sel.setPadding(dp(10), dp(5), dp(10), dp(5));
        sel.setClickable(true);
        top.addView(sel);
        card.addView(top);

        // title
        TextView title = new TextView(this);
        title.setText(fs(h, "title"));
        title.setTextSize(15);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(Theme.color(this, R.attr.cText));
        title.setPadding(0, dp(6), 0, dp(2));
        card.addView(title);

        // dex · class
        TextView sub = new TextView(this);
        sub.setText(fs(h, "dexName") + "  ·  " + fs(h, "classDesc"));
        sub.setTextSize(11);
        sub.setTextColor(Theme.color(this, R.attr.cText2));
        card.addView(sub);

        // reason
        String reason = fs(h, "reason");
        if (reason.length() > 0) {
            TextView tvReason = new TextView(this);
            tvReason.setText(reason);
            tvReason.setTextSize(12);
            tvReason.setTextColor(Theme.color(this, R.attr.cText));
            tvReason.setPadding(0, dp(4), 0, 0);
            card.addView(tvReason);
        }

        // patch hint
        String hint = fs(h, "patchHint");
        if (hint.length() > 0) {
            TextView tvHint = new TextView(this);
            tvHint.setText(hint);
            tvHint.setTextSize(12);
            tvHint.setTextColor(Theme.color(this, R.attr.cGreen));
            tvHint.setBackgroundResource(R.drawable.bg_pill_lavender);
            tvHint.setPadding(dp(10), dp(6), dp(10), dp(6));
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            hp.topMargin = dp(6);
            card.addView(tvHint, hp);
        }

        if (detailed) {
            String smali = fs(h, "smaliPreview");
            if (smali.length() > 0) {
                TextView tvSm = new TextView(this);
                tvSm.setText(smali);
                tvSm.setTextSize(10);
                tvSm.setTypeface(Typeface.MONOSPACE);
                tvSm.setTextColor(Theme.color(this, R.attr.cText2));
                tvSm.setPadding(0, dp(6), 0, 0);
                card.addView(tvSm);
            }
        }

        sel.setOnClickListener(v -> {
            boolean now = !fb(h, "autoChecked");
            setBool(h, "autoChecked", now);
            Object recommended = f(h, "recommendedAction");
            setObj(h, "selectedAction", now ? recommended : null);
            renderCards();
        });
        return card;
    }

    private void autoSelect() {
        if (report == null) return;
        for (Object h : hitList()) {
            if (fb(h, "patchSupported") || f(h, "recommendedAction") != null) {
                setBool(h, "autoChecked", true);
                setObj(h, "selectedAction", f(h, "recommendedAction"));
            }
        }
        renderCards();
    }

    private void checkAll() {
        if (report == null) return;
        for (Object h : hitList()) {
            if (!matchesCategory(h, categoryFilter)) continue;
            setBool(h, "autoChecked", true);
            setObj(h, "selectedAction", f(h, "recommendedAction"));
        }
        renderCards();
    }

    // ---------- report / signature / history ----------

    private void showReport() {
        if (report == null) {
            Toast.makeText(this, "Run an analysis first", Toast.LENGTH_LONG).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Package: ").append(report.packageName).append('\n');
        sb.append("Target: ").append(report.targetLabel).append('\n');
        sb.append("Dex: ").append(report.dexCount).append("   .so: ").append(report.soCount).append('\n');
        sb.append("Billing permission: ").append(report.hasBillingPermission).append('\n');
        sb.append("Hits: ").append(hitsCount(report)).append("   native: ").append(nativeCount(report)).append("\n\n");
        for (Object h : hitList()) {
            sb.append(fs(h, "badge")).append("  ").append(fs(h, "title")).append("   (")
                    .append(fs(h, "dexName")).append(")\n");
        }
        reportText = sb.toString();
        new AlertDialog.Builder(this)
                .setTitle("Report")
                .setMessage(reportText)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy", (d, w) -> copyText("smali report", reportText))
                .show();
    }

    private void showSignature() {
        if (report == null) {
            Toast.makeText(this, "Run an analysis first", Toast.LENGTH_LONG).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        try {
            Object sig = f(report, "signatureReport");
            sb.append(sig != null ? String.valueOf(sig) : "no signature report");
        } catch (Throwable t) {
            sb.append("signature: ").append(t);
        }
        new AlertDialog.Builder(this)
                .setTitle("Signature")
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private void showHistory() {
        File root = new File(Environment.getExternalStorageDirectory(), "sivalabs/pairip");
        StringBuilder sb = new StringBuilder();
        File[] dirs = root.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (!d.isDirectory()) continue;
                File[] files = d.listFiles();
                if (files == null) continue;
                for (File f : files) {
                    if (f.getName().endsWith("_patched.apk") || f.getName().endsWith("_smalifox.apk")
                            || f.getName().endsWith("_merged.apk")) {
                        sb.append(d.getName()).append("  ·  ").append(f.getName()).append('\n');
                    }
                }
            }
        }
        if (sb.length() == 0) sb.append("No patched files yet");
        new AlertDialog.Builder(this)
                .setTitle("History")
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private void copyText(String label, String text) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    // ---------- patch ----------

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
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        tvStatus.setText("Patching ...");
        AppLog.log(this, "smali patch " + name);
        executor.execute(() -> {
            try {
                ApkAnalyzerEngine.PatchResult r = ApkAnalyzerEngine.patchAndExport(this, currentFiles, report, out,
                        status -> mainHandler.post(() -> tvStatus.setText(status)));
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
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
                mainHandler.post(() -> {
                    progress.setVisibility(View.GONE);
                    tvStatus.setText("Patch error: " + t);
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
