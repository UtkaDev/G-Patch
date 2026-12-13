package dev.utkats;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.database.ContentObserver;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager.LayoutParams;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class SystemEdgeToEdge {
    private static final String TAG = "UtkaTS";
    private static final String RECOVERY_KEY = "utka_edge_to_edge_recovery";
    private static final String DISABLE_KEY = "utka_edge_to_edge_disabled";
    static final String TRANSPARENT_BARS_BOOT = "utka_transparent_bars_boot";
    private static final String NAVIGATION_MODE = "navigation_mode";
    private static final long ENFORCE_EDGE_TO_EDGE = 309578419L;
    private static final long DISABLE_OPT_OUT_EDGE_TO_EDGE = 377864165L;
    private static final int WINDOWING_MODE_FULLSCREEN = 1;
    private static final Set<String> CRITICAL_PACKAGES = Set.of("android", "com.android.systemui",
            "com.android.settings", "com.android.launcher", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "dev.utkats");
    private final XposedModule module;
    private final Set<String> checking = ConcurrentHashMap.newKeySet();
    private final Set<String> excluded = ConcurrentHashMap.newKeySet();
    private volatile long enabledGeneration;
    private volatile boolean gestureNavigation;
    private final ThreadLocal<Boolean> fittingGestureWindow = new ThreadLocal<>();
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
        var policy = loader.loadClass("com.android.server.wm.DisplayPolicy");
        var window = loader.loadClass("com.android.server.wm.WindowState");
        var bars = policy.getDeclaredMethod("updateSystemBarsLw", window, int.class);
        var layoutWindow = policy.getDeclaredMethod("layoutWindowLw", window, window,
                loader.loadClass("com.android.server.wm.DisplayFrames"));
        var computeFrames = loader.loadClass("android.view.WindowLayout").getDeclaredMethod("computeFrames",
                LayoutParams.class, loader.loadClass("android.view.InsetsState"), Rect.class, Rect.class,
                int.class, int.class, int.class, int.class, float.class,
                loader.loadClass("android.window.ClientWindowFrames"));
        var owningPackage = window.getDeclaredMethod("getOwningPackage");
        var owningUid = window.getDeclaredMethod("getOwningUid");
        var windowingMode = loader.loadClass("com.android.server.wm.ConfigurationContainer")
                .getDeclaredMethod("getWindowingMode");
        var getAttrs = window.getDeclaredMethod("getAttrs");
        var isVisible = window.getDeclaredMethod("isVisible");
        var display = field(policy, "mDisplayContent");
        var imeWindow = field(display.getType(), "mInputMethodWindow");
        for (var method : new Method[]{owningPackage, owningUid, windowingMode, getAttrs, isVisible}) {
            method.setAccessible(true);
        }
        int statusBackground = WindowInsetsController.class.getField("APPEARANCE_OPAQUE_STATUS_BARS").getInt(null)
                | WindowInsetsController.class.getField("APPEARANCE_SEMI_TRANSPARENT_STATUS_BARS").getInt(null);
        int navBackground = WindowInsetsController.class.getField("APPEARANCE_OPAQUE_NAVIGATION_BARS").getInt(null)
                | WindowInsetsController.class.getField("APPEARANCE_SEMI_TRANSPARENT_NAVIGATION_BARS").getInt(null)
                | WindowInsetsController.class.getField("APPEARANCE_TRANSLUCENT_OPAQUE_NAVIGATION_BARS").getInt(null);
        var hooks = new java.util.ArrayList<XposedModule.HookHandle>();
        hooks.add(module.hook(bootPhase).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if ((int) chain.getArg(1) == 1000) initialize();
            return result;
        }));
        try {
            hooks.add(module.hook(disabled).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                long generation = enabledGeneration;
                if (generation == 0 || !(result instanceof long[] changes)
                        || !(chain.getArg(0) instanceof ApplicationInfo app) || !eligible(app)) return result;
                long[] filtered = new long[changes.length];
                int count = 0;
                for (long change : changes) {
                    if (change != ENFORCE_EDGE_TO_EDGE && change != DISABLE_OPT_OUT_EDGE_TO_EDGE) {
                        filtered[count++] = change;
                    }
                }
                if (count == changes.length) return result;
                monitor(app.packageName, generation);
                return java.util.Arrays.copyOf(filtered, count);
            }));
            hooks.add(module.hook(layoutWindow).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object target = chain.getArg(0);
                if (enabledGeneration == 0 || !gestureNavigation || target == null
                        || (int) windowingMode.invoke(target) != WINDOWING_MODE_FULLSCREEN
                        || !isMainWindow((LayoutParams) getAttrs.invoke(target))
                        || !eligible((String) owningPackage.invoke(target), (int) owningUid.invoke(target))) {
                    return chain.proceed();
                }
                fittingGestureWindow.set(true);
                try {
                    return chain.proceed();
                } finally {
                    fittingGestureWindow.remove();
                }
            }));
            hooks.add(module.hook(computeFrames).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                int navigation = WindowInsets.Type.navigationBars();
                if (!Boolean.TRUE.equals(fittingGestureWindow.get())
                        || ((int) chain.getArg(7) & navigation) == 0) return chain.proceed();
                var attrs = (LayoutParams) chain.getArg(0);
                if (!isMainWindow(attrs)) return chain.proceed();
                // Fit inside the actual navigation source for this display and rotation.
                // Keep the client attributes intact so the normal layout returns on rollback.
                var fitted = new LayoutParams();
                fitted.copyFrom(attrs);
                fitted.setFitInsetsTypes(attrs.getFitInsetsTypes() | navigation);
                fitted.setFitInsetsSides(attrs.getFitInsetsSides() | WindowInsets.Side.BOTTOM);
                Object[] args = chain.getArgs().toArray();
                args[0] = fitted;
                return chain.proceed(args);
            }));
            hooks.add(module.hook(bars).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                int appearance = (int) chain.proceed();
                Object target = chain.getArg(0);
                if (enabledGeneration == 0 || target == null
                        || (int) windowingMode.invoke(target) != WINDOWING_MODE_FULLSCREEN) return appearance;
                var attrs = (LayoutParams) getAttrs.invoke(target);
                if (!isMainWindow(attrs)
                        || !eligible((String) owningPackage.invoke(target), (int) owningUid.invoke(target))) {
                    return appearance;
                }
                Object ime = imeWindow.get(display.get(chain.getThisObject()));
                int background = statusBackground;
                if (gestureNavigation && (ime == null || !(boolean) isVisible.invoke(ime))) {
                    background |= navBackground;
                }
                return appearance & ~background;
            }));
        } catch (RuntimeException | LinkageError e) {
            for (var hook : hooks) hook.unhook();
            throw e;
        }
        Log.i(TAG, "System edge-to-edge compatibility hook installed");
        try {
            hookColorOs(loader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "ColorOS edge-to-edge process hooks unavailable", e);
        }
    }

    private void hookColorOs(ClassLoader loader) throws ReflectiveOperationException {
        String wm = "com.android.server.wm.";
        var process = loader.loadClass(wm + "WindowProcessController");
        var processInfo = field(process, "mInfo");
        var optOut = loader.loadClass(wm + "OplusAppSwitchManagerService")
                .getDeclaredMethod("preBindApplicationInfo", process, ApplicationInfo.class);
        var nav = loader.loadClass(wm + "OplusNavBarBgSystemServer")
                .getDeclaredMethod("preBindApplicationInfo", process, Bundle.class);
        var packageManager = loader.loadClass("android.content.pm.PackageManagerInternal");
        var getService = loader.loadClass("com.android.server.LocalServices").getMethod("getService", Class.class);
        var getPackage = packageManager.getMethod("getPackage", String.class);
        var getActivities = getPackage.getReturnType().getMethod("getActivities");
        var getActivityName = loader.loadClass("com.android.internal.pm.pkg.component.ParsedComponent")
                .getMethod("getName");
        var optOutHook = module.hook(optOut).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            if (enabledGeneration != 0 && chain.getArg(1) instanceof ApplicationInfo app && eligible(app)) {
                return null;
            }
            return chain.proceed();
        });
        try {
            module.hook(nav).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                long generation = enabledGeneration;
                if (generation != 0 && gestureNavigation
                        && processInfo.get(chain.getArg(0)) instanceof ApplicationInfo app && eligible(app)
                        && chain.getArg(1) instanceof Bundle config) {
                    try {
                        Object packages = getService.invoke(null, packageManager);
                        if (packages != null) {
                            Object pkg = getPackage.invoke(packages, app.packageName);
                            if (pkg != null && getActivities.invoke(pkg) instanceof List<?> activities) {
                                applyGesturePolicy(config, activities, getActivityName);
                                monitor(app.packageName, generation);
                            }
                        }
                    } catch (ReflectiveOperationException | RuntimeException | JSONException e) {
                        Log.w(TAG, "Could not configure transparent gestures for " + app.packageName, e);
                    }
                }
                return result;
            });
        } catch (RuntimeException | LinkageError e) {
            optOutHook.unhook();
            throw e;
        }
        Log.i(TAG, "ColorOS edge-to-edge process hooks installed");
    }

    private static void applyGesturePolicy(Bundle config, List<?> activities, Method activityName)
            throws ReflectiveOperationException, JSONException {
        if (activities.isEmpty()) return;
        String edgeKey = "activity_enforceedge_list";
        String backgroundKey = "activity_black_list";
        String stockEdge = config.getString(edgeKey, "");
        String stockBackground = config.getString(backgroundKey, "");
        JSONArray edge = stockEdge.isEmpty() ? new JSONArray() : new JSONArray(stockEdge);
        JSONArray background = stockBackground.isEmpty() ? new JSONArray() : new JSONArray(stockBackground);
        for (Object activity : activities) {
            String name = (String) activityName.invoke(activity);
            // ColorOS makes the bar transparent and leaves bottom fitting to WindowManager.
            edge.put(new JSONObject().put("activity_name", name).put("base_only", true).put("policy_flag", 3));
            // The bar stays visible while ColorOS's color-sampling background is disabled.
            background.put(new JSONObject().put("activity_name", name).put("base_only", true));
        }
        String edgePolicy = edge.toString();
        String backgroundPolicy = background.toString();
        if (edgePolicy.length() + backgroundPolicy.length() > 128_000) return;
        config.putBoolean("global_enable_all_thirdapp", true);
        config.putString(edgeKey, edgePolicy);
        config.putString(backgroundKey, backgroundPolicy);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static boolean isMainWindow(LayoutParams attrs) {
        return attrs.type == LayoutParams.TYPE_BASE_APPLICATION && attrs.x == 0 && attrs.y == 0
                && attrs.width == LayoutParams.MATCH_PARENT && attrs.height == LayoutParams.MATCH_PARENT;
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
            var observer = new ContentObserver(main) {
                @Override public void onChange(boolean selfChange) { refresh(); }
            };
            context.getContentResolver().registerContentObserver(Settings.Global.getUriFor(DISABLE_KEY),
                    false, observer);
            context.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(NAVIGATION_MODE),
                    false, observer);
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
            gestureNavigation = Settings.Secure.getInt(context.getContentResolver(), NAVIGATION_MODE, 0) == 2;
            if (remote == null) {
                remote = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
                remote.registerOnSharedPreferenceChangeListener(listener);
            }
            long requested = Settings.Global.getInt(context.getContentResolver(), DISABLE_KEY, 0) == 0
                    ? remote.getLong(PatchSettings.EDGE_TO_EDGE, 0) : 0;
            if (requested == previousGeneration) return;
            previousGeneration = requested;
            enabledGeneration = 0;
            checking.clear();
            excluded.clear();
            if (requested == 0) {
                publishTransparency(-1);
                return;
            }
            int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            String run = boot + ":" + requested + ":";
            String marker = Settings.Global.getString(context.getContentResolver(), RECOVERY_KEY);
            if (marker != null && marker.startsWith(run) && !marker.equals(run + Process.myPid())) {
                publishTransparency(-1);
                Log.w(TAG, "System edge-to-edge rolled back after a system_server restart");
                return;
            }
            if (boot < 0 || !Settings.Global.putString(context.getContentResolver(), RECOVERY_KEY,
                    run + Process.myPid())) {
                publishTransparency(-1);
                Log.w(TAG, "System edge-to-edge rolled back: could not save the recovery marker");
                return;
            }
            enabledGeneration = requested;
            publishTransparency(boot);
            Log.i(TAG, "System edge-to-edge enabled for compatible applications");
        } catch (RuntimeException | LinkageError e) {
            enabledGeneration = 0;
            publishTransparency(-1);
            Log.w(TAG, "System edge-to-edge rolled back: could not read configuration", e);
            if (remote == null) main.postDelayed(this::refresh, 3_000);
        }
    }

    private void publishTransparency(int boot) {
        try {
            Settings.Global.putInt(context.getContentResolver(), TRANSPARENT_BARS_BOOT, boot);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not update transparent system bars", e);
        }
    }

    private boolean eligible(String name, int uid) {
        return uid % 100_000 >= Process.FIRST_APPLICATION_UID
                && name != null && !CRITICAL_PACKAGES.contains(name) && !excluded.contains(name);
    }

    private boolean eligible(ApplicationInfo app) {
        return (app.flags & ApplicationInfo.FLAG_PERSISTENT) == 0 && eligible(app.packageName, app.uid);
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
                publishTransparency(-1);
                Log.w(TAG, "System edge-to-edge rolled back: failed to check app exits", e);
            } finally {
                checking.remove(packageName);
            }
        }, 7_000);
    }
}
