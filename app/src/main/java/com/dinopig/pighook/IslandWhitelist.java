package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import dalvik.system.BaseDexClassLoader;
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

    private static final List<ClassLoader> LOADERS = new CopyOnWriteArrayList<>();

    private static volatile XposedModule module;

    private static volatile FeatureSwitches features;

    private static volatile boolean signatureHooked;

    private static volatile boolean showFocusHooked;

    private static volatile boolean customFocusHooked;

    private static volatile boolean mediaHooked;

    private IslandWhitelist() {
    }

    static void install(XposedModule xposedModule, ClassLoader loader, FeatureSwitches switches) {
        module = xposedModule;
        features = switches;

        if (loader != null) {
            LOADERS.add(loader);
        }

        switches.addListener(IslandWhitelist::sync);

        hookClassLoaderConstructors(xposedModule);

        sync();
    }

    private static void hookClassLoaderConstructors(XposedModule m) {
        try {
            for (Constructor<?> constructor : BaseDexClassLoader.class.getDeclaredConstructors()) {
                m.hook(constructor).intercept(chain -> {
                    Object result = chain.proceed();
                    Object self = chain.getThisObject();

                    if (self instanceof ClassLoader) {
                        LOADERS.add((ClassLoader) self);
                        sync();
                    }

                    return result;
                });
            }
        } catch (Throwable t) {
            log(m, Log.WARN, "hook classloader constructors failed", t);
        }
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (switches == null) {
            return;
        }

        if (switches.isIslandWhitelistEnabled()) {
            if (!signatureHooked || !showFocusHooked || !customFocusHooked) {
                hookNotifWhitelist();
            }
        } else if (!NOTIF_HANDLES.isEmpty() || signatureHooked || showFocusHooked || customFocusHooked) {
            unhook(NOTIF_HANDLES);
            signatureHooked = false;
            showFocusHooked = false;
            customFocusHooked = false;
        }

        if (switches.isIslandMediaWhitelistEnabled()) {
            if (!mediaHooked) {
                hookMediaWhitelist();
            }
        } else if (!MEDIA_HANDLES.isEmpty() || mediaHooked) {
            unhook(MEDIA_HANDLES);
            mediaHooked = false;
        }
    }

    private static void hookNotifWhitelist() {
        XposedModule m = module;

        if (m == null) {
            return;
        }

        for (ClassLoader loader : LOADERS) {
            if (!signatureHooked) {
                Class<?> checker = findClass(CLS_SIGNATURE_CHECKER, loader);

                if (checker != null) {
                    signatureHooked = hookReturnTrue(
                            m,
                            checker,
                            "checkSignatures",
                            new Class<?>[]{String.class},
                            NOTIF_HANDLES
                    );
                }
            }

            if (!showFocusHooked || !customFocusHooked) {
                Class<?> manager = findClass(CLS_SETTINGS_MANAGER, loader);

                if (manager != null) {
                    if (!showFocusHooked) {
                        showFocusHooked = hookReturnTrue(
                                m,
                                manager,
                                "canShowFocus",
                                null,
                                NOTIF_HANDLES
                        );
                    }

                    if (!customFocusHooked) {
                        customFocusHooked = hookReturnTrue(
                                m,
                                manager,
                                "canCustomFocus",
                                null,
                                NOTIF_HANDLES
                        );
                    }
                }
            }

            if (signatureHooked && showFocusHooked && customFocusHooked) {
                return;
            }
        }

        if (!signatureHooked) {
            log(m, Log.WARN, "class not found: " + CLS_SIGNATURE_CHECKER);
        }

        if (!showFocusHooked || !customFocusHooked) {
            log(m, Log.WARN, "class not found: " + CLS_SETTINGS_MANAGER);
        }
    }

    private static void hookMediaWhitelist() {
        XposedModule m = module;

        if (m == null) {
            return;
        }

        for (ClassLoader loader : LOADERS) {
            Class<?> manager = findClass(CLS_SETTINGS_MANAGER, loader);

            if (manager == null) {
                continue;
            }

            Method target = findPlainMethod(manager, "mediaIslandSupportMiniWindow");

            if (target == null) {
                continue;
            }

            try {
                MEDIA_HANDLES.add(m.hook(target).intercept(chain -> Boolean.TRUE));
                mediaHooked = true;

                log(m, Log.INFO, "hooked " + CLS_SETTINGS_MANAGER + ".mediaIslandSupportMiniWindow");

                return;
            } catch (Throwable t) {
                log(m, Log.ERROR, "hook " + CLS_SETTINGS_MANAGER
                        + ".mediaIslandSupportMiniWindow failed", t);
            }
        }

        log(m, Log.WARN, "class not found: " + CLS_SETTINGS_MANAGER);
    }

    private static boolean hookReturnTrue(
            XposedModule m,
            Class<?> clazz,
            String methodName,
            Class<?>[] parameters,
            List<HookHandle> handles
    ) {
        Method target = findMethod(clazz, methodName, parameters);

        if (target == null) {
            log(m, Log.WARN, "method not found: " + clazz.getName() + "." + methodName);
            return false;
        }

        try {
            handles.add(m.hook(target).intercept(chain -> Boolean.TRUE));

            log(m, Log.INFO, "hooked " + clazz.getName() + "." + methodName);

            return true;
        } catch (Throwable t) {
            log(m, Log.ERROR, "hook " + clazz.getName() + "." + methodName + " failed", t);
            return false;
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
