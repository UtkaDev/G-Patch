package dev.utkats;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager.LayoutParams;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.WeakReference;
import java.util.HashMap;

@SuppressWarnings("deprecation")
final class EdgeToEdge {
    private static final String TAG = "UtkaTS";
    private static final int LAYOUT_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    private final Experiment experiment;
    private final HashMap<Activity, Layout> windows = new HashMap<>();
    private WeakReference<Activity> resumed = new WeakReference<>(null);
    private Context context;

    private EdgeToEdge(XposedModule module) {
        experiment = new Experiment(module, PatchSettings.EDGE_TO_EDGE, this::refresh);
    }

    static void install(XposedModule module) {
        try {
            new EdgeToEdge(module).hook(module);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "Edge-to-edge rolled back: window hooks unavailable", e);
        }
    }

    private void hook(XposedModule module) throws ReflectiveOperationException {
        var resume = Instrumentation.class.getMethod("callActivityOnResume", Activity.class);
        var destroy = Instrumentation.class.getMethod("callActivityOnDestroy", Activity.class);
        var destroyed = module.hook(destroy).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Activity activity = (Activity) chain.getArg(0);
                    if (resumed.get() == activity) resumed.clear();
                    Layout layout = windows.remove(activity);
                    if (layout != null) restore(layout);
                    return chain.proceed();
                });
        try {
            module.hook(resume).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                Activity activity = (Activity) chain.getArg(0);
                if (activity.getApplicationInfo().targetSdkVersion < 35) {
                    context = activity.getApplicationContext();
                    resumed = new WeakReference<>(activity);
                }
                refresh();
                return result;
            });
        } catch (RuntimeException | LinkageError e) {
            destroyed.unhook();
            throw e;
        }
    }

    private void refresh() {
        if (context == null) return;
        try {
            if (!experiment.enabled(context)) {
                restoreAll();
                return;
            }
            Activity activity = resumed.get();
            if (activity == null || activity.isDestroyed() || activity.isFinishing() || windows.containsKey(activity)
                    || activity.isInMultiWindowMode() || activity.isInPictureInPictureMode()) return;
            Window window = activity.getWindow();
            View decor = window.getDecorView();
            int flags = window.getAttributes().flags;
            int ui = decor.getSystemUiVisibility();
            if ((flags & (LayoutParams.FLAG_FULLSCREEN | LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | LayoutParams.FLAG_TRANSLUCENT_NAVIGATION | LayoutParams.FLAG_LAYOUT_NO_LIMITS)) != 0
                    || (ui & (View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)) != 0
                    || (flags & LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) == 0
                    || window.getStatusBarColor() == Color.TRANSPARENT) return;
            View content = decor.findViewById(android.R.id.content);
            if (content == null || content.getFitsSystemWindows()) return;
            var layout = new Layout(activity, window, decor, content, ui);
            windows.put(activity, layout);
            layout.apply();
        } catch (RuntimeException | LinkageError e) {
            rollback(e);
        }
    }

    private void restoreAll() {
        for (var layout : windows.values()) restore(layout);
        windows.clear();
    }

    private void restore(Layout layout) {
        try {
            layout.restore();
        } catch (RuntimeException | LinkageError e) {
            Log.w(TAG, "Could not restore an edge-to-edge window", e);
        }
    }

    private void rollback(Throwable cause) {
        experiment.failed(cause);
        restoreAll();
    }

    private final class Layout implements ViewTreeObserver.OnPreDrawListener {
        private final Activity activity;
        private final Window window;
        private final View decor;
        private final View content;
        private final int ui;
        private final int statusColor;
        private final int navigationColor;
        private final int dividerColor;
        private final Insets originalPadding;
        private Insets appliedPadding;
        private final int[] decorLocation = new int[2];
        private final int[] contentLocation = new int[2];
        private final int[] screenLocation = new int[2];

        Layout(Activity activity, Window window, View decor, View content, int ui) {
            this.activity = activity;
            this.window = window;
            this.decor = decor;
            this.content = content;
            this.ui = ui;
            statusColor = window.getStatusBarColor();
            navigationColor = window.getNavigationBarColor();
            dividerColor = window.getNavigationBarDividerColor();
            originalPadding = padding();
            appliedPadding = originalPadding;
        }

        void apply() {
            decor.setSystemUiVisibility(ui | LAYOUT_FLAGS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarDividerColor(Color.TRANSPARENT);
            decor.getViewTreeObserver().addOnPreDrawListener(this);
            decor.requestApplyInsets();
            Log.i(TAG, "Edge-to-edge active in " + activity.getPackageName());
        }

        @Override public boolean onPreDraw() {
            try {
                if (activity.isInMultiWindowMode() || activity.isInPictureInPictureMode()
                        || (decor.getSystemUiVisibility() & LAYOUT_FLAGS) != LAYOUT_FLAGS
                        || !appliedPadding.equals(padding())) {
                    windows.remove(activity);
                    restore();
                    Log.i(TAG, "Edge-to-edge restored the original layout in " + activity.getPackageName());
                    return true;
                }
                WindowInsets insets = decor.getRootWindowInsets();
                if (insets == null) return true;
                int types = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
                Insets bars = insets.getInsets(types);
                decor.getLocationInWindow(decorLocation);
                content.getLocationInWindow(contentLocation);
                int left = contentLocation[0] - decorLocation[0];
                int top = contentLocation[1] - decorLocation[1];
                int right = decor.getWidth() - left - content.getWidth();
                int bottom = decor.getHeight() - top - content.getHeight();
                var safe = Insets.of(originalPadding.left + Math.max(0, bars.left - left),
                        originalPadding.top + Math.max(0, bars.top - top),
                        originalPadding.right + Math.max(0, bars.right - right),
                        originalPadding.bottom + Math.max(0, Math.max(bars.bottom, keyboardOverlap(insets)) - bottom));
                if (!safe.equals(appliedPadding)) {
                    setPadding(safe);
                    appliedPadding = safe;
                    return false;
                }
                return true;
            } catch (RuntimeException | LinkageError e) {
                rollback(e);
                return true;
            }
        }

        private int keyboardOverlap(WindowInsets insets) {
            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            if (keyboard == 0) return 0;
            int adjust = window.getAttributes().softInputMode & LayoutParams.SOFT_INPUT_MASK_ADJUST;
            if (adjust == LayoutParams.SOFT_INPUT_ADJUST_PAN || adjust == LayoutParams.SOFT_INPUT_ADJUST_NOTHING) return 0;
            decor.getLocationOnScreen(screenLocation);
            int windowBottom = window.getWindowManager().getCurrentWindowMetrics().getBounds().bottom;
            int alreadyResized = Math.max(0, windowBottom - screenLocation[1] - decor.getHeight());
            return Math.max(0, keyboard - alreadyResized);
        }

        void restore() {
            decor.getViewTreeObserver().removeOnPreDrawListener(this);
            if (appliedPadding.equals(padding())) setPadding(originalPadding);
            int current = decor.getSystemUiVisibility();
            if ((current & LAYOUT_FLAGS) == LAYOUT_FLAGS) {
                decor.setSystemUiVisibility((current & ~LAYOUT_FLAGS) | (ui & LAYOUT_FLAGS));
            }
            if (window.getStatusBarColor() == Color.TRANSPARENT) window.setStatusBarColor(statusColor);
            if (window.getNavigationBarColor() == Color.TRANSPARENT) window.setNavigationBarColor(navigationColor);
            if (window.getNavigationBarDividerColor() == Color.TRANSPARENT) {
                window.setNavigationBarDividerColor(dividerColor);
            }
            decor.requestApplyInsets();
        }

        private Insets padding() {
            return Insets.of(content.getPaddingLeft(), content.getPaddingTop(),
                    content.getPaddingRight(), content.getPaddingBottom());
        }

        private void setPadding(Insets insets) {
            content.setPadding(insets.left, insets.top, insets.right, insets.bottom);
        }
    }
}
