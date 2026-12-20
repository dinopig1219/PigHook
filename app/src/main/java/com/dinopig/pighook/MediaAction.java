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
            module.log(Log.WARN, TAG, "media action class not found: " + CLASS_NAME);
            return;
        }

        Field[] fields = new Field[FIELD_NAMES.length];

        for (int i = 0; i < FIELD_NAMES.length; i++) {
            fields[i] = findField(clazz, FIELD_NAMES[i]);

            if (fields[i] == null) {
                module.log(Log.WARN, TAG, "media action field not found: " + FIELD_NAMES[i]);
            }
        }

        int hooked = 0;

        for (Constructor<?> constructor : clazz.getDeclaredConstructors()) {
            try {
                module.hook(constructor).intercept(chain -> {
                    Object result = chain.proceed();
                    clear(module, features, chain.getThisObject(), fields);
                    return result;
                });

                hooked++;
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook constructor failed", t);
            }
        }

        for (Method method : clazz.getDeclaredMethods()) {
            if (!isTarget(method.getName())) {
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
                module.log(Log.WARN, TAG, "hook " + method.getName() + " failed", t);
            }
        }

        module.log(Log.INFO, TAG, "hooked " + hooked
                + " media action targets in " + CLASS_NAME);
    }

    private static boolean isTarget(String name) {
        for (String target : METHOD_NAMES) {
            if (target.equals(name)) {
                return true;
            }
        }

        return false;
    }

    private static Field findField(Class<?> clazz, String name) {
        Class<?> type = clazz;

        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (Throwable ignored) {
                type = type.getSuperclass();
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
                Object value = field.get(target);
                int before = value instanceof Collection ? ((Collection<?>) value).size() : -1;

                if (value instanceof Collection) {
                    ((Collection<?>) value).clear();
                } else {
                    field.set(target, new ArrayList<>());
                }

                int after = readSize(field, target);

                cleared++;
                detail.append(field.getName()).append('(').append(before)
                        .append("->").append(after).append(") ");
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "clear " + field.getName() + " failed", t);
            }
        }

        if (cleared > 0 && !reported) {
            reported = true;
            module.log(Log.INFO, TAG, "cleared " + cleared
                    + " hidden custom action lists in " + target.getClass().getName()
                    + ": " + detail.toString().trim());
        }
    }
}
