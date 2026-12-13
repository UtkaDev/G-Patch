package dev.utkats;

import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.View;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

final class TransparentSystemBars {
    private static final String TAG = "UtkaTS";
    private final WeakHashMap<Drawable, WeakReference<View>> backgrounds = new WeakHashMap<>();
    private boolean transparent;
    private Context context;

    static void install(XposedModule module, ClassLoader loader) {
        try {
            new TransparentSystemBars().hook(module, loader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "System bar backgrounds unavailable", e);
        }
    }

    private void hook(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        var transitions = loader.loadClass("com.android.systemui.shared.statusbar.phone.BarTransitions");
        var status = loader.loadClass("com.android.systemui.statusbar.phone.PhoneStatusBarTransitions");
        var navigation = loader.loadClass("com.android.systemui.navigationbar.views.NavigationBarTransitions");
        var constructor = transitions.getDeclaredConstructor(View.class, int.class);
        var background = transitions.getDeclaredField("mBarBackground");
        background.setAccessible(true);
        var draw = background.getType().getDeclaredMethod("draw", Canvas.class);
        var drawingHook = module.hook(draw).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            if (transparent) {
                var reference = backgrounds.get(chain.getThisObject());
                View view = reference == null ? null : reference.get();
                Display display = view == null ? null : view.getDisplay();
                if (display != null && display.getDisplayId() == Display.DEFAULT_DISPLAY) return null;
            }
            return chain.proceed();
        });
        try {
            module.hook(constructor).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                Object bar = chain.getThisObject();
                if (status.isInstance(bar) || navigation.isInstance(bar)) {
                    var view = (View) chain.getArg(0);
                    if (background.get(bar) instanceof Drawable drawable) backgrounds.put(drawable, new WeakReference<>(view));
                    if (context == null) observe(view.getContext().getApplicationContext());
                }
                return result;
            });
        } catch (RuntimeException | LinkageError e) {
            drawingHook.unhook();
            throw e;
        }
        Log.i(TAG, "Transparent SystemUI bar backgrounds hook installed");
    }

    private void observe(Context application) {
        context = application;
        context.getContentResolver().registerContentObserver(
                Settings.Global.getUriFor(SystemEdgeToEdge.TRANSPARENT_BARS_BOOT), false,
                new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override public void onChange(boolean selfChange) { refresh(); }
                });
        refresh();
    }

    private void refresh() {
        var resolver = context.getContentResolver();
        int boot = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1);
        boolean enabled = boot >= 0
                && Settings.Global.getInt(resolver, SystemEdgeToEdge.TRANSPARENT_BARS_BOOT, -1) == boot;
        if (transparent == enabled) return;
        transparent = enabled;
        for (Drawable background : backgrounds.keySet()) background.invalidateSelf();
        Log.i(TAG, enabled ? "SystemUI bar backgrounds transparent" : "SystemUI bar backgrounds restored");
    }
}
