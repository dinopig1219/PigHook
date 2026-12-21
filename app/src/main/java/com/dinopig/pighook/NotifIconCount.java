package com.dinopig.pighook;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModule;

final class NotifIconCount {

    private static final String TAG = "PigHook";

    private static final String NAME = "NotifIconCount: ";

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

    private static volatile Handler handler;

    private static volatile XposedModule module;

    private static volatile ClassLoader classLoader;

    private static volatile FeatureSwitches features;

    private static volatile HookHandle invokeHandle;

    private NotifIconCount() {
    }

    static void install(XposedModule xposedModule, ClassLoader loader, FeatureSwitches switches) {
        if (loader == null) {
            return;
        }

        module = xposedModule;
        classLoader = loader;
        features = switches;

        handler = new Handler(Looper.getMainLooper());

        hookObserver(xposedModule, loader);

        switches.addListener(NotifIconCount::sync);

        sync();
    }

    private static synchronized void sync() {
        FeatureSwitches switches = features;

        if (switches == null) {
            return;
        }

        if (switches.isNotifCountEnabled()) {
            if (invokeHandle == null) {
                invokeHandle = hookTransform(module, classLoader, switches);
            }

            heartbeat();
        } else {
            if (invokeHandle != null) {
                try {
                    invokeHandle.unhook();
                } catch (Throwable ignored) {
                }

                invokeHandle = null;
            }

            heartbeat();
        }
    }

    static void reset() {
        Handler main = handler;

        handler = null;

        if (main != null) {
            try {
                main.removeCallbacksAndMessages(null);
            } catch (Throwable ignored) {
            }
        }

        invokeHandle = null;
        regionFlow = null;
        region = "";
    }

    private static void hookObserver(XposedModule module, ClassLoader classLoader) {
        Class<?> observer = findClass(OBSERVER_CLASS, classLoader);

        if (observer == null) {
            log(module, Log.WARN, "class not found: " + OBSERVER_CLASS);
            return;
        }

        Field field = findField(observer, FIELD_REGION_FLOW);

        if (field == null) {
            log(module, Log.WARN, "field not found: " + FIELD_REGION_FLOW);
            return;
        }

        try {
            field.setAccessible(true);
        } catch (Throwable ignored) {
        }

        Constructor<?>[] constructors = observer.getDeclaredConstructors();

        if (constructors.length > 0) {
            try {
                module.hook(constructors[0]).intercept(chain -> {
                    Object result = chain.proceed();
                    captureRegionFlow(module, field, chain.getThisObject());
                    return result;
                });

                log(module, Log.INFO, "hooked " + OBSERVER_CLASS + " constructor");
            } catch (Throwable t) {
                log(module, Log.WARN, "hook observer constructor failed", t);
            }
        }

        Method changed = findRegionChanged(observer);

        if (changed == null) {
            log(module, Log.WARN, "method not found: " + METHOD_REGION_CHANGED);
            return;
        }

        try {
            module.hook(changed).intercept(chain -> {
                List<Object> args = chain.getArgs();

                if (!args.isEmpty() && args.get(0) instanceof String) {
                    region = (String) args.get(0);
                }

                return chain.proceed();
            });

            log(module, Log.INFO, "hooked " + OBSERVER_CLASS + "." + METHOD_REGION_CHANGED);
        } catch (Throwable t) {
            log(module, Log.WARN, "hook " + METHOD_REGION_CHANGED + " failed", t);
        }
    }

    private static HookHandle hookTransform(
            XposedModule module,
            ClassLoader classLoader,
            FeatureSwitches features
    ) {
        Class<?> lambda = findClass(LAMBDA_CLASS, classLoader);

        if (lambda == null) {
            log(module, Log.WARN, "class not found: " + LAMBDA_CLASS);
            return null;
        }

        Method target = findInvoke(lambda);

        if (target == null) {
            log(module, Log.WARN, "method not found: invoke in " + LAMBDA_CLASS);
            return null;
        }

        try {
            HookHandle handle = module.hook(target).intercept(chain -> {
                List<Object> args = chain.getArgs();
                Object[] copy = args.toArray();

                copy[0] = features.getNotifCount();

                return chain.proceed(copy);
            });

            log(module, Log.INFO, "hooked " + LAMBDA_CLASS + ".invoke");

            return handle;
        } catch (Throwable t) {
            log(module, Log.WARN, "hook " + LAMBDA_CLASS + ".invoke failed", t);
            return null;
        }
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

            log(module, Log.INFO, "captured " + FIELD_REGION_FLOW + " with region " + region);
        } catch (Throwable t) {
            log(module, Log.WARN, "read " + FIELD_REGION_FLOW + " failed", t);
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

    private static Method findInvoke(Class<?> clazz) {
        for (Method method : clazz.getDeclaredMethods()) {
            if ("invoke".equals(method.getName()) && method.getParameterTypes().length > 0) {
                return method;
            }
        }

        return null;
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
