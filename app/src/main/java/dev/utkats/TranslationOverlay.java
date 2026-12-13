package dev.utkats;

import android.util.Log;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import io.github.libxposed.api.XposedModule;

final class TranslationOverlay {
    private TranslationOverlay() {}

    static void install(XposedModule module, ClassLoader loader, ProcessFlag settings)
            throws ReflectiveOperationException {
        var overlay = loader.loadClass(
                "com.google.android.libraries.lens.view.gleam.livetranslate.LiveTranslateGleamingView");
        var root = View.class.getMethod("getViewRootImpl");
        var surface = root.getReturnType().getMethod("getSurfaceControl");
        var skip = SurfaceControl.Transaction.class.getMethod("setSkipScreenshot", SurfaceControl.class, boolean.class);
        var windows = Class.forName("android.view.WindowManagerGlobal");
        for (var add : windows.getDeclaredMethods()) {
            var types = add.getParameterTypes();
            if (!"addView".equals(add.getName()) || types.length < 2 || types[0] != View.class) continue;
            module.hook(add).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                if (!(chain.getArg(1) instanceof WindowManager.LayoutParams params)
                        || params.type != WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        || params.width != ViewGroup.LayoutParams.MATCH_PARENT
                        || params.height != ViewGroup.LayoutParams.MATCH_PARENT
                        || (params.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
                        || !settings.enabled()) return result;

                View window = (View) chain.getArg(0);
                window.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                    private int frames;

                    @Override
                    public boolean onPreDraw() {
                        try {
                            Object viewRoot = root.invoke(window);
                            var layer = viewRoot == null ? null : (SurfaceControl) surface.invoke(viewRoot);
                            if (layer != null && layer.isValid() && contains(window, overlay)) {
                                window.getViewTreeObserver().removeOnPreDrawListener(this);
                                try (var transaction = new SurfaceControl.Transaction()) {
                                    skip.invoke(transaction, layer, true);
                                    transaction.apply();
                                }
                                Log.d("UtkaTS", "Excluded the live translation text layer from capture");
                            } else if (++frames == 90) {
                                window.getViewTreeObserver().removeOnPreDrawListener(this);
                            }
                        } catch (ReflectiveOperationException | RuntimeException e) {
                            window.getViewTreeObserver().removeOnPreDrawListener(this);
                            Log.w("UtkaTS", "Could not exclude the live translation text layer", e);
                        }
                        return true;
                    }
                });
                return result;
            });
        }
    }

    private static boolean contains(View view, Class<?> type) {
        if (type.isInstance(view)) return true;
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                if (contains(group.getChildAt(index), type)) return true;
            }
        }
        return false;
    }
}
