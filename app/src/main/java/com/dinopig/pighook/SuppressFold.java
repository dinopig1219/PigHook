package com.dinopig.pighook;

import android.app.NotificationManager;
import android.content.Context;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModule;

final class SuppressFold {

    private static final String TAG = "PigHook";

    private static final String NAME = "SuppressFold: ";

    private static final String CLS_FOLD_COORDINATOR =
            "com.android.systemui.statusbar.notification.collection.coordinator.FoldCoordinator";

    private static final String ENTRANCE_TAG = "UNIMPORTANT";

    private static final String[][] TARGETS = {
            {
                    "com.miui.systemui.notification.MiuiBaseNotifUtil",
                    "shouldSuppressFold",
            },
            {
                    "com.android.systemui.statusbar.notification.utils.NotificationUtil",
                    "shouldIgnoreEntry",
            },
    };

    private static final List<HookHandle> HANDLES = new ArrayList<>();

    private static volatile XposedModule module;

    private static volatile ClassLoader classLoader;

    private static volatile FeatureSwitches features;

    private SuppressFold() {
    }

    static void install(XposedModule xposedModule, ClassLoader loader, FeatureSwitches switches) {
        module = xposedModule;
        classLoader = loader;
        features = switches;

        switches.addListener(SuppressFold::sync);

        sync();
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (switches == null) {
            return;
        }

        if (switches.isSuppressFoldEnabled()) {
            if (HANDLES.isEmpty()) {
                hook();
            }
        } else {
            for (HookHandle handle : HANDLES) {
                try {
                    handle.unhook();
                } catch (Throwable ignored) {
                }
            }

            HANDLES.clear();
        }
    }

    private static void hook() {
        XposedModule m = module;
        ClassLoader loader = classLoader;

        if (m == null || loader == null) {
            return;
        }

        for (String[] target : TARGETS) {
            Class<?> clazz = findClass(target[0], loader);

            if (clazz == null) {
                log(m, Log.WARN, "class not found: " + target[0]);
                continue;
            }

            Method method = findBooleanMethod(clazz, target[1]);

            if (method == null) {
                log(m, Log.WARN, "method not found: " + target[0] + "#" + target[1]);
                continue;
            }

            try {
                HANDLES.add(m.hook(method).intercept(chain -> Boolean.TRUE));

                log(m, Log.INFO, "hooked " + target[0] + "#" + target[1]);
            } catch (Throwable t) {
                log(m, Log.WARN, "hook " + target[0] + "#" + target[1] + " failed", t);
            }
        }

        hookFoldCoordinator(m, loader);
    }

    private static void hookFoldCoordinator(XposedModule m, ClassLoader loader) {
        Class<?> clazz = findClass(CLS_FOLD_COORDINATOR, loader);

        if (clazz == null) {
            log(m, Log.WARN, "class not found: " + CLS_FOLD_COORDINATOR);
            return;
        }

        Field contextField = findField(clazz, "context");
        Method attach = findMethod(clazz, "attach");

        if (contextField == null || attach == null) {
            log(m, Log.WARN, "needs "
                    + (contextField == null ? "field context " : "")
                    + (attach == null ? "method attach " : "")
                    + "in " + CLS_FOLD_COORDINATOR);
            return;
        }

        try {
            contextField.setAccessible(true);
        } catch (Throwable ignored) {
        }

        try {
            HANDLES.add(m.hook(attach).intercept(chain -> {
                cancelFolded(m, chain.getThisObject(), contextField);
                return chain.proceed();
            }));

            log(m, Log.INFO, "hooked " + CLS_FOLD_COORDINATOR + ".attach");
        } catch (Throwable t) {
            log(m, Log.WARN, "hook " + CLS_FOLD_COORDINATOR + ".attach failed", t);
        }
    }

    private static void cancelFolded(XposedModule m, Object self, Field contextField) {
        try {
            Object context = contextField.get(self);

            if (!(context instanceof Context)) {
                return;
            }

            NotificationManager manager =
                    ((Context) context).getSystemService(NotificationManager.class);

            if (manager == null) {
                return;
            }

            manager.cancel(ENTRANCE_TAG, ENTRANCE_TAG.hashCode());
            log(m, Log.INFO, "cancelled " + ENTRANCE_TAG);
        } catch (Throwable t) {
            log(m, Log.WARN, "cancel " + ENTRANCE_TAG + " failed", t);
        }
    }

    private static Method findBooleanMethod(Class<?> clazz, String name) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!name.equals(method.getName())) {
                    continue;
                }

                Class<?> returnType = method.getReturnType();

                if (returnType == boolean.class || returnType == Boolean.class) {
                    return method;
                }
            }
        }

        return null;
    }

    private static Field findField(Class<?> clazz, String name) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (name.equals(field.getName())) {
                    return field;
                }
            }
        }

        return null;
    }

    private static Method findMethod(Class<?> clazz, String name) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (name.equals(method.getName())) {
                    return method;
                }
            }
        }

        return null;
    }

    private static Class<?> findClass(String name, ClassLoader classLoader) {
        try {
            return Class.forName(name, false, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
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
