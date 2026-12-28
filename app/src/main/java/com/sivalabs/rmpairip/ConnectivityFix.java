package com.sivalabs.rmpairip;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.hook.MethodHook;

/**
 * Android 14+/16 fix: BlackBox's IConnectivityManagerProxy forwards getNetworkInfoForUid()
 * to the real service, which throws SecurityException (needs NETWORK_STACK).
 * We wrap the hooked methods so a failure returns a fallback NetworkInfo instead of crashing.
 */
public final class ConnectivityFix {

    private static final String[] METHODS = {
            "getNetworkInfoForUid",
            "getActiveNetworkInfoForUid",
            "getNetworkInfo",
            "getActiveNetworkInfo"
    };

    private ConnectivityFix() {}

    public static void install() {
        try {
            HookManager hm = HookManager.get();
            if (hm == null) return;
            Field f = HookManager.class.getDeclaredField("mInjectors");
            f.setAccessible(true);
            Object mapObj = f.get(hm);
            if (!(mapObj instanceof Map)) return;
            Map<?, ?> injectors = (Map<?, ?>) mapObj;
            for (Object v : injectors.values()) {
                if (v == null) continue;
                if (!v.getClass().getName().endsWith("IConnectivityManagerProxy")) continue;
                for (String name : METHODS) addHook(v, name);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void addHook(Object proxy, String methodName) {
        try {
            Method m = findAddMethodHook(proxy.getClass());
            if (m == null) return;
            m.setAccessible(true);
            m.invoke(proxy, methodName, new SafeHook(methodName));
        } catch (Throwable ignored) {
        }
    }

    private static Method findAddMethodHook(Class<?> c) {
        while (c != null) {
            try {
                return c.getDeclaredMethod("addMethodHook", String.class, MethodHook.class);
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    static final class SafeHook extends MethodHook {
        private final String name;

        SafeHook(String name) {
            this.name = name;
        }

        @Override
        protected String getMethodName() {
            return name;
        }

        @Override
        protected Object hook(Object base, Method method, Object[] args) {
            try {
                return method.invoke(base, args);
            } catch (Throwable t) {
                return fallbackNetworkInfo();
            }
        }
    }

    private static Object fallbackNetworkInfo() {
        try {
            Class<?> ni = Class.forName("android.net.NetworkInfo");
            return ni.getConstructor(int.class, int.class, String.class, String.class)
                    .newInstance(1, 0, "WIFI", "");
        } catch (Throwable t) {
            return null;
        }
    }
}
