package com.dinopig.pighook;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedModule;

final class NotifIconCount {

    private static final String TAG = "PigHook";

    private static final String OBSERVER_CLASS =
            "com.android.systemui.statusbar.policy.NotificationIconObserver";

    private static final String LAMBDA_CLASS = OBSERVER_CLASS + "$maxIconFlow$1";

    private static final String FIELD_REGION_FLOW = "regionFlow";

    private static final String METHOD_REGION_CHANGED = "onRegionChanged";

    private static final String TASK_TAG = "NotificationMaxNumber";

    private static final String INVALID_REGION = "invalid";

    private static final long HEARTBEAT_DELAY = 500L;

    private static volatile Object regionFlow;

    private static volatile String region = "";

    private static Handler handler;

    private NotifIconCount() {
    }

    static void install(XposedModule module, ClassLoader classLoader, FeatureSwitches features) {
        if (classLoader == null) {
            return;
        }

        handler = new Handler(Looper.getMainLooper());

        hookObserver(module, classLoader);
        hookTransform(module, classLoader, features);

        features.addListener(NotifIconCount::heartbeat);
    }

    private static void hookObserver(XposedModule module, ClassLoader classLoader) {
        Class<?> observer = findClass(OBSERVER_CLASS, classLoader);

        if (observer == null) {
            module.log(Log.WARN, TAG, "class not found: " + OBSERVER_CLASS);
            return;
        }

        Field field = findField(observer, FIELD_REGION_FLOW);

        if (field == null) {
            module.log(Log.WARN, TAG, "field not found: " + FIELD_REGION_FLOW);
            return;
        }

        try {
            field.setAccessible(true);
        } catch (Throwable ignored) {
        }

        int hooked = 0;

        for (Constructor<?> constructor : observer.getDeclaredConstructors()) {
            try {
                module.hook(constructor).intercept(chain -> {
                    Object result = chain.proceed();
                    captureRegionFlow(module, field, chain.getThisObject());
                    return result;
                });

                hooked++;
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook observer constructor failed", t);
            }
        }

        Method changed = findRegionChanged(observer);

        if (changed != null) {
            try {
                module.hook(changed).intercept(chain -> {
                    List<Object> args = chain.getArgs();

                    if (!args.isEmpty() && args.get(0) instanceof String) {
                        region = (String) args.get(0);
                    }

                    return chain.proceed();
                });

                hooked++;
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook " + METHOD_REGION_CHANGED + " failed", t);
            }
        } else {
            module.log(Log.WARN, TAG, "method not found: " + METHOD_REGION_CHANGED);
        }

        module.log(hooked > 0 ? Log.INFO : Log.WARN, TAG, "hooked " + hooked
                + " observer targets in " + OBSERVER_CLASS);
    }

    private static void hookTransform(
            XposedModule module,
            ClassLoader classLoader,
            FeatureSwitches features
    ) {
        Class<?> lambda = findClass(LAMBDA_CLASS, classLoader);

        if (lambda == null) {
            module.log(Log.WARN, TAG, "class not found: " + LAMBDA_CLASS);
            return;
        }

        int hooked = 0;

        for (Method method : lambda.getDeclaredMethods()) {
            if (!"invoke".equals(method.getName()) || method.getParameterTypes().length < 1) {
                continue;
            }

            try {
                module.hook(method).intercept(chain -> {
                    List<Object> args = chain.getArgs();
                    Object[] copy = args.toArray();

                    if (features.isNotifCountEnabled()) {
                        copy[0] = features.getNotifCount();
                    }

                    return chain.proceed(copy);
                });

                hooked++;
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook " + method.getName() + " failed", t);
            }
        }

        module.log(hooked > 0 ? Log.INFO : Log.WARN, TAG, "hooked " + hooked
                + " max icon transform methods in " + LAMBDA_CLASS);
    }

    private static void captureRegionFlow(XposedModule module, Field field, Object target) {
        if (target == null || regionFlow != null) {
            return;
        }

        try {
            Object flow = field.get(target);

            if (flow == null) {
                return;
            }

            regionFlow = flow;

            Object value = readValue(flow);

            if (value instanceof String) {
                region = (String) value;
            }

            module.log(Log.INFO, TAG, "captured " + FIELD_REGION_FLOW
                    + " with region " + region);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "read " + FIELD_REGION_FLOW + " failed", t);
        }
    }

    private static void heartbeat() {
        Object flow = regionFlow;
        Handler main = handler;

        if (flow == null || main == null) {
            return;
        }

        main.removeCallbacksAndMessages(TASK_TAG);
        main.post(() -> setRegion(flow, INVALID_REGION));
        main.postDelayed(() -> setRegion(flow, region), HEARTBEAT_DELAY);
    }

    private static void setRegion(Object flow, String value) {
        try {
            flow.getClass().getMethod("setValue", Object.class).invoke(flow, value);
        } catch (Throwable ignored) {
        }
    }

    private static Object readValue(Object flow) {
        try {
            return flow.getClass().getMethod("getValue").invoke(flow);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findRegionChanged(Class<?> clazz) {
        for (Class<?> type = clazz; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!METHOD_REGION_CHANGED.equals(method.getName())) {
                    continue;
                }

                Class<?>[] parameters = method.getParameterTypes();

                if (parameters.length == 1 && parameters[0] == String.class) {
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

    private static Class<?> findClass(String name, ClassLoader classLoader) {
        try {
            return Class.forName(name, false, classLoader);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
