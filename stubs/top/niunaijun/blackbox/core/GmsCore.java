package top.niunaijun.blackbox.core;
import top.niunaijun.blackbox.entity.pm.InstallResult;
public class GmsCore {
    public static java.util.Set<String> GOOGLE_SERVICE;
    public static java.util.Set<String> GOOGLE_APP;
    public static boolean isSupportGms() { return false; }
    public static boolean isInstalledGoogleService(int userId) { return false; }
    public static InstallResult installGApps(int userId) { return null; }
    public static InstallResult installPackages(java.util.Set<String> packages, int userId) { return null; }
    public static void uninstallGApps(int userId) {}
}
