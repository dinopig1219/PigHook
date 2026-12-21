package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModule;

final class IslandWhitelist {

    private static final String TAG = "PigHook";

    private static final String NAME = "IslandWhitelist: ";

    private static final String CLS_SIGNATURE_CHECKER =
            "miui.systemui.notification.focus.SignatureChecker";
    private static final String CLS_SETTINGS_MANAGER =
            "miui.systemui.notification.NotificationSettingsManager";

    private static final List<HookHandle> NOTIF_HANDLES = new ArrayList<>();

    private static final List<HookHandle> MEDIA_HANDLES = new ArrayList<>();

    private static volatile XposedModule module;

    private static volatile ClassLoader classLoader;

    private static volatile FeatureSwitches features;

    private IslandWhitelist() {
    }

    static void install(XposedModule xposedModule, ClassLoader loader, FeatureSwitches switches) {
        module = xposedModule;
        classLoader = loader;
        features = switches;

        switches.addListener(IslandWhitelist::sync);

        sync();
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (switches == null) {
            return;
        }

        if (switches.isIslandWhitelistEnabled()) {
            if (NOTIF_HANDLES.isEmpty()) {
                hookNotifWhitelist();
            }
        } else {
            unhook(NOTIF_HANDLES);
        }

        if (switches.isIslandMediaWhitelistEnabled()) {
            if (MEDIA_HANDLES.isEmpty()) {
                hookMediaWhitelist();
            }
        } else {
            unhook(MEDIA_HANDLES);
        }
    }

    private static void hookNotifWhitelist() {
        XposedModule m = module;
        ClassLoader loader = classLoader;

        if (m == null || loader == null) {
            return;
        }

        Class<?> checker = findClass(CLS_SIGNATURE_CHECKER, loader);

        if (checker == null) {
            log(m, Log.WARN, "class not found: " + CLS_SIGNATURE_CHECKER);
        } else {
            hookReturnTrue(
                    m,
                    checker,
                    "checkSignatures",
                    new Class<?>[]{String.class},
                    NOTIF_HANDLES
            );
        }

        Class<?> manager = findClass(CLS_SETTINGS_MANAGER, loader);

        if (manager == null) {
            log(m, Log.WARN, "class not found: " + CLS_SETTINGS_MANAGER);
            return;
        }

        hookReturnTrue(m, manager, "canShowFocus", null, NOTIF_HANDLES);
        hookReturnTrue(m, manager, "canCustomFocus", null, NOTIF_HANDLES);
    }

    private static void hookMediaWhitelist() {
        XposedModule m = module;
        ClassLoader loader = classLoader;

        if (m == null || loader == null) {
            return;
        }

        Class<?> manager = findClass(CLS_SETTINGS_MANAGER, loader);

        if (manager == null) {
            log(m, Log.WARN, "class not found: " + CLS_SETTINGS_MANAGER);
            return;
        }

        Method target = findPlainMethod(manager, "mediaIslandSupportMiniWindow");

        if (target == null) {
            log(m, Log.WARN, "method not found: " + CLS_SETTINGS_MANAGER + ".mediaIslandSupportMiniWindow");
            return;
        }

        try {
            MEDIA_HANDLES.add(m.hook(target).intercept(chain -> Boolean.TRUE));

            log(m, Log.INFO, "hooked " + CLS_SETTINGS_MANAGER + ".mediaIslandSupportMiniWindow");
        } catch (Throwable t) {
            log(m, Log.ERROR, "hook " + CLS_SETTINGS_MANAGER + ".mediaIslandSupportMiniWindow failed", t);
        }
    }

    private static void hookReturnTrue(
            XposedModule m,
            Class<?> clazz,
            String methodName,
            Class<?>[] parameters,
            List<HookHandle> handles
    ) {
        Method target = findMethod(clazz, methodName, parameters);

        if (target == null) {
            log(m, Log.WARN, "method not found: " + clazz.getName() + "." + methodName);
            return;
        }

        try {
            handles.add(m.hook(target).intercept(chain -> Boolean.TRUE));

            log(m, Log.INFO, "hooked " + clazz.getName() + "." + methodName);
        } catch (Throwable t) {
            log(m, Log.ERROR, "hook " + clazz.getName() + "." + methodName + " failed", t);
        }
    }

    private static void unhook(List<HookHandle> handles) {
        for (HookHandle handle : handles) {
            try {
                handle.unhook();
            } catch (Throwable ignored) {
            }
        }

        handles.clear();
    }

    private static Class<?> findClass(String name, ClassLoader classLoader) {
        try {
            return Class.forName(name, false, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findPlainMethod(Class<?> clazz, String methodName) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (methodName.equals(method.getName())) {
                    return method;
                }
            }
        }

        return null;
    }

    private static Method findMethod(Class<?> clazz, String methodName, Class<?>[] parameters) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!methodName.equals(method.getName())) {
                    continue;
                }

                Class<?> returnType = method.getReturnType();

                if (returnType != boolean.class && returnType != Boolean.class) {
                    continue;
                }

                if (parameters != null && !Arrays.equals(method.getParameterTypes(), parameters)) {
                    continue;
                }

                return method;
            }
        }

        return null;
    }

    private static void log(XposedModule module, int priority, String message) {
        log(module, priority, message, null);
    }

    private static void log(XposedModule module, int priority, String message, Throwable t) {
        if (t == null) {
            module.log(priority, TAG, NAME + message);
        } else {
            module.log(priority, TAG, NAME + message, t);
        }
    }
}
