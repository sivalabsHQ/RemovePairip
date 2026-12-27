package com.sivalabs.rmpairip;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SivaLabs RM PairIP
 *  - pick an APK -> PairIP detect + native lib DT_NEEDED report
 *  - pick a donor APK -> replace libs -> save new APK
 */
public class MainActivity extends Activity {

    private static final int REQ_APK = 1;
    private static final int REQ_DONOR = 2;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView out;
    private Button btnDonor;
    private File targetFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = (int) (16 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name) + "  v0.1.0");
        title.setTextSize(20f);
        root.addView(title);

        Button btnPick = new Button(this);
        btnPick.setText("1. Select APK");
        btnPick.setOnClickListener(v -> pickFile(REQ_APK));
        root.addView(btnPick);

        btnDonor = new Button(this);
        btnDonor.setText("2. Replace libs from donor APK");
        btnDonor.setEnabled(false);
        btnDonor.setOnClickListener(v -> pickFile(REQ_DONOR));
        root.addView(btnDonor);

        ScrollView scroll = new ScrollView(this);
        out = new TextView(this);
        out.setText("Pick an APK to analyse.");
        out.setTextSize(13f);
        out.setTypeface(android.graphics.Typeface.MONOSPACE);
        scroll.addView(out);
        root.addView(scroll);

        setContentView(root);
    }

    private void pickFile(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, req);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_APK) {
            run(() -> {
                File f = copyToCache(uri, "target.apk");
                String report = ApkLogic.analyze(f);
                targetFile = f;
                ui.post(() -> {
                    out.setText(report);
                    btnDonor.setEnabled(true);
                });
            });
        } else if (requestCode == REQ_DONOR) {
            run(() -> {
                File donor = copyToCache(uri, "donor.apk");
                File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                String name = targetFile.getName().replace(".apk", "") + "_libs.apk";
                File outFile = new File(dir, name);
                String summary = ApkLogic.patchLibs(targetFile, donor, outFile);
                ui.post(() -> out.setText(summary));
            });
        }
    }

    private void run(Runnable r) {
        io.execute(() -> {
            try {
                r.run();
            } catch (Exception ex) {
                ui.post(() -> out.setText("Error: " + ex));
            }
        });
    }

    private File copyToCache(Uri uri, String name) throws Exception {
        File f = new File(getCacheDir(), name);
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        return f;
    }
}
