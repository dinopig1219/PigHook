package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import dalvik.system.PathClassLoader;
import io.github.libxposed.api.XposedModule;

final class NotifWhitelist {

    private static final String TAG = "PigHook";

    private static final String FIELD_NAME = "USE_WHITE_LISTS";

    private static final String[] CLASS_NAMES = {
            "com.miui.systemui.notification.NotificationSettingsManager",
            "miui.systemui.notification.NotificationSettingsManager",
    };

    private static volatile XposedModule module;

    private static volatile FeatureSwitches features;

    private static volatile boolean installed = false;

    private static volatile Class<?> owner;

    private static volatile Object unsafe;

    private static volatile Method putBoolean;

    private static volatile long offset;

    private static volatile boolean original = true;

    private NotifWhitelist() {
    }

    static void install(XposedModule xposedModule, ClassLoader classLoader, FeatureSwitches switches) {
        module = xposedModule;
        features = switches;

        tryHook(classLoader);

        if (!installed) {
            hookClassLoaderConstructors();
        }
    }

    private static void hookClassLoaderConstructors() {
        Class<?>[] types = {
                dalvik.system.BaseDexClassLoader.class,
                PathClassLoader.class,
                dalvik.system.DexClassLoader.class,
        };

        for (Class<?> type : types) {
            try {
                for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                    module.hook(constructor).intercept(chain -> {
                        Object result = chain.proceed();
                        Object self = chain.getThisObject();

                        if (!installed && self instanceof ClassLoader) {
                            tryHook((ClassLoader) self);
                        }

                        return result;
                    });
                }
            } catch (Throwable t) {
                log(Log.WARN, "hook " + type.getSimpleName() + " constructors failed", t);
            }
        }
    }

    private static void tryHook(ClassLoader classLoader) {
        if (installed || classLoader == null) {
            return;
        }

        for (String name : CLASS_NAMES) {
            Class<?> clazz = findClass(name, classLoader);

            if (clazz == null) {
                continue;
            }

            register(clazz);
        }
    }

    private static Class<?> findClass(String name, ClassLoader classLoader) {
        try {
            return Class.forName(name, true, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static synchronized void register(Class<?> clazz) {
        if (installed) {
            return;
        }

        Field target;
        long targetOffset;

        try {
            target = clazz.getDeclaredField(FIELD_NAME);
            target.setAccessible(true);

            Method offsetMethod = Field.class.getDeclaredMethod("getOffset");
            offsetMethod.setAccessible(true);
            targetOffset = ((Integer) offsetMethod.invoke(target)).longValue();

            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);

            unsafe = theUnsafe.get(null);
            putBoolean = unsafeClass.getMethod(
                    "putBoolean",
                    Object.class,
                    long.class,
                    boolean.class
            );
            original = target.getBoolean(null);
            offset = targetOffset;
            owner = clazz;
            installed = true;
        } catch (Throwable t) {
            log(Log.WARN, "cannot prepare " + FIELD_NAME, t);
            return;
        }

        log(Log.INFO, "watching " + clazz.getName() + "." + FIELD_NAME
                + " (original " + original + ", offset " + offset + ")");

        if (features != null) {
            features.addListener(NotifWhitelist::applyState);
        }

        applyState();
    }

    private static void applyState() {
        FeatureSwitches switches = features;
        boolean value = original;

        if (switches != null && switches.isNotifWhitelistEnabled()) {
            value = false;
        }

        write(value);
    }

    private static void write(boolean value) {
        if (!installed) {
            return;
        }

        try {
            putBoolean.invoke(unsafe, owner, offset, value);
            log(Log.INFO, FIELD_NAME + " = " + read());
        } catch (Throwable t) {
            log(Log.WARN, "write " + FIELD_NAME + " failed", t);
        }
    }

    private static Object read() {
        try {
            return owner.getDeclaredField(FIELD_NAME).getBoolean(null);
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static void log(int priority, String message) {
        log(priority, message, null);
    }

    private static void log(int priority, String message, Throwable t) {
        XposedModule m = module;

        if (m == null) {
            return;
        }

        if (t == null) {
            m.log(priority, TAG, message);
        } else {
            m.log(priority, TAG, message, t);
        }
    }
}
