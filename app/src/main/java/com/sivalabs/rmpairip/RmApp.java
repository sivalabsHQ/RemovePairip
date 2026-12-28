package com.sivalabs.rmpairip;

import com.pairip.dumper.BoxApplication;

/** Application: dumper's BoxApplication (BlackBox init + dump hook) + Android 14/16 connectivity fix. */
public class RmApp extends BoxApplication {

    @Override
    public void onCreate() {
        super.onCreate();
        ConnectivityFix.install();
    }
}
