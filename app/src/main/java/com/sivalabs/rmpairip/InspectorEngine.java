package com.sivalabs.rmpairip;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Read-only APK metadata, native library DT_NEEDED, permission, and JSON report helper. */
public final class InspectorEngine {

    public static final class NativeLib {
        public final String path;
        public final String abi;
        public final String name;
        public final long sizeBytes;
        public final int bitness;
        public final List<String> needed;

        NativeLib(String path, String abi, String name, long sizeBytes, int bitness, List<String> needed) {
            this.path = path;
            this.abi = abi;
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.bitness = bitness;
            this.needed = needed;
        }
    }

    public static final class DexFileInfo {
        public final String name;
        public final long sizeBytes;

        DexFileInfo(String name, long sizeBytes) {
            this.name = name;
            this.sizeBytes = sizeBytes;
        }
    }

    public static final class ApkReport {
        public String appName = "Unknown";
        public String packageName = "unknown";
        public String versionName = "-";
        public long versionCode = 0;
        public int minSdk = 0;
        public int targetSdk = 0;
        public String sourceLabel = "";
        public long totalSizeBytes = 0;
        public int splitCount = 0;
        public int totalEntries = 0;
        public int assetCount = 0;
        public int resCount = 0;
        public String sha256 = "-";
        public String inspectedAt = "";
        public List<String> abis = new ArrayList<>();
        public List<DexFileInfo> dexFiles = new ArrayList<>();
        public List<NativeLib> nativeLibs = new ArrayList<>();
        public List<String> permissions = new ArrayList<>();
        public boolean hasManifest = false;
        public boolean hasSignatureV1 = false;

        public String toPrettyJson() {
            try {
                JSONObject root = new JSONObject();
                root.put("appName", appName);
                root.put("packageName", packageName);
                root.put("versionName", versionName);
                root.put("versionCode", versionCode);
                root.put("minSdk", minSdk);
                root.put("targetSdk", targetSdk);
                root.put("source", sourceLabel);
                root.put("totalSizeBytes", totalSizeBytes);
                root.put("splitCount", splitCount);
                root.put("totalEntries", totalEntries);
                root.put("assetCount", assetCount);
                root.put("resCount", resCount);
                root.put("sha256", sha256);
                root.put("inspectedAt", inspectedAt);
                root.put("hasManifest", hasManifest);
                root.put("hasV1SignatureMeta", hasSignatureV1);

                JSONArray abiArr = new JSONArray();
                for (String a : abis) abiArr.put(a);
                root.put("abis", abiArr);

                JSONArray dexArr = new JSONArray();
                for (DexFileInfo d : dexFiles) {
                    JSONObject obj = new JSONObject();
                    obj.put("name", d.name);
                    obj.put("sizeBytes", d.sizeBytes);
                    dexArr.put(obj);
                }
                root.put("dexFiles", dexArr);

                JSONArray libsArr = new JSONArray();
                for (NativeLib lib : nativeLibs) {
                    JSONObject obj = new JSONObject();
                    obj.put("path", lib.path);
                    obj.put("abi", lib.abi);
                    obj.put("name", lib.name);
                    obj.put("sizeBytes", lib.sizeBytes);
                    obj.put("bitness", lib.bitness);
                    JSONArray neededArr = new JSONArray();
                    for (String n : lib.needed) neededArr.put(n);
                    obj.put("dtNeeded", neededArr);
                    libsArr.put(obj);
                }
                root.put("nativeLibs", libsArr);

                JSONArray permArr = new JSONArray();
                for (String p : permissions) permArr.put(p);
                root.put("permissions", permArr);

                return root.toString(2);
            } catch (JSONException e) {
                return "{}";
            }
        }
    }

    public static final class SavedReportItem {
        public final String appName;
        public final String packageName;
        public final File file;
        public final long lastModified;

        public SavedReportItem(String appName, String packageName, File file, long lastModified) {
            this.appName = appName;
            this.packageName = packageName;
            this.file = file;
            this.lastModified = lastModified;
        }
    }

    private InspectorEngine() {}

