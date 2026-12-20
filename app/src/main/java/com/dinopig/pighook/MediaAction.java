package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;

import io.github.libxposed.api.XposedModule;

final class MediaAction {

    private static final String TAG = "PigHook";

    private static final String NAME = "MediaAction: ";

    private static final String CLASS_NAME =
            "com.miui.systemui.notification.NotificationSettingsManager";

    private static final String[] FIELD_NAMES = {
            "mHiddenCustomActionsList",
            "mHiddenCustomActionsListLocal",
    };

    private static final String[] METHOD_NAMES = {
            "onCloudDataUpdated",
            "onLocalDataUsed",
    };

    private static volatile boolean reported = false;

    private MediaAction() {
    }

    static void install(XposedModule module, ClassLoader classLoader, FeatureSwitches features) {
        if (classLoader == null) {
            return;
        }

        Class<?> clazz = findClass(classLoader);

        if (clazz == null) {
            log(module, Log.WARN, "class not found: " + CLASS_NAME);
            return;
        }

        Field[] fields = new Field[FIELD_NAMES.length];

        for (int i = 0; i < FIELD_NAMES.length; i++) {
            fields[i] = findField(clazz, FIELD_NAMES[i]);

            if (fields[i] == null) {
                log(module, Log.WARN, "field not found: " + FIELD_NAMES[i]);
            }
        }

        int hooked = 0;

        Constructor<?>[] constructors = clazz.getDeclaredConstructors();

        if (constructors.length > 0) {
            try {
                module.hook(constructors[0]).intercept(chain -> {
                    Object result = chain.proceed();
                    clear(module, features, chain.getThisObject(), fields);
                    return result;
                });

                hooked++;
            } catch (Throwable t) {
                log(module, Log.WARN, "hook constructor failed", t);
            }
        }

        for (String methodName : METHOD_NAMES) {
            Method method = findMethod(clazz, methodName);

            if (method == null) {
                log(module, Log.WARN, "method not found: " + methodName);
                continue;
            }

            try {
                module.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    clear(module, features, chain.getThisObject(), fields);
                    return result;
                });

                hooked++;
            } catch (Throwable t) {
                log(module, Log.WARN, "hook " + methodName + " failed", t);
            }
        }

        log(module, Log.INFO, "hooked " + hooked + " targets in " + CLASS_NAME);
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

    private static Field findField(Class<?> clazz, String name) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (name.equals(field.getName())) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }

        return null;
    }

    private static Class<?> findClass(ClassLoader classLoader) {
        try {
            return Class.forName(CLASS_NAME, false, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readSize(Field field, Object target) {
        try {
            Object value = field.get(target);
            return value instanceof Collection ? ((Collection<?>) value).size() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static void clear(
            XposedModule module,
            FeatureSwitches features,
            Object target,
            Field[] fields
    ) {
        if (target == null || !features.isMediaActionEnabled()) {
            return;
        }

        int cleared = 0;
        StringBuilder detail = new StringBuilder();

        for (Field field : fields) {
            if (field == null) {
                continue;
            }

            try {
                int before = readSize(field, target);

                field.set(target, new ArrayList<>());

                cleared++;
                detail.append(field.getName()).append('(').append(before).append(") ");
            } catch (Throwable t) {
                log(module, Log.WARN, "clear " + field.getName() + " failed", t);
            }
        }

        if (cleared > 0 && !reported) {
            reported = true;
            log(module, Log.INFO, "cleared " + cleared + " lists in "
                    + target.getClass().getName() + ": " + detail.toString().trim());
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
