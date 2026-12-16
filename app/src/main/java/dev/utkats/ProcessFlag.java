package dev.utkats;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.os.UserManager;
import android.util.Log;
import java.lang.reflect.Method;
import io.github.libxposed.api.XposedModule;

final class ProcessFlag {
    private final String key;
    private final Method currentApplication;
    private final XposedModule module;
    private SharedPreferences remote;
    private volatile Boolean enabled;
    private long retryAt;
    private long fallbackRetryAt;
    private boolean observing;
    private boolean loggedRemoteRead;

    ProcessFlag(XposedModule module, String key) throws ReflectiveOperationException {
        this.module = module;
        this.key = key;
        currentApplication = Class.forName("android.app.ActivityThread").getMethod("currentApplication");
    }

    synchronized boolean enabled() throws ReflectiveOperationException {
        return enabled(null);
    }

    private synchronized boolean enabled(Context app) throws ReflectiveOperationException {
        if (Safety.blocked(key)) return false;
        if (remote == null && SystemClock.uptimeMillis() >= retryAt) {
            retryAt = SystemClock.uptimeMillis() + 1_000;
            try {
                remote = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
            } catch (RuntimeException ignored) {
                // The framework can still be connecting at process startup.
            }
        }
        if (remote != null && remote.contains(key)) {
            boolean value = remote.getBoolean(key, false);
            if (!loggedRemoteRead) {
                Log.d("UtkaTS", "Read " + key + " from LSPosed: " + value);
                loggedRemoteRead = true;
            }
            return value;
        }
        if (enabled != null) return enabled;
        if (SystemClock.uptimeMillis() < fallbackRetryAt) return false;
        if (app == null) app = (Context) currentApplication.invoke(null);
        if (app == null) return false;
        Context application = app;
        fallbackRetryAt = SystemClock.uptimeMillis() + 1_000;
        if (!observing) {
            try {
                PatchSettings.observe(application, () -> enabled = PatchSettings.readAvailable(application, key));
                observing = true;
            } catch (RuntimeException ignored) {
                // Package visibility can prevent registering the fallback observer.
            }
        }
        Boolean value = PatchSettings.readAvailable(app, key);
        if (observing) enabled = value;
        return Boolean.TRUE.equals(value);
    }

    boolean enabledAfterUnlock() throws ReflectiveOperationException {
        Context app = (Context) currentApplication.invoke(null);
        if (app == null) return false;
        UserManager users = app.getSystemService(UserManager.class);
        return users != null && users.isUserUnlocked() && enabled();
    }

}
