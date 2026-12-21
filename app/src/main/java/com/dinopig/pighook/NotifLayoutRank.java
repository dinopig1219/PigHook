package com.dinopig.pighook;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModule;

final class NotifLayoutRank {

    private static final String TAG = "PigHook";

    private static final String NAME = "NotifLayoutRank: ";

    private static final String N = "com.android.systemui.statusbar.notification.";

    private static final String COMPARATOR =
            N + "collection.legacy.NotificationRankingManagerInjectorImplKt$miuiRankingComparator$1";

    private static final String KEY_TAIL = "miui.showAtTail";

    private static final String KEY_WARNING = "miui.systemWarnings";

    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();

    private static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();

    private static final List<HookHandle> HANDLES = new ArrayList<>();

    private static Method asListEntry;

    private static Method getRepresentativeEntry;

    private static Field mSbn;

    private static Field mIsFocusNotification;

    private static Field mIsSystemApp;

    private static volatile XposedModule module;

    private static volatile ClassLoader classLoader;

    private static volatile FeatureSwitches features;

    private NotifLayoutRank() {
    }

    static void install(XposedModule xposedModule, ClassLoader loader, FeatureSwitches switches) {
        module = xposedModule;
        classLoader = loader;
        features = switches;

        switches.addListener(NotifLayoutRank::sync);

        sync();
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (switches == null) {
            return;
        }

        if (switches.isPinnedEnabled()) {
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

        asListEntry = findMethod(
                findClass(loader, N + "collection.PipelineEntry"),
                "asListEntry"
        );
        getRepresentativeEntry = findMethod(
                findClass(loader, N + "collection.ListEntry"),
                "getRepresentativeEntry"
        );
        mSbn = findField(
                findClass(loader, N + "collection.NotificationEntry"),
                "mSbn"
        );
        mIsFocusNotification = findField(
                findClass(loader, N + "ExpandedNotification"),
                "mIsFocusNotification"
        );
        mIsSystemApp = findField(
                findClass(loader, N + "ExpandedNotification"),
                "mIsSystemApp"
        );

        Class<?> comparator = findClass(loader, COMPARATOR);

        if (comparator == null) {
            log(m, Log.WARN, "class not found: " + COMPARATOR);
            return;
        }

        Method compare = findCompare(comparator);

        if (compare == null) {
            log(m, Log.WARN, "method not found: compare in " + COMPARATOR);
            return;
        }

        try {
            HANDLES.add(m.hook(compare).intercept(chain -> {
                try {
                    return compare(features, chain.getArg(0), chain.getArg(1));
                } catch (Throwable t) {
                    log(m, Log.WARN, "compare failed, using original", t);
                    return chain.proceed();
                }
            }));

            log(m, Log.INFO, "hooked " + COMPARATOR + ".compare");
        } catch (Throwable t) {
            log(m, Log.WARN, "hook compare failed", t);
        }
    }

    private static int compare(FeatureSwitches features, Object first, Object second) {
        Object notification1 = sbnOf(first);
        Object notification2 = sbnOf(second);

        boolean tail1 = extraBoolean(notification1, KEY_TAIL);
        boolean tail2 = extraBoolean(notification2, KEY_TAIL);
        boolean warning1 = isSystemWarning(notification1);
        boolean warning2 = isSystemWarning(notification2);
        boolean focus1 = isFocusNotification(notification1);
        boolean focus2 = isFocusNotification(notification2);
        int priority1 = pinnedAppPriority(features, notification1);
        int priority2 = pinnedAppPriority(features, notification2);

        if (tail1 != tail2) {
            return tail2 ? -1 : 1;
        }

        if (warning1 != warning2) {
            return warning1 ? -1 : 1;
        }

        if (focus1 != focus2) {
            return focus1 ? -1 : 1;
        }

        if (priority1 != priority2) {
            return priority1 < priority2 ? -1 : 1;
        }

        return 0;
    }

    private static Object sbnOf(Object entry) {
        if (entry == null || asListEntry == null || getRepresentativeEntry == null || mSbn == null) {
            return null;
        }

        try {
            Object listEntry = asListEntry.invoke(entry);

            if (listEntry == null) {
                return null;
            }

            Object notificationEntry = getRepresentativeEntry.invoke(listEntry);

            if (notificationEntry == null) {
                return null;
            }

            Object value = mSbn.get(notificationEntry);

            return value instanceof StatusBarNotification ? value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bundle extrasOf(Object sbn) {
        if (!(sbn instanceof StatusBarNotification)) {
            return null;
        }

        Notification notification = ((StatusBarNotification) sbn).getNotification();

        return notification == null ? null : notification.extras;
    }

    private static boolean extraBoolean(Object sbn, String key) {
        Bundle extras = extrasOf(sbn);

        return extras != null && extras.getBoolean(key, false);
    }

    private static boolean isSystemWarning(Object sbn) {
        if (!(sbn instanceof StatusBarNotification) || mIsSystemApp == null) {
            return false;
        }

        try {
            return Boolean.TRUE.equals(mIsSystemApp.get(sbn))
                    && extraBoolean(sbn, KEY_WARNING);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isFocusNotification(Object sbn) {
        if (sbn == null || mIsFocusNotification == null) {
            return false;
        }

        try {
            return Boolean.TRUE.equals(mIsFocusNotification.get(sbn));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int pinnedAppPriority(FeatureSwitches features, Object sbn) {
        if (!(sbn instanceof StatusBarNotification)) {
            return Integer.MAX_VALUE;
        }

        Map<String, Integer> rules = features.getPinnedOrder();

        if (rules.isEmpty()) {
            return Integer.MAX_VALUE;
        }

        Integer priority = rules.get(((StatusBarNotification) sbn).getPackageName());

        return priority == null ? Integer.MAX_VALUE : priority;
    }

    private static Method findCompare(Class<?> clazz) {
        for (Method method : clazz.getDeclaredMethods()) {
            if ("compare".equals(method.getName())) {
                return method;
            }
        }

        return null;
    }

    private static Method findMethod(Class<?> type, String name) {
        if (type == null) {
            return null;
        }

        String key = type.getName() + "#" + name;
        Method cached = METHODS.get(key);

        if (cached != null) {
            return cached;
        }

        for (Class<?> parent = type;
             parent != null && parent != Object.class;
             parent = parent.getSuperclass()) {
            for (Method method : parent.getDeclaredMethods()) {
                if (!name.equals(method.getName())) {
                    continue;
                }

                try {
                    method.setAccessible(true);
                } catch (Throwable ignored) {
                }

                METHODS.put(key, method);

                return method;
            }
        }

        return null;
    }

    private static Field findField(Class<?> type, String name) {
        if (type == null) {
            return null;
        }

        String key = type.getName() + "#" + name;
        Field cached = FIELDS.get(key);

        if (cached != null) {
            return cached;
        }

        for (Class<?> parent = type;
             parent != null && parent != Object.class;
             parent = parent.getSuperclass()) {
            for (Field field : parent.getDeclaredFields()) {
                if (!name.equals(field.getName())) {
                    continue;
                }

                try {
                    field.setAccessible(true);
                } catch (Throwable ignored) {
                }

                FIELDS.put(key, field);

                return field;
            }
        }

        return null;
    }

    private static Class<?> findClass(ClassLoader classLoader, String name) {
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
