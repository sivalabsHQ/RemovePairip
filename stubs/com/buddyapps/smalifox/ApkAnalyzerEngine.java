package com.buddyapps.smalifox;
import java.io.File;
import java.util.List;

public class ApkAnalyzerEngine {
    public interface ProgressCallback { void onStatus(String status); }

    public static class AnalysisReport {
        public String packageName, targetLabel;
        public int dexCount, soCount;
        public boolean hasBillingPermission, isSplitBundle, enableSigKiller;
        public List hits, nativeHits, signatureChecks;
    }

    public static class PatchResult {
        public File outputFile;
        public int patchedMethods, patchedDexCount, patchedSoCount;
        public boolean sigKillerInjected;
        public List appliedLog;
    }

    public static AnalysisReport analyzeFiles(android.content.Context c, List<File> files, String label,
                                              String pkgHint, String[] options,
                                              DexSmaliAnalyzer.Options opts, ProgressCallback cb) { return null; }

    public static PatchResult patchAndExport(android.content.Context c, List<File> files,
                                             AnalysisReport report, File outFile, ProgressCallback cb) { return null; }
}