    public static ApkReport inspectInstalledApp(Context context, String packageName) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo pi = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS);
        ApplicationInfo ai = pi.applicationInfo;

        List<File> apkFiles = new ArrayList<>();
        if (ai.sourceDir != null) {
            apkFiles.add(new File(ai.sourceDir));
        }
        if (ai.splitSourceDirs != null) {
            for (String s : ai.splitSourceDirs) {
                if (s != null) apkFiles.add(new File(s));
            }
        }

        CharSequence label = pm.getApplicationLabel(ai);
        String appName = label != null ? label.toString() : packageName;
        return buildReport(appName, pi, ai, apkFiles, "Installed App");
    }

    public static ApkReport inspectApkFile(Context context, File apkFile, String displayName) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo pi = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), PackageManager.GET_PERMISSIONS);
        ApplicationInfo ai = null;
        String appName = displayName != null && !displayName.isEmpty() ? displayName : apkFile.getName();
        if (pi != null && pi.applicationInfo != null) {
            ai = pi.applicationInfo;
            ai.sourceDir = apkFile.getAbsolutePath();
            ai.publicSourceDir = apkFile.getAbsolutePath();
            CharSequence label = pm.getApplicationLabel(ai);
            if (label != null && label.length() > 0) {
                appName = label.toString();
            }
        }
        List<File> files = Collections.singletonList(apkFile);
        return buildReport(appName, pi, ai, files, displayName != null ? displayName : apkFile.getName());
    }

    private static ApkReport buildReport(
            String appName,
            PackageInfo pi,
            ApplicationInfo ai,
            List<File> apkFiles,
            String sourceLabel
    ) throws Exception {
        ApkReport report = new ApkReport();
        report.appName = appName;
        report.sourceLabel = sourceLabel;
        report.splitCount = Math.max(0, apkFiles.size() - 1);
        report.inspectedAt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());

        if (pi != null) {
            report.packageName = pi.packageName != null ? pi.packageName : "unknown";
            report.versionName = pi.versionName != null ? pi.versionName : "-";
            report.versionCode = Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode()
                    : pi.versionCode;
            if (pi.requestedPermissions != null) {
                for (String p : pi.requestedPermissions) {
                    if (p != null) report.permissions.add(p);
                }
                Collections.sort(report.permissions);
            }
        } else {
            report.packageName = sanitizeFileName(sourceLabel);
        }

        if (ai != null) {
            report.targetSdk = ai.targetSdkVersion;
            if (Build.VERSION.SDK_INT >= 24) {
                report.minSdk = ai.minSdkVersion;
            }
        }

        if (!apkFiles.isEmpty() && apkFiles.get(0).exists()) {
            report.sha256 = computeSha256(apkFiles.get(0));
        }

        Set<String> abiSet = new TreeSet<>();
        Set<String> seenLibs = new TreeSet<>();
        Set<String> seenDex = new TreeSet<>();

        for (File apk : apkFiles) {
            if (!apk.exists()) continue;
            report.totalSizeBytes += apk.length();
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    if (e.isDirectory()) continue;
                    String name = e.getName();
                    report.totalEntries++;

                    if ("AndroidManifest.xml".equals(name)) {
                        report.hasManifest = true;
                    } else if (name.startsWith("META-INF/") && (name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC"))) {
                        report.hasSignatureV1 = true;
                    } else if (name.startsWith("assets/")) {
                        report.assetCount++;
                    } else if (name.startsWith("res/")) {
                        report.resCount++;
                    } else if (name.endsWith(".dex") && !name.contains("/")) {
                        String key = apk.getName() + ":" + name;
                        if (seenDex.add(key)) {
                            String label = apkFiles.size() > 1 ? apk.getName() + " / " + name : name;
                            report.dexFiles.add(new DexFileInfo(label, Math.max(0, e.getSize())));
                        }
                    } else if (name.startsWith("lib/") && name.endsWith(".so")) {
                        String[] parts = name.split("/");
                        if (parts.length >= 3) {
                            String abi = parts[1];
                            String libName = parts[parts.length - 1];
                            abiSet.add(abi);
                            if (seenLibs.add(name)) {
                                byte[] bytes = readLimitedBytes(zip, e, 24 * 1024 * 1024);
                                long size = e.getSize() >= 0 ? e.getSize() : (bytes != null ? bytes.length : 0);
                                ElfParser.ElfInfo elf = bytes != null
                                        ? ElfParser.parse(bytes)
                                        : new ElfParser.ElfInfo(false, 0, "", new ArrayList<>());
                                report.nativeLibs.add(new NativeLib(name, abi, libName, size, elf.bitness, elf.needed));
                            }
                        }
                    }
                }
            }
        }

        report.abis.addAll(abiSet);
        Collections.sort(report.dexFiles, (a, b) -> a.name.compareToIgnoreCase(b.name));
        Collections.sort(report.nativeLibs, (a, b) -> a.path.compareToIgnoreCase(b.path));
        return report;
    }

    private static byte[] readLimitedBytes(ZipFile zip, ZipEntry entry, int maxBytes) {
        if (entry.getSize() > maxBytes) {
            return null;
        }
        try (InputStream in = zip.getInputStream(entry);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[32768];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) return null;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String computeSha256(File file) {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "-";
        }
    }

    public static File getReportsRoot(Context context) {
        File ext = context.getExternalFilesDir("reports");
        File root = ext != null ? ext : new File(context.getFilesDir(), "reports");
        if (!root.exists()) {
            //noinspection ResultOfMethodCallIgnored
            root.mkdirs();
        }
        return root;
    }

    public static File saveReport(Context context, ApkReport report) throws IOException {
        String safePkg = sanitizeFileName(report.packageName);
        File dir = new File(getReportsRoot(context), safePkg);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        File out = new File(dir, "report.json");
        writeUtf8(out, report.toPrettyJson());
        return out;
    }

    public static File findReportFile(Context context, String packageName) {
        String safePkg = sanitizeFileName(packageName);
        File f = new File(new File(getReportsRoot(context), safePkg), "report.json");
        return f.exists() ? f : null;
    }

    public static List<SavedReportItem> listSavedReports(Context context) {
        List<SavedReportItem> items = new ArrayList<>();
        File root = getReportsRoot(context);
        File[] dirs = root.listFiles();
        if (dirs == null) return items;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File reportFile = new File(d, "report.json");
            if (!reportFile.exists()) continue;
            try {
                String json = readUtf8(reportFile);
                JSONObject obj = new JSONObject(json);
                String name = obj.optString("appName", d.getName());
                String pkg = obj.optString("packageName", d.getName());
                items.add(new SavedReportItem(name, pkg, reportFile, reportFile.lastModified()));
            } catch (Exception e) {
                items.add(new SavedReportItem(d.getName(), d.getName(), reportFile, reportFile.lastModified()));
            }
        }
        Collections.sort(items, (a, b) -> Long.compare(b.lastModified, a.lastModified));
        return items;
    }

    public static String readUtf8(File file) throws IOException {
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static void writeUtf8(File file, String content) throws IOException {
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static String sanitizeFileName(String s) {
        if (s == null || s.trim().isEmpty()) return "unknown_app";
        return s.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.2f MB", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }
}
