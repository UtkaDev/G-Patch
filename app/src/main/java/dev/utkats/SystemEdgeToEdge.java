package dev.utkats;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class SystemEdgeToEdge {
    private static final String TAG = "UtkaTS";
    private static final String RECOVERY_KEY = "utka_edge_to_edge_recovery";
    private static final long ENFORCE_EDGE_TO_EDGE = 309578419L;
    private static final Set<String> CRITICAL_PACKAGES = Set.of("android", "com.android.systemui",
            "com.android.settings", "com.android.launcher", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "dev.utkats");
    private final XposedModule module;
    private final Set<String> checking = ConcurrentHashMap.newKeySet();
    private final Set<String> excluded = ConcurrentHashMap.newKeySet();
    private volatile long enabledGeneration;
    private long previousGeneration;
    private Handler main;
    private Context context;
    private SharedPreferences remote;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> {
        if (key == null || PatchSettings.EDGE_TO_EDGE.equals(key)) main.post(this::refresh);
    };

    private SystemEdgeToEdge(XposedModule module) { this.module = module; }

    static void install(XposedModule module, ClassLoader loader) {
        try {
            new SystemEdgeToEdge(module).hook(loader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "System edge-to-edge rolled back: compatibility hooks unavailable", e);
        }
    }

    private void hook(ClassLoader loader) throws ReflectiveOperationException {
        var compat = loader.loadClass("com.android.server.compat.PlatformCompat");
        var disabled = compat.getDeclaredMethod("getDisabledChanges", ApplicationInfo.class);
        var services = loader.loadClass("com.android.server.SystemServiceManager");
        var trace = loader.loadClass("com.android.server.utils.TimingsTraceAndSlog");
        var bootPhase = services.getDeclaredMethod("startBootPhase", trace, int.class);
        var boot = module.hook(bootPhase).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if ((int) chain.getArg(1) == 1000) initialize();
            return result;
        });
        try {
            module.hook(disabled).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                long generation = enabledGeneration;
                if (generation == 0 || !(result instanceof long[] changes)
                        || !(chain.getArg(0) instanceof ApplicationInfo app) || !eligible(app)) return result;
                for (int i = 0; i < changes.length; i++) {
                    if (changes[i] != ENFORCE_EDGE_TO_EDGE) continue;
                    long[] filtered = new long[changes.length - 1];
                    System.arraycopy(changes, 0, filtered, 0, i);
                    System.arraycopy(changes, i + 1, filtered, i, filtered.length - i);
                    monitor(app.packageName, generation);
                    return filtered;
                }
                return result;
            });
        } catch (RuntimeException | LinkageError e) {
            boot.unhook();
            throw e;
        }
        Log.i(TAG, "System edge-to-edge compatibility hook installed");
    }

    private void initialize() {
        if (main != null) return;
        main = new Handler(Looper.getMainLooper());
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            context = (Context) thread.getMethod("getSystemContext").invoke(current);
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context receiver, Intent intent) { refresh(); }
            }, new IntentFilter(Intent.ACTION_USER_UNLOCKED), Context.RECEIVER_NOT_EXPORTED);
            main.post(this::refresh);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "System edge-to-edge rolled back: could not read configuration", e);
        }
    }

    private void refresh() {
        if (context == null) return;
        try {
            UserManager users = context.getSystemService(UserManager.class);
            if (users == null || !users.isUserUnlocked()) return;
            if (remote == null) {
                remote = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
                remote.registerOnSharedPreferenceChangeListener(listener);
            }
            long requested = remote.getLong(PatchSettings.EDGE_TO_EDGE, 0);
            if (requested == previousGeneration) return;
            previousGeneration = requested;
            enabledGeneration = 0;
            checking.clear();
            excluded.clear();
            if (requested == 0) return;
            int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            String run = boot + ":" + requested + ":";
            String marker = Settings.Global.getString(context.getContentResolver(), RECOVERY_KEY);
            if (marker != null && marker.startsWith(run) && !marker.equals(run + Process.myPid())) {
                Log.w(TAG, "System edge-to-edge rolled back after a system_server restart");
                return;
            }
            if (boot < 0 || !Settings.Global.putString(context.getContentResolver(), RECOVERY_KEY,
                    run + Process.myPid())) {
                Log.w(TAG, "System edge-to-edge rolled back: could not save the recovery marker");
                return;
            }
            enabledGeneration = requested;
            Log.i(TAG, "System edge-to-edge enabled for compatible applications");
        } catch (RuntimeException | LinkageError e) {
            enabledGeneration = 0;
            Log.w(TAG, "System edge-to-edge rolled back: could not read configuration", e);
            if (remote == null) main.postDelayed(this::refresh, 3_000);
        }
    }

    private boolean eligible(ApplicationInfo app) {
        return app.targetSdkVersion < 35 && app.uid % 100_000 >= Process.FIRST_APPLICATION_UID
                && (app.flags & ApplicationInfo.FLAG_PERSISTENT) == 0
                && app.packageName != null && !CRITICAL_PACKAGES.contains(app.packageName)
                && !excluded.contains(app.packageName);
    }

    private void monitor(String packageName, long generation) {
        if (!checking.add(packageName)) return;
        long started = System.currentTimeMillis();
        main.postDelayed(() -> {
            if (enabledGeneration != generation) return;
            try {
                var manager = context.getSystemService(ActivityManager.class);
                if (manager == null) return;
                for (var exit : manager.getHistoricalProcessExitReasons(packageName, 0, 4)) {
                    if (exit.getTimestamp() < started) continue;
                    int reason = exit.getReason();
                    if (reason == ApplicationExitInfo.REASON_CRASH || reason == ApplicationExitInfo.REASON_CRASH_NATIVE
                            || reason == ApplicationExitInfo.REASON_ANR) {
                        excluded.add(packageName);
                        Log.w(TAG, "System edge-to-edge rolled back for " + packageName + " after process exit " + reason);
                        break;
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                enabledGeneration = 0;
                Log.w(TAG, "System edge-to-edge rolled back: failed to check app exits", e);
            } finally {
                checking.remove(packageName);
            }
        }, 7_000);
    }
}
