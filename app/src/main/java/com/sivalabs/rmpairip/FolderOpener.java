package com.sivalabs.rmpairip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Opens a folder in the file manager. Shows the system "Open with" chooser when several apps can
 * handle a folder; otherwise lists the installed file manager apps (OPEN_DOCUMENT_TREE handlers).
 */
public final class FolderOpener {

    private FolderOpener() {}

    public static void open(final Activity a, String rel) {
        Uri dirUri = Uri.parse("content://com.android.externalstorage.documents/document/"
                + Uri.encode("primary:" + rel));
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(dirUri, "vnd.android.document/directory");
        view.putExtra("android.provider.extra.INITIAL_URI", dirUri);
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            List<ResolveInfo> handlers = a.getPackageManager().queryIntentActivities(view, 0);
            if (handlers != null && !handlers.isEmpty()) {
                a.startActivity(Intent.createChooser(view, "Open folder with"));
                return;
            }
        } catch (Throwable ignored) {
        }

        // no folder handler: list the installed file manager apps
        try {
            Intent tree = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            final List<ResolveInfo> fms = a.getPackageManager().queryIntentActivities(tree, 0);
            if (fms != null && !fms.isEmpty()) {
                final List<String> labels = new ArrayList<>();
                final List<ResolveInfo> entries = new ArrayList<>();
                for (ResolveInfo ri : fms) {
                    if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                    CharSequence l = ri.loadLabel(a.getPackageManager());
                    labels.add(l != null ? l.toString() : ri.activityInfo.packageName);
                    entries.add(ri);
                }
                if (!labels.isEmpty()) {
                    new AlertDialog.Builder(a)
                            .setTitle("Open folder with")
                            .setItems(labels.toArray(new String[0]), (d, which) -> {
                                try {
                                    ResolveInfo ri = entries.get(which);
                                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                                    i.setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
                                    i.putExtra("android.provider.extra.INITIAL_URI", dirUri);
                                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    a.startActivity(i);
                                } catch (Throwable t) {
                                    Toast.makeText(a, "Open failed: " + t, Toast.LENGTH_LONG).show();
                                }
                            })
                            .setNegativeButton("Close", null)
                            .show();
                    return;
                }
            }
        } catch (Throwable ignored) {
        }

        // last resort: show the path (never the installer)
        new AlertDialog.Builder(a)
                .setTitle("Folder")
                .setMessage("/storage/emulated/0/" + rel)
                .setPositiveButton("Close", null)
                .show();
    }
}
