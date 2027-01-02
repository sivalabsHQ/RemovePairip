package top.niunaijun.blackbox.app.configuration;

import android.app.Application;
import android.content.Context;

public class AppLifecycleCallback {
    public void beforeCreateApplication(String packageName, String processName, Context context, int userId) {}
    public void beforeApplicationOnCreate(String packageName, String processName, Application application, int userId) {}
    public void afterApplicationOnCreate(String packageName, String processName, Application application, int userId) {}
    public void beforeMainActivityOnCreate(android.app.Activity activity) {}
    public void afterMainActivityOnCreate(android.app.Activity activity) {}
    public void beforeMainApplicationAttach(Application application, Context context) {}
    public void afterMainApplicationAttach(Application application, Context context) {}
    public void beforeMainLaunchApk(String packageName, int userId) {}
}
