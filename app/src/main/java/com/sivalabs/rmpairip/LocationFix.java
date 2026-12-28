package com.sivalabs.rmpairip;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.hook.MethodHook;

/**
 * BlackBox's ILocationManagerProxy throws an UndeclaredThrowableException for
 * LocationManager.getLastLocation()/getLastKnownLocation() on newer Android (GMS calls it in a
 * background thread and the whole process dies).
 * We wrap those methods so any failure returns null instead of throwing.
 */
public final class LocationFix {

    private static final String[] METHODS = {
            "getLastLocation",
            "getLastLocationWithPermission",
            "getLastKnownLocation",
            "getCurrentLocation",
            "requestLocationUpdates",
            "removeUpdates",
            "registerLocationListener",
            "unregisterLocationListener",
            "getProviders",
            "isProviderEnabled"
    };

    private LocationFix() {}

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
                if (!v.getClass().getName().endsWith("ILocationManagerProxy")) continue;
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
                return null;
            }
        }
    }
}
