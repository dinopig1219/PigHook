package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import dalvik.system.BaseDexClassLoader;
import io.github.libxposed.api.XposedModule;

final class IslandWhitelist {

    private static final String TAG = "PigHook";

    private static final String NAME = "IslandWhitelist: ";

    private static final String CLS_SIGNATURE_CHECKER =
            "miui.systemui.notification.focus.SignatureChecker";
    private static final String CLS_SETTINGS_MANAGER =
            "miui.systemui.notification.NotificationSettingsManager";

    private static final Set<Class<?>> HOOKED =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>()));

    private static volatile boolean signatureHooked;
    private static volatile boolean settingsHooked;

    private IslandWhitelist() {
    }

    static void install(XposedModule module, ClassLoader classLoader, FeatureSwitches features) {
        try {
            tryHook(module, classLoader, features);
            hookClassLoaderConstructors(module, features);
        } catch (Throwable t) {
            log(module, Log.WARN, "install failed", t);
        }
    }

    private static void hookClassLoaderConstructors(XposedModule module, FeatureSwitches features) {
        try {
            for (Constructor<?> constructor : BaseDexClassLoader.class.getDeclaredConstructors()) {
                module.hook(constructor).intercept(chain -> {
                    Object result = chain.proceed();
                    Object self = chain.getThisObject();

                    if (self instanceof ClassLoader && !(signatureHooked && settingsHooked)) {
                        try {
                            tryHook(module, (ClassLoader) self, features);
                        } catch (Throwable ignored) {
                        }
                    }

                    return result;
                });
            }
        } catch (Throwable t) {
            log(module, Log.WARN, "hook classloader constructors failed", t);
        }
    }

    private static void tryHook(
            XposedModule module,
            ClassLoader classLoader,
            FeatureSwitches features
    ) {
        if (classLoader == null) {
            return;
        }

        if (signatureHooked && settingsHooked) {
            return;
        }

        if (!signatureHooked) {
            Class<?> clazz = findClass(CLS_SIGNATURE_CHECKER, classLoader);
            if (clazz != null && HOOKED.add(clazz)) {
                signatureHooked = hookReturnTrue(
                        module,
                        clazz,
                        "checkSignatures",
                        new Class<?>[]{String.class},
                        features
                );
            }
        }

        if (!settingsHooked) {
            Class<?> clazz = findClass(CLS_SETTINGS_MANAGER, classLoader);
            if (clazz != null && HOOKED.add(clazz)) {
                boolean focus = hookReturnTrue(
                        module, clazz, "canShowFocus", null, features
                );
                boolean custom = hookReturnTrue(
                        module, clazz, "canCustomFocus", null, features
                );
                hookMediaMiniWindow(module, clazz, features);
                settingsHooked = focus || custom;
            }
        }
    }

    private static Class<?> findClass(String name, ClassLoader classLoader) {
        try {
            return Class.forName(name, false, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean hookReturnTrue(
            XposedModule module,
            Class<?> clazz,
            String methodName,
            Class<?>[] parameters,
            FeatureSwitches features
    ) {
        Method target = findMethod(clazz, methodName, parameters);

        if (target == null) {
            log(module, Log.WARN, "method not found: " + clazz.getName() + "." + methodName);
            return false;
        }

        try {
            module.hook(target).intercept(chain -> {
                if (!features.isIslandWhitelistEnabled()) {
                    return chain.proceed();
                }

                return Boolean.TRUE;
            });
        } catch (Throwable t) {
            log(module, Log.ERROR, "hook " + clazz.getName() + "." + methodName + " failed", t);
            return false;
        }

        log(module, Log.INFO, "hooked " + clazz.getName() + "." + methodName);

        return true;
    }

    private static void hookMediaMiniWindow(
            XposedModule module,
            Class<?> clazz,
            FeatureSwitches features
    ) {
        Method target = findPlainMethod(clazz, "mediaIslandSupportMiniWindow");

        if (target == null) {
            log(module, Log.WARN,
                    "method not found: " + clazz.getName() + ".mediaIslandSupportMiniWindow");
            return;
        }

        try {
            module.hook(target).intercept(chain -> {
                if (!features.isIslandMediaWhitelistEnabled()) {
                    return chain.proceed();
                }

                return Boolean.TRUE;
            });
        } catch (Throwable t) {
            log(module, Log.ERROR,
                    "hook " + clazz.getName() + ".mediaIslandSupportMiniWindow failed", t);
            return;
        }

        log(module, Log.INFO, "hooked " + clazz.getName() + ".mediaIslandSupportMiniWindow");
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
