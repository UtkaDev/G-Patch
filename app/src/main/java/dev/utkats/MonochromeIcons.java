package dev.utkats;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.View;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

final class MonochromeIcons {
    private static final String TAG = "UtkaTS";
    private final Experiment experiment;
    private final Method entryIcons;
    private final Method entryNotification;
    private final Method statusIconView;
    private final Method getDescriptor;
    private final Method setDescriptor;
    private final Method updateDrawable;
    private final Method setColorable;
    private final Method copyDescriptor;
    private final Method loadForUser;
    private final Method notificationUser;
    private final Field icon;
    private final Field preloadedIcon;
    private final Field colorable;
    private final WeakHashMap<View, StatusBarNotification> icons = new WeakHashMap<>();
    private final WeakHashMap<View, Original> originals = new WeakHashMap<>();
    private Context context;
    private boolean reported;

    private record Original(Object stock, Object replacement, boolean colorable) { }

    static void install(XposedModule module, ClassLoader loader) {
        try {
            new MonochromeIcons(module, loader).hook(module, loader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "Monochrome status icons rolled back: unsupported SystemUI", e);
        }
    }

    private MonochromeIcons(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        String statusbar = "com.android.systemui.statusbar.";
        Class<?> entry = loader.loadClass(statusbar + "notification.collection.NotificationEntry");
        Class<?> view = loader.loadClass(statusbar + "StatusBarIconView");
        entryIcons = entry.getMethod("getIcons");
        entryNotification = entry.getMethod("getSbn");
        statusIconView = entryIcons.getReturnType().getMethod("getStatusBarIcon");
        getDescriptor = view.getMethod("getStatusBarIcon");
        Class<?> descriptor = getDescriptor.getReturnType();
        setDescriptor = view.getMethod("set", descriptor);
        updateDrawable = view.getDeclaredMethod("updateDrawable", boolean.class);
        updateDrawable.setAccessible(true);
        setColorable = view.getMethod("setIsIconColorable", boolean.class);
        copyDescriptor = descriptor.getMethod("clone");
        loadForUser = Icon.class.getMethod("loadDrawableAsUser", Context.class, int.class);
        notificationUser = StatusBarNotification.class.getMethod("getUserId");
        icon = field(descriptor, "icon");
        preloadedIcon = field(descriptor, "preloadedIcon");
        colorable = field(view, "mIsIconColorable");
        experiment = new Experiment(module, PatchSettings.MONO_ICONS, this::refresh);
    }

