package dev.utkats;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserManager;
import android.util.Log;
import io.github.libxposed.api.XposedModule;

final class Experiment {
    private static final String TAG = "UtkaTS";
    private final String key;
    private final XposedModule module;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences remote;
    private SharedPreferences state;
    private final Runnable refresh;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener;
    private long armedGeneration;
    private long blockedGeneration;

    Experiment(XposedModule module, String key, Runnable refresh) {
        this.module = module;
        this.key = key;
        this.refresh = refresh;
        listener = (prefs, changed) -> {
            if (changed == null || key.equals(changed)) main.post(this.refresh);
        };
    }

    boolean enabled(Context context) {
        UserManager users = context.getSystemService(UserManager.class);
        if (users == null || !users.isUserUnlocked()) return false;
        if (remote == null) {
            remote = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
            remote.registerOnSharedPreferenceChangeListener(listener);
        }
        long generation = remote.getLong(key, 0);
        if (generation == 0 || generation == blockedGeneration) return false;
        if (generation == armedGeneration) return true;
        if (state == null) {
            state = context.createDeviceProtectedStorageContext()
                    .getSharedPreferences("utka_experiment_recovery", Context.MODE_PRIVATE);
        }
        if (state.getLong(key + "_blocked", 0) == generation) return false;
        if (state.getLong(key + "_armed", 0) == generation && previousProcessCrashed(context)) {
            block(generation, "previous process crashed or stopped responding", null);
            return false;
        }
        if (!state.edit().putLong(key + "_armed", generation)
                .putLong(key + "_started", System.currentTimeMillis())
                .putInt(key + "_pid", Process.myPid()).commit()) {
            block(generation, "could not save the recovery marker", null);
            return false;
        }
        armedGeneration = generation;
        return true;
    }

    private boolean previousProcessCrashed(Context context) {
        int pid = state.getInt(key + "_pid", 0);
        long started = state.getLong(key + "_started", 0);
        if (pid == 0 || pid == Process.myPid()) return false;
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return false;
        for (var exit : manager.getHistoricalProcessExitReasons(context.getPackageName(), pid, 5)) {
            if (exit.getTimestamp() < started) continue;
            return switch (exit.getReason()) {
                case ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                        ApplicationExitInfo.REASON_ANR -> true;
                default -> false;
            };
        }
        return false;
    }

    void failed(Throwable cause) {
        block(armedGeneration, "hook failed", cause);
    }

    private void block(long generation, String reason, Throwable cause) {
        blockedGeneration = generation;
        if (state != null && generation != 0 && !state.edit().putLong(key + "_blocked", generation).commit()) {
            Log.w(TAG, key + ": could not persist experiment rollback");
        }
        Log.w(TAG, key + " rolled back: " + reason, cause);
    }
}
