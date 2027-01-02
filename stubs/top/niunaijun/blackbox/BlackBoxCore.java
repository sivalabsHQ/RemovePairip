package top.niunaijun.blackbox;
import android.content.Context;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.entity.pm.InstallResult;
public class BlackBoxCore {
    public static BlackBoxCore get() { return null; }
    public void doAttachBaseContext(Context context, ClientConfiguration config) {}
    public void doCreate() {}
    public boolean isInstalled(String pkg, int userId) { return false; }
    public InstallResult installPackageAsUser(android.net.Uri uri, int userId) { return null; }
    public InstallResult installPackageAsUser(java.io.File apk, int userId) { return null; }
    public InstallResult installPackageAsUser(String pkg, int userId) { return null; }
    public void uninstallPackageAsUser(String pkg, int userId) {}
    public boolean launchApk(String pkg, int userId) { return false; }
    public static top.niunaijun.blackbox.fake.frameworks.BPackageManager getBPackageManager() { return null; }
    public void startActivity(android.content.Intent intent, int userId) {}
    public void stopPackage(String pkg, int userId) {}
    public void addAppLifecycleCallback(top.niunaijun.blackbox.app.configuration.AppLifecycleCallback callback) {}
    public java.util.List<top.niunaijun.blackbox.app.configuration.AppLifecycleCallback> getAppLifecycleCallbacks() { return null; }
}
