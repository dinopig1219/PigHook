package com.dinopig.pighook;

import android.content.SharedPreferences;

import java.util.ArrayList;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam;
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

public final class MainHook extends XposedModule {

    static final String TARGET_PACKAGE = "com.android.systemui";

    private ClassLoader targetClassLoader;

    private FeatureSwitches features;

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {
            return;
        }

        targetClassLoader = param.getClassLoader();

        install();
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        ClassLoader classLoader = targetClassLoader;

        NotifIconCount.reset();

        FeatureSwitches current = features;

        features = null;

        if (current != null) {
            current.close();
        }

        targetClassLoader = null;

        if (classLoader != null) {
            ArrayList<Object> state = new ArrayList<>();

            state.add(classLoader);

            param.setSavedInstanceState(state);
        }

        return true;
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        for (XposedInterface.HookHandle handle : param.getOldHookHandles()) {
            try {
                handle.unhook();
            } catch (Throwable ignored) {
            }
        }

        ClassLoader saved = null;

        Object state = param.getSavedInstanceState();

        if (state instanceof ArrayList) {
            for (Object item : (ArrayList<?>) state) {
                if (item instanceof ClassLoader) {
                    saved = (ClassLoader) item;
                }
            }
        }

        if (saved == null) {
            return;
        }

        targetClassLoader = saved;

        install();
    }

    private void install() {
        ClassLoader classLoader = targetClassLoader;

        if (classLoader == null) {
            return;
        }

        SharedPreferences preferences = null;

        try {
            preferences = getRemotePreferences(FeatureKeys.GROUP);
        } catch (Throwable ignored) {
        }

        FeatureSwitches switches = new FeatureSwitches(preferences);

        features = switches;

        IslandWhitelist.install(this, classLoader, switches);
        NotifWhitelist.install(this, classLoader, switches);
        SuppressFold.install(this, classLoader, switches);
        MediaAction.install(this, classLoader, switches);
        NotifIconCount.install(this, classLoader, switches);
        NotifLayoutRank.install(this, classLoader, switches);
    }
}
