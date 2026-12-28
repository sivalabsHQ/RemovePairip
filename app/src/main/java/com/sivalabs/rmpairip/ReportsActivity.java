package com.sivalabs.rmpairip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Screen displaying saved read-only JSON inspection reports in soft lavender cards. */
public class ReportsActivity extends Activity {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<InspectorEngine.SavedReportItem> items = new ArrayList<>();

    private View emptyContainer;
    private ReportsAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reports);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        emptyContainer = findViewById(R.id.emptyContainer);

        ListView listReports = findViewById(R.id.listReports);
        adapter = new ReportsAdapter();
        listReports.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadReports();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void loadReports() {
        executor.execute(() -> {
            List<InspectorEngine.SavedReportItem> loaded = InspectorEngine.listSavedReports(this);
            mainHandler.post(() -> {
                items.clear();
                items.addAll(loaded);
                emptyContainer.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private void copyPath(String path) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Report Path", path));
            Toast.makeText(this, "Report path copied", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete(InspectorEngine.SavedReportItem item) {
        new AlertDialog.Builder(this)
                .setTitle("Delete report?")
                .setMessage("Remove saved report for " + item.appName + "?")
                .setPositiveButton("Delete", (d, w) -> executor.execute(() -> {
                    File dir = item.file.getParentFile();
                    //noinspection ResultOfMethodCallIgnored
                    item.file.delete();
                    if (dir != null && dir.isDirectory()) {
                        //noinspection ResultOfMethodCallIgnored
                        dir.delete();
                    }
                    mainHandler.post(this::loadReports);
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private CharSequence boldPrefix(String label, String value) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(label);
        sb.setSpan(new StyleSpan(Typeface.BOLD), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(value);
        return sb;
    }

    private final class ReportsAdapter extends BaseAdapter {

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
            ViewHolder vh;
            if (convertView == null) {
                convertView = LayoutInflater.from(ReportsActivity.this)
                        .inflate(R.layout.item_report_card, parent, false);
                vh = new ViewHolder(convertView);
                convertView.setTag(vh);
            } else {
                vh = (ViewHolder) convertView.getTag();
            }

            InspectorEngine.SavedReportItem item = items.get(position);
            vh.tvAppName.setText(boldPrefix("App Name : ", item.appName));
            vh.tvPackage.setText("Package : " + item.packageName);
            vh.tvPath.setText("Report Path : " + item.file.getAbsolutePath());

            vh.btnCopyPath.setOnClickListener(v -> copyPath(item.file.getAbsolutePath()));
            vh.btnDelete.setOnClickListener(v -> confirmDelete(item));
            vh.btnView.setOnClickListener(v -> {
                Intent i = new Intent(ReportsActivity.this, ReportDetailActivity.class);
                i.putExtra(ReportDetailActivity.EXTRA_REPORT_PATH, item.file.getAbsolutePath());
                startActivity(i);
            });
            return convertView;
        }
    }

    private static final class ViewHolder {
        final TextView tvAppName;
        final TextView tvPackage;
        final TextView tvPath;
        final View btnCopyPath;
        final View btnDelete;
        final View btnView;

        ViewHolder(View v) {
            tvAppName = v.findViewById(R.id.tvReportAppName);
            tvPackage = v.findViewById(R.id.tvReportPackage);
            tvPath = v.findViewById(R.id.tvReportPath);
            btnCopyPath = v.findViewById(R.id.btnCopyPath);
            btnDelete = v.findViewById(R.id.btnDeleteReport);
            btnView = v.findViewById(R.id.btnViewReport);
        }
    }
}
