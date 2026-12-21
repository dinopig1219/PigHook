package com.dinopig.pighook;

import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

final class NotifWhitelist {

    private static final String TAG = "PigHook";

    private static final String NAME = "NotifWhitelist: ";

    private static final String CLASS_NAME =
            "com.miui.systemui.notification.NotificationSettingsManager";

    private static final String FIELD_NAME = "USE_WHITE_LISTS";

    private static volatile XposedModule module;

    private static volatile FeatureSwitches features;

    private static volatile boolean prepared = false;

    private static volatile Class<?> owner;

    private static volatile Object unsafe;

    private static volatile Method putBoolean;

    private static volatile long offset;

    private static volatile boolean original = true;

    private static volatile boolean applied = false;

    private NotifWhitelist() {
    }

    static void install(XposedModule xposedModule, ClassLoader classLoader, FeatureSwitches switches) {
        module = xposedModule;
        features = switches;

        prepare(classLoader);

        switches.addListener(NotifWhitelist::sync);

        sync();
    }

    private static synchronized void prepare(ClassLoader classLoader) {
        if (prepared || classLoader == null) {
            return;
        }

        Class<?> clazz = findClass(classLoader);

        if (clazz == null) {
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
            prepared = true;
        } catch (Throwable t) {
            log(Log.WARN, "cannot prepare " + FIELD_NAME, t);
            return;
        }

        log(Log.INFO, "watching " + clazz.getName() + "." + FIELD_NAME
                + " (original " + original + ", offset " + offset + ")");
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (!prepared || switches == null) {
            return;
        }

        if (switches.isNotifWhitelistEnabled()) {
            write(false);
            applied = true;
        } else if (applied) {
            write(original);
            applied = false;
        }
    }

    private static Class<?> findClass(ClassLoader classLoader) {
        try {
            return Class.forName(CLASS_NAME, true, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void write(boolean value) {
        if (!prepared) {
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
            m.log(priority, TAG, NAME + message);
        } else {
            m.log(priority, TAG, NAME + message, t);
        }
    }
}
