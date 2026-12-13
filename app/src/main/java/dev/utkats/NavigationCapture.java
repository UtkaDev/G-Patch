package dev.utkats;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.View;
import java.lang.reflect.Method;

final class NavigationCapture {
    private static final long CAPTURE_WINDOW_MS = 750;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable restore = this::restore;
    private final Method getRoot;
    private final Method getSurface;
    private final Method skipScreenshot;
    private final Method applySync;
    private SurfaceControl excluded;

    NavigationCapture() throws ReflectiveOperationException {
        getRoot = View.class.getMethod("getViewRootImpl");
        getSurface = getRoot.getReturnType().getMethod("getSurfaceControl");
        skipScreenshot = SurfaceControl.Transaction.class.getMethod(
                "setSkipScreenshot", SurfaceControl.class, boolean.class);
        applySync = SurfaceControl.Transaction.class.getMethod("apply", boolean.class);
    }

    void exclude(View handle) {
        if (handle == null || !handle.isAttachedToWindow()) return;
        try {
            Object root = getRoot.invoke(handle);
            if (root == null) return;
            var surface = (SurfaceControl) getSurface.invoke(root);
            if (surface == null || !surface.isValid()) return;
            restore();
            excluded = surface;
            try (var transaction = new SurfaceControl.Transaction()) {
                skipScreenshot.invoke(transaction, surface, true);
                applySync.invoke(transaction, true);
            }
            main.postDelayed(restore, CAPTURE_WINDOW_MS);
            Log.d("UtkaTS", "Excluded the navigation handle surface from the search capture");
        } catch (ReflectiveOperationException | RuntimeException e) {
            restore();
            Log.w("UtkaTS", "Could not exclude the navigation handle from capture", e);
        }
    }

    void restore() {
        main.removeCallbacks(restore);
        SurfaceControl surface = excluded;
        excluded = null;
        if (surface == null || !surface.isValid()) return;
        try (var transaction = new SurfaceControl.Transaction()) {
            skipScreenshot.invoke(transaction, surface, false);
            transaction.apply();
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("UtkaTS", "Could not restore navigation screenshot visibility", e);
        }
    }
}
