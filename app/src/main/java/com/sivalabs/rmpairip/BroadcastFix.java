package com.sivalabs.rmpairip;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

import top.niunaijun.blackbox.fake.hook.HookManager;
import top.niunaijun.blackbox.fake.hook.MethodHook;

/**
 * GMS in the container calls sendBroadcastAsUser(..., user = -1). BlackBox's
 * IActivityManagerProxy$BroadcastIntent passes that straight to the real service, which throws
 *   SecurityException: broadcast ... asks to run as user -1 ... requires INTERACT_ACROSS_USERS
 * (wrapped in UndeclaredThrowableException) and kills the process.
 * We retry the call with user 0 (the current user) and fall back to 0 if it still fails.
 */
public final class BroadcastFix {

    private static final String[] METHODS = {
            "broadcastIntentWithFeature",
            "broadcastIntent"
    };

    private BroadcastFix() {}

    public static void install() {
        try {
            HookManager hm = HookManager.get();
            if (hm == null) return;
            //noinspection JavaReflectionMemberAccess -- mInjectors exists in the prebuilt HookManager dex
            Field f = HookManager.class.getDeclaredField("mInjectors");
            f.setAccessible(true);
            Object mapObj = f.get(hm);
            if (!(mapObj instanceof Map<?, ?> injectors)) return;
            for (Object v : injectors.values()) {
                if (v == null) continue;
                if (!v.getClass().getName().endsWith("IActivityManagerProxy")) continue;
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
        Class<?> current = c;
        while (current != null) {
            try {
                return current.getDeclaredMethod("addMethodHook", String.class, MethodHook.class);
            } catch (NoSuchMethodException e) {
                current = current.getSuperclass();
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
                // retry as user 0 (the userId is the last argument of broadcastIntent*)
                try {
                    if (args != null && args.length > 0 && args[args.length - 1] instanceof Integer) {
                        Object[] copy = args.clone();
                        copy[copy.length - 1] = 0;
                        return method.invoke(base, copy);
                    }
                } catch (Throwable ignored) {
                }
                return 0;
            }
        }
    }
}
