package com.dinopig.pighook;

import android.app.NotificationManager;
import android.content.Context;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

final class SuppressFold {

    private static final String TAG = "PigHook";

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

    private SuppressFold() {
    }

    static void install(XposedModule module, ClassLoader classLoader, FeatureSwitches features) {
        if (classLoader == null) {
            return;
        }

        for (String[] target : TARGETS) {
            Class<?> clazz = findClass(target[0], classLoader);

            if (clazz == null) {
                module.log(Log.WARN, TAG, "suppress fold class not found: " + target[0]);
                continue;
            }

            int hooked = 0;

            for (Method method : clazz.getDeclaredMethods()) {
                if (!target[1].equals(method.getName())) {
                    continue;
                }

                Class<?> returnType = method.getReturnType();

                if (returnType != boolean.class && returnType != Boolean.class) {
                    continue;
                }

                try {
                    module.hook(method).intercept(chain -> {
                        if (features.isSuppressFoldEnabled()) {
                            return Boolean.TRUE;
                        }

                        return chain.proceed();
                    });

                    hooked++;
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "hook " + target[0]
                            + "#" + target[1] + " failed", t);
                }
            }

            module.log(hooked > 0 ? Log.INFO : Log.WARN, TAG, "hooked " + hooked
                    + " suppress fold targets in " + target[0]);
        }

        hookFoldCoordinator(module, classLoader, features);
    }

    private static void hookFoldCoordinator(
            XposedModule module,
            ClassLoader classLoader,
            FeatureSwitches features
    ) {
        Class<?> clazz = findClass(CLS_FOLD_COORDINATOR, classLoader);

        if (clazz == null) {
            module.log(Log.WARN, TAG, "suppress fold class not found: " + CLS_FOLD_COORDINATOR);
            return;
        }

        Field contextField = findField(clazz, "context");
        Method attach = findMethod(clazz, "attach");

        if (contextField == null || attach == null) {
            module.log(Log.WARN, TAG, "suppress fold needs "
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
            module.hook(attach).intercept(chain -> {
                if (features.isSuppressFoldEnabled()) {
                    cancelFolded(module, chain.getThisObject(), contextField);
                }

                return chain.proceed();
            });

            module.log(Log.INFO, TAG, "hooked " + CLS_FOLD_COORDINATOR + ".attach");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook " + CLS_FOLD_COORDINATOR + ".attach failed", t);
        }
    }

    private static void cancelFolded(XposedModule module, Object self, Field contextField) {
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
            module.log(Log.INFO, TAG, "cancelled folded notification " + ENTRANCE_TAG);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "cancel folded notification failed", t);
        }
    }

    private static Field findField(Class<?> clazz, String name) {
        Class<?> type = clazz;

        while (type != null) {
            try {
                return type.getDeclaredField(name);
            } catch (Throwable ignored) {
                type = type.getSuperclass();
            }
        }

        return null;
    }

    private static Method findMethod(Class<?> clazz, String name) {
        Class<?> type = clazz;

        while (type != null) {
            for (Method method : type.getDeclaredMethods()) {
                if (name.equals(method.getName())) {
                    return method;
                }
            }

            type = type.getSuperclass();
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
}
