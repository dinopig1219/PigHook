package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedInterface.HookHandle;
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

    private static final List<HookHandle> HANDLES = new ArrayList<>();

    private static volatile XposedModule module;

    private static volatile ClassLoader classLoader;

    private static volatile FeatureSwitches features;

    private static volatile boolean reported = false;

    private MediaAction() {
    }

    static void install(XposedModule xposedModule, ClassLoader loader, FeatureSwitches switches) {
        module = xposedModule;
        classLoader = loader;
        features = switches;

        switches.addListener(MediaAction::sync);

        sync();
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (switches == null) {
            return;
        }

        if (switches.isMediaActionEnabled()) {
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

        Class<?> clazz = findClass(loader);

        if (clazz == null) {
            log(m, Log.WARN, "class not found: " + CLASS_NAME);
            return;
        }

        Field[] fields = new Field[FIELD_NAMES.length];

        for (int i = 0; i < FIELD_NAMES.length; i++) {
            fields[i] = findField(clazz, FIELD_NAMES[i]);

            if (fields[i] == null) {
                log(m, Log.WARN, "field not found: " + FIELD_NAMES[i]);
            }
        }

        Constructor<?>[] constructors = clazz.getDeclaredConstructors();

        if (constructors.length > 0) {
            try {
                HANDLES.add(m.hook(constructors[0]).intercept(chain -> {
                    Object result = chain.proceed();
                    clear(m, chain.getThisObject(), fields);
                    return result;
                }));
            } catch (Throwable t) {
                log(m, Log.WARN, "hook constructor failed", t);
            }
        }

        for (String methodName : METHOD_NAMES) {
            Method method = findMethod(clazz, methodName);

            if (method == null) {
                log(m, Log.WARN, "method not found: " + methodName);
                continue;
            }

            try {
                HANDLES.add(m.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    clear(m, chain.getThisObject(), fields);
                    return result;
                }));
            } catch (Throwable t) {
                log(m, Log.WARN, "hook " + methodName + " failed", t);
            }
        }

        log(m, Log.INFO, "hooked " + HANDLES.size() + " targets in " + CLASS_NAME);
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

    private static void clear(XposedModule m, Object target, Field[] fields) {
        if (target == null) {
            return;
        }

        int cleared = 0;

        for (Field field : fields) {
            if (field == null) {
                continue;
            }

            try {
                field.set(target, new ArrayList<>());
                cleared++;
            } catch (Throwable t) {
                log(m, Log.WARN, "clear " + field.getName() + " failed", t);
            }
        }

        if (cleared > 0 && !reported) {
            reported = true;
            log(m, Log.INFO, "cleared " + cleared + " lists in "
                    + target.getClass().getName());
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
