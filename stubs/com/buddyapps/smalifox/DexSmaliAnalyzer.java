package com.buddyapps.smalifox;
public class DexSmaliAnalyzer {
    public static class Options {
        public boolean detectPremium, bypassPlayStore, removeAds;
        public Options(boolean detectPremium, boolean bypassPlayStore, boolean removeAds) {}
    }
    public static class Hit {
        public String badge, classDesc, dexName, apkSource;
        public int callerCount;
    }
}