    private void hook(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> manager = loader.loadClass("com.android.systemui.statusbar.notification.icon.IconManager");
        Class<?> entry = entryIcons.getDeclaringClass();
        Method create = manager.getDeclaredMethod("createIcons", entry);
        Method update = manager.getDeclaredMethod("updateIcons", entry, boolean.class);
        var created = module.hook(create).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            track(chain.getArg(0));
            return result;
        });
        try {
            module.hook(update).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                track(chain.getArg(0));
                return result;
            });
        } catch (RuntimeException | LinkageError e) {
            created.unhook();
            throw e;
        }
        Log.i(TAG, "Monochrome status bar icon hooks installed");
    }

    private void track(Object entry) {
        try {
            Object pack = entryIcons.invoke(entry);
            if (!(statusIconView.invoke(pack) instanceof View view)) return;
            if (context == null) context = view.getContext().getApplicationContext();
            var notification = (StatusBarNotification) entryNotification.invoke(entry);
            icons.put(view, notification);
            if (experiment.enabled(context)) apply(view, notification);
            else restore(view);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            rollback(e);
        }
    }

    private void refresh() {
        if (context == null) return;
        try {
            if (experiment.enabled(context)) {
                for (var entry : icons.entrySet()) apply(entry.getKey(), entry.getValue());
            } else {
                restoreAll();
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            rollback(e);
        }
    }

    private void apply(View view, StatusBarNotification notification) throws ReflectiveOperationException {
        if (notification == null) return;
        Object current = getDescriptor.invoke(view);
        if (current == null) return;
        Original previous = originals.get(view);
        if (previous != null && current == previous.replacement()) return;
        Icon small = notificationIcon(view.getContext(), notification);
        if (small == null) return;
        boolean wasColorable = previous == null ? colorable.getBoolean(view) : previous.colorable();
        Object replacement = copyDescriptor.invoke(current);
        icon.set(replacement, small);
        preloadedIcon.set(replacement, null);
        originals.put(view, new Original(current, replacement, wasColorable));
        boolean success = Boolean.TRUE.equals(setDescriptor.invoke(view, replacement));
        originals.put(view, new Original(current, getDescriptor.invoke(view), wasColorable));
        if (!success || !Boolean.TRUE.equals(updateDrawable.invoke(view, true))) {
            restore(view);
            return;
        }
        setColorable.invoke(view, true);
        if (!reported) {
            reported = true;
            Log.i(TAG, "Monochrome small notification icons active in the status bar");
        }
    }

    private Icon notificationIcon(Context context, StatusBarNotification event) throws ReflectiveOperationException {
        var notification = event.getNotification();
        // ColorOS can replace getSmallIcon() with the launcher icon. It saves the
        // app's actual small icon in this extra before performing that replacement.
        Icon original = notification.extras == null ? null
                : notification.extras.getParcelable("oplus_small_icon", Icon.class);
        Icon source = original != null ? original : notification.getSmallIcon();
        if (source == null) return null;
        var image = (Drawable) loadForUser.invoke(source, context, notificationUser.invoke(event));
        if (image == null) return null;
        if (image instanceof AdaptiveIconDrawable adaptive) {
            image = adaptive.getMonochrome() == null ? adaptive.getForeground() : adaptive.getMonochrome();
            if (image == null) return genericIcon();
        }
        return alphaMask(image, context);
    }

    private static Icon alphaMask(Drawable source, Context context) {
        int size = Math.max(32, Math.min(96, Math.round(24 * context.getResources().getDisplayMetrics().density)));
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Rect previous = new Rect(source.getBounds());
        try {
            int width = Math.max(1, source.getIntrinsicWidth());
            int height = Math.max(1, source.getIntrinsicHeight());
            float scale = (float) size / Math.max(width, height);
            int w = Math.round(width * scale);
            int h = Math.round(height * scale);
            source.setBounds((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2);
            source.draw(new Canvas(bitmap));
        } finally {
            source.setBounds(previous);
        }
        int margin = size / 8;
        int edge = size - 1 - margin;
        if ((bitmap.getPixel(margin, margin) >>> 24) > 224
                && (bitmap.getPixel(edge, margin) >>> 24) > 224
                && (bitmap.getPixel(margin, edge) >>> 24) > 224
                && (bitmap.getPixel(edge, edge) >>> 24) > 224) {
            return genericIcon();
        }
        new Canvas(bitmap).drawColor(android.graphics.Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN);
        return Icon.createWithBitmap(bitmap);
    }

    private static Icon genericIcon() {
        return Icon.createWithResource("android", android.R.drawable.stat_notify_more);
    }

    private void restore(View view) throws ReflectiveOperationException {
        Original original = originals.remove(view);
        if (original == null) return;
        if (getDescriptor.invoke(view) == original.replacement()) {
            setDescriptor.invoke(view, original.stock());
            updateDrawable.invoke(view, true);
        }
        setColorable.invoke(view, original.colorable());
    }

    private void restoreAll() {
        for (var view : new java.util.ArrayList<>(originals.keySet())) {
            try {
                restore(view);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                Log.w(TAG, "Could not restore one status icon", e);
            }
        }
        reported = false;
    }

    private void rollback(Throwable cause) {
        experiment.failed(cause);
        restoreAll();
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
