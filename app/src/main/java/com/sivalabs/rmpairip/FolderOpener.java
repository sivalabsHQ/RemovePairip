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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * "Open folder" dialog: the folder path (copyable), the apps that can open a folder and, below
 * them, every installed app (so nothing is missing - e.g. MT Manager). Tapping an app opens the
 * folder in it when it can, otherwise it just launches the app.
 */
public final class FolderOpener {

    private FolderOpener() {}

    private static int dp(Activity a, float v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    private static void addRow(Activity a, LinearLayout parent, PackageManager pm, ResolveInfo ri,
                               final Runnable onClick) {
        if (ri.activityInfo == null) return;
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
        row.setOnClickListener(v -> onClick.run());
        parent.addView(row);
    }

    public static void open(final Activity a, String rel) {
        final String path = "/storage/emulated/0/" + rel;
        final Uri dirUri = Uri.parse("content://com.android.externalstorage.documents/document/"
                + Uri.encode("primary:" + rel));

        final Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(dirUri, "vnd.android.document/directory");
        view.putExtra("android.provider.extra.INITIAL_URI", dirUri);
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        final PackageManager pm = a.getPackageManager();
        final List<ResolveInfo> handlers = new ArrayList<>();
        final Set<String> dirKeys = new HashSet<>();
        final Set<String> seenPkg = new HashSet<>();

        // 1. apps that handle a folder document
        try {
            List<ResolveInfo> r = pm.queryIntentActivities(view, 0);
            if (r != null) {
                for (ResolveInfo ri : r) {
                    if (ri.activityInfo == null) continue;
                    dirKeys.add(ri.activityInfo.packageName + "/" + ri.activityInfo.name);
                    if (seenPkg.add(ri.activityInfo.packageName + "/" + ri.activityInfo.name)) {
                        handlers.add(ri);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 2. folder pickers (OPEN_DOCUMENT_TREE), "resource/folder" viewers, generic file pickers
        try {
            List<ResolveInfo> r = pm.queryIntentActivities(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 0);
            addHandlers(handlers, seenPkg, r);
        } catch (Throwable ignored) {
        }
        try {
            Intent folder = new Intent(Intent.ACTION_VIEW);
            folder.setType("resource/folder");
            addHandlers(handlers, seenPkg, pm.queryIntentActivities(folder, 0));
        } catch (Throwable ignored) {
        }
        try {
            Intent get = new Intent(Intent.ACTION_GET_CONTENT);
            get.setType("*/*");
            get.addCategory(Intent.CATEGORY_OPENABLE);
            addHandlers(handlers, seenPkg, pm.queryIntentActivities(get, 0));
        } catch (Throwable ignored) {
        }

        // 3. every launchable app (nothing missing)
        final List<ResolveInfo> allApps = new ArrayList<>();
        try {
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> r = pm.queryIntentActivities(main, 0);
            if (r != null) {
                Set<String> pk = new HashSet<>();
                for (ResolveInfo ri : r) {
                    if (ri.activityInfo == null) continue;
                    if (pk.add(ri.activityInfo.packageName)) allApps.add(ri);
                }
            }
        } catch (Throwable ignored) {
        }
        java.util.Collections.sort(allApps, (x, y) -> String.valueOf(x.loadLabel(pm))
                .compareToIgnoreCase(String.valueOf(y.loadLabel(pm))));

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(a, 20);
        root.setPadding(pad, dp(a, 8), pad, dp(a, 8));
        ScrollView scroll = new ScrollView(a);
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
            final String pkg = ri.activityInfo.packageName;
            final String name = ri.activityInfo.name;
            final boolean isDir = dirKeys.contains(pkg + "/" + name);
            addRow(a, root, pm, ri, () -> openHandler(a, view, pkg, name, isDir, dirUri));
        }

        TextView tvAll = new TextView(a);
        tvAll.setText("All apps");
        tvAll.setTextSize(13);
        tvAll.setTextColor(Theme.color(a, R.attr.cText));
        tvAll.setPadding(0, dp(a, 16), 0, dp(a, 4));
        root.addView(tvAll);

        for (final ResolveInfo ri : allApps) {
            final String pkg = ri.activityInfo.packageName;
            final String name = ri.activityInfo.name;
            addRow(a, root, pm, ri, () -> openHandler(a, view, pkg, name, false, dirUri));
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

    private static void addHandlers(List<ResolveInfo> handlers, Set<String> seen, List<ResolveInfo> r) {
        if (r == null) return;
        for (ResolveInfo ri : r) {
            if (ri.activityInfo == null) continue;
            if (seen.add(ri.activityInfo.packageName + "/" + ri.activityInfo.name)) {
                handlers.add(ri);
            }
        }
    }

    /** Opens the folder in the chosen app, falling back to its launcher activity. */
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
}
