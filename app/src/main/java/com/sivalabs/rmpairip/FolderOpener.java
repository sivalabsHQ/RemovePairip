package com.sivalabs.rmpairip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * "Open folder" dialog: shows the folder path (copyable) and the apps that can open it
 * (file managers). Tapping an app opens the folder in that app.
 */
public final class FolderOpener {

    private FolderOpener() {}

    private static int dp(Activity a, float v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    /** Opens the folder in the chosen app, falling back to its launcher activity if the URI is refused. */
    private static void openHandler(Activity a, Intent view, String pkg, String name, boolean isDir, Uri dirUri) {
        try {
            Intent i;
            if (isDir) {
                i = new Intent(view);
            } else {
                i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                i.putExtra("android.provider.extra.INITIAL_URI", dirUri);
            }
            i.setClassName(pkg, name);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent launch = a.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                a.startActivity(launch);
                return;
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(a, "Could not open " + pkg, Toast.LENGTH_LONG).show();
    }

    public static void open(final Activity a, String rel) {
        final String path = "/storage/emulated/0/" + rel;
        Uri dirUri = Uri.parse("content://com.android.externalstorage.documents/document/"
                + Uri.encode("primary:" + rel));

        final Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(dirUri, "vnd.android.document/directory");
        view.putExtra("android.provider.extra.INITIAL_URI", dirUri);
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        final PackageManager pm = a.getPackageManager();
        final List<ResolveInfo> handlers = new ArrayList<>();
        final java.util.Set<String> dirHandlers = new java.util.HashSet<>();
        try {
            List<ResolveInfo> r = pm.queryIntentActivities(view, 0);
            if (r != null) {
                for (ResolveInfo ri : r) {
                    if (ri.activityInfo != null) {
                        dirHandlers.add(ri.activityInfo.packageName + "/" + ri.activityInfo.name);
                    }
                }
                handlers.addAll(r);
            }
        } catch (Throwable ignored) {
        }
        // also list the installed file managers (OPEN_DOCUMENT_TREE handlers) not already there
        try {
            List<ResolveInfo> r = pm.queryIntentActivities(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 0);
            if (r != null) {
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (ResolveInfo ri : handlers) {
                    if (ri.activityInfo != null) seen.add(ri.activityInfo.packageName);
                }
                for (ResolveInfo ri : r) {
                    if (ri.activityInfo != null && seen.add(ri.activityInfo.packageName)) handlers.add(ri);
                }
            }
        } catch (Throwable ignored) {
        }

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(a, 20);
        root.setPadding(pad, dp(a, 8), pad, dp(a, 8));
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.addView(root);

        TextView tvPath = new TextView(a);
        tvPath.setText(path);
        tvPath.setTextSize(13);
        tvPath.setTypeface(Typeface.MONOSPACE);
        tvPath.setTextIsSelectable(true);
        tvPath.setTextColor(Theme.color(a, R.attr.cText2));
        root.addView(tvPath);

        TextView tvHint = new TextView(a);
        tvHint.setText("Open folder with");
        tvHint.setTextSize(13);
        tvHint.setTextColor(Theme.color(a, R.attr.cText));
        tvHint.setPadding(0, dp(a, 12), 0, dp(a, 4));
        root.addView(tvHint);

        for (final ResolveInfo ri : handlers) {
            if (ri.activityInfo == null) continue;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(a, 10), 0, dp(a, 10));
            row.setClickable(true);
            try {
                ImageView icon = new ImageView(a);
                icon.setImageDrawable(ri.loadIcon(pm));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(a, 28), dp(a, 28));
                ilp.rightMargin = dp(a, 12);
                row.addView(icon, ilp);
            } catch (Throwable ignored) {
            }
            TextView label = new TextView(a);
            CharSequence l = null;
            try {
                l = ri.loadLabel(pm);
            } catch (Throwable ignored) {
            }
            label.setText(l != null ? l : ri.activityInfo.packageName);
            label.setTextSize(15);
            label.setTextColor(Theme.color(a, R.attr.cText));
            row.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            final String pkg = ri.activityInfo.packageName;
            final String name = ri.activityInfo.name;
            final boolean isDir = dirHandlers.contains(pkg + "/" + name);
            row.setOnClickListener(v -> openHandler(a, view, pkg, name, isDir, dirUri));
            root.addView(row);
        }

        if (handlers.isEmpty()) {
            TextView tvNone = new TextView(a);
            tvNone.setText("No file manager app found - copy the path and open it manually");
            tvNone.setTextSize(13);
            tvNone.setTextColor(Theme.color(a, R.attr.cText2));
            root.addView(tvNone);
        }

        new AlertDialog.Builder(a)
                .setTitle("Open folder")
                .setView(scroll)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy path", (d, w) -> {
                    try {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) a.getSystemService(Activity.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("path", path));
                        Toast.makeText(a, "Path copied", Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                })
                .show();
    }
}
