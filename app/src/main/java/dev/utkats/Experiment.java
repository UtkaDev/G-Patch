package dev.utkats;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import io.github.libxposed.api.XposedModule;

final class Experiment {
    private static final String TAG = "UtkaTS";
    private final String key;
    private final XposedModule module;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences state;
    private SharedPreferences remote;
    private final Runnable refresh;
    private final SharedPreferences.OnSharedPreferenceChangeListener remoteListener;
    private boolean observing;
    private boolean retryPending;
    private long armedGeneration;
    private long blockedGeneration;

    Experiment(XposedModule module, String key, Runnable refresh) {
        this.module = module;
        this.key = key;
        this.refresh = refresh;
        remoteListener = (prefs, changed) -> {
            if (changed == null || key.equals(changed)) main.post(refresh);
        };
    }

    boolean enabled(Context context) {
        if (!observing) {
            PatchSettings.observe(context, refresh);
            observing = true;
        }
        Long requested = PatchSettings.readMonochromeGeneration(context);
        if (requested == null) requested = readRemoteGeneration();
        if (requested == null) {
            if (!retryPending) {
                retryPending = true;
                main.postDelayed(() -> {
                    retryPending = false;
                    refresh.run();
                }, 2_000);
            }
            return armedGeneration != 0 && armedGeneration != blockedGeneration;
        }
        long generation = requested;
        if (generation == 0) armedGeneration = 0;
        if (generation == 0 || generation == blockedGeneration) return false;
        if (generation == armedGeneration) return true;
        if (state == null) {
            state = context.createDeviceProtectedStorageContext()
                    .getSharedPreferences("utka_experiment_recovery_v2", Context.MODE_PRIVATE);
        }
        int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (state.getLong(key + "_blocked", 0) == generation) return false;
        if (state.getLong(key + "_armed", 0) == generation
                && boot == state.getInt(key + "_boot", -2) && previousProcessCrashed(context)) {
            block(generation, "previous process crashed or stopped responding", null);
            return false;
        }
        if (!state.edit().putLong(key + "_armed", generation)
                .putInt(key + "_boot", boot)
                .putLong(key + "_started", System.currentTimeMillis())
                .putInt(key + "_pid", Process.myPid()).commit()) {
            block(generation, "could not save the recovery marker", null);
            return false;
        }
        armedGeneration = generation;
        Log.i(TAG, key + " restored from saved settings");
        return true;
    }

    private Long readRemoteGeneration() {
        try {
            if (remote == null) {
                SharedPreferences prefs = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
                prefs.registerOnSharedPreferenceChangeListener(remoteListener);
                remote = prefs;
            }
            return remote.contains(key) ? remote.getLong(key, 0) : null;
        } catch (RuntimeException | LinkageError e) {
            remote = null;
            return null;
        }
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
