package dev.utkats;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager.LayoutParams;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;

final class SystemEdgeToEdge {
    private static final String TAG = "UtkaTS";
    private static final String RECOVERY_KEY = "utka_edge_to_edge_recovery";
    private static final String DISABLE_KEY = "utka_edge_to_edge_disabled";
    static final String TRANSPARENT_BARS_BOOT = "utka_transparent_bars_boot";
    private static final String NAVIGATION_MODE = "navigation_mode";
    private static final int NATIVE_EDGE_TO_EDGE_SDK = 35;
    private static final int WINDOWING_MODE_FULLSCREEN = 1;
    private static final Set<String> CRITICAL_PACKAGES = Set.of("android", "com.android.systemui",
            "com.android.settings", "com.android.launcher", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "dev.utkats");
    private final XposedModule module;
    private volatile long enabledGeneration;
    private volatile boolean gestureNavigation;
    private volatile boolean legacyForeground;
    private int activeBoot = -1;
    private int publishedBoot = Integer.MIN_VALUE;
    private long previousGeneration;
    private volatile Handler main;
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
        var services = loader.loadClass("com.android.server.SystemServiceManager");
        var trace = loader.loadClass("com.android.server.utils.TimingsTraceAndSlog");
        var bootPhase = services.getDeclaredMethod("startBootPhase", trace, int.class);
        var policy = loader.loadClass("com.android.server.wm.DisplayPolicy");
        var window = loader.loadClass("com.android.server.wm.WindowState");
        var bars = policy.getDeclaredMethod("updateSystemBarsLw", window, int.class);
        var windowingMode = loader.loadClass("com.android.server.wm.ConfigurationContainer")
                .getDeclaredMethod("getWindowingMode");
        var getAttrs = window.getDeclaredMethod("getAttrs");
        var isVisible = window.getDeclaredMethod("isVisible");
        var activityRecord = field(window, "mActivityRecord");
        var activityInfo = field(activityRecord.getType(), "info");
        var display = field(policy, "mDisplayContent");
        var imeWindow = field(display.getType(), "mInputMethodWindow");
        var displayId = display.getType().getDeclaredMethod("getDisplayId");
        var privateFlags = field(LayoutParams.class, "privateFlags");
        var subtreeVisibility = field(LayoutParams.class, "subtreeSystemUiVisibility");
        int enforcedFlag = LayoutParams.class.getField("PRIVATE_FLAG_EDGE_TO_EDGE_ENFORCED").getInt(null);
        int controlledFlag = LayoutParams.class.getField("PRIVATE_FLAG_FIT_INSETS_CONTROLLED").getInt(null);
        for (var method : new Method[]{windowingMode, getAttrs, isVisible, displayId}) {
            method.setAccessible(true);
        }
        int statusBackground = WindowInsetsController.class.getField("APPEARANCE_OPAQUE_STATUS_BARS").getInt(null)
                | WindowInsetsController.class.getField("APPEARANCE_SEMI_TRANSPARENT_STATUS_BARS").getInt(null);
        int navBackground = WindowInsetsController.class.getField("APPEARANCE_OPAQUE_NAVIGATION_BARS").getInt(null)
                | WindowInsetsController.class.getField("APPEARANCE_SEMI_TRANSPARENT_NAVIGATION_BARS").getInt(null)
                | WindowInsetsController.class.getField("APPEARANCE_TRANSLUCENT_OPAQUE_NAVIGATION_BARS").getInt(null);
        var bootHook = module.hook(bootPhase).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if ((int) chain.getArg(1) == 1000) initialize();
            return result;
        });
        try {
            module.hook(bars).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                int appearance = (int) chain.proceed();
                Object displayContent = display.get(chain.getThisObject());
                if ((int) displayId.invoke(displayContent) != Display.DEFAULT_DISPLAY) return appearance;
                Object target = chain.getArg(0);
                boolean legacy = false;
                if (target != null && (int) windowingMode.invoke(target) == WINDOWING_MODE_FULLSCREEN) {
                    Object record = activityRecord.get(target);
                    if (record != null) {
                        var info = (android.content.pm.ActivityInfo) activityInfo.get(record);
                        var attrs = (LayoutParams) getAttrs.invoke(target);
                        legacy = info != null && eligible(info.applicationInfo) && isMainWindow(attrs)
                                && !hasNativeEdgeToEdge(attrs, subtreeVisibility.getInt(attrs),
                                        privateFlags.getInt(attrs), enforcedFlag, controlledFlag);
                    }
                }
                updateForeground(legacy);
                if (!legacy || enabledGeneration == 0) return appearance;
                Object ime = imeWindow.get(displayContent);
                int background = statusBackground;
                if (gestureNavigation && (ime == null || !(boolean) isVisible.invoke(ime))) {
                    background |= navBackground;
                }
                return appearance & ~background;
            });
        } catch (RuntimeException | LinkageError e) {
            bootHook.unhook();
            throw e;
        }
        Log.i(TAG, "Selective system bar transparency hook installed");
    }

    private static boolean hasNativeEdgeToEdge(LayoutParams attrs, int subtreeVisibility,
            int flags, int enforced, int controlled) {
        int explicitLayout = View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        int bars = WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars();
        return (flags & enforced) != 0
                || ((attrs.systemUiVisibility | subtreeVisibility) & explicitLayout) != 0
                || ((flags & controlled) != 0 && (attrs.getFitInsetsTypes() & bars) == 0);
    }

    private void updateForeground(boolean legacy) {
        if (legacyForeground == legacy) return;
        legacyForeground = legacy;
        Handler handler = main;
        if (handler != null) handler.post(this::publishTransparency);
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
            if (requested == previousGeneration) {
                publishTransparency();
                return;
            }
            previousGeneration = requested;
            enabledGeneration = 0;
            activeBoot = -1;
            if (requested == 0) {
                publishTransparency();
                return;
            }
            int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            String run = boot + ":" + requested + ":";
            String marker = Settings.Global.getString(context.getContentResolver(), RECOVERY_KEY);
            if (marker != null && marker.startsWith(run) && !marker.equals(run + Process.myPid())) {
                publishTransparency();
                Log.w(TAG, "System edge-to-edge rolled back after a system_server restart");
                return;
            }
            if (boot < 0 || !Settings.Global.putString(context.getContentResolver(), RECOVERY_KEY,
                    run + Process.myPid())) {
                publishTransparency();
                Log.w(TAG, "System edge-to-edge rolled back: could not save the recovery marker");
                return;
            }
            activeBoot = boot;
            enabledGeneration = requested;
            publishTransparency();
            Log.i(TAG, "Selective system bar transparency enabled");
        } catch (RuntimeException | LinkageError e) {
            enabledGeneration = 0;
            activeBoot = -1;
            publishTransparency();
            Log.w(TAG, "System edge-to-edge rolled back: could not read configuration", e);
            if (remote == null) main.postDelayed(this::refresh, 3_000);
        }
    }

    private void publishTransparency() {
        if (context == null) return;
        int boot = legacyForeground ? activeBoot : -1;
        if (boot == publishedBoot) return;
        try {
            if (Settings.Global.putInt(context.getContentResolver(), TRANSPARENT_BARS_BOOT, boot)) {
                publishedBoot = boot;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not update transparent system bars", e);
        }
    }

    private static boolean eligible(ApplicationInfo app) {
        return app != null && app.targetSdkVersion < NATIVE_EDGE_TO_EDGE_SDK
                && (app.flags & ApplicationInfo.FLAG_PERSISTENT) == 0
                && app.uid % 100_000 >= Process.FIRST_APPLICATION_UID
                && app.packageName != null && !CRITICAL_PACKAGES.contains(app.packageName);
    }
}
