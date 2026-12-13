package dev.utkats;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.KeyCharacterMap;
import android.view.MotionEvent;
import android.view.WindowManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

final class SearchNavigation {
    static final String CLOSE_SEARCH = "dev.utkats.action.CLOSE_SEARCH";
    static final String CLOSE_TASK_ID = "dev.utkats.extra.CLOSE_TASK_ID";
    static final String SYSTEM_UI_PERMISSION = "android.permission.STATUS_BAR_SERVICE";
    private final LaunchRequest launch;
    private final Class<?> monitorType;
    private final Field inputMonitor;
    private final Method pilfer;
    private final SearchRecents searchTasks;
    private final Method injectEvent;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object monitor;
    private Object receiver;
    private boolean tracking;
    private float downY;
    private float downX;

    SearchNavigation(LaunchRequest launch, Class<?> monitorType, Field inputMonitor, Method pilfer)
            throws ReflectiveOperationException {
        this.launch = launch;
        this.monitorType = monitorType;
        this.inputMonitor = inputMonitor;
        this.pilfer = pilfer;
        searchTasks = new SearchRecents();
        injectEvent = InputManager.class.getMethod("injectInputEvent", InputEvent.class, int.class);
    }

    void registerSearchTaskListener(Context context) throws ReflectiveOperationException {
        ClassLoader loader = monitorType.getClassLoader();
        String base = "com.android.systemui.shared.system.TaskStackChangeListener";
        Class<?> listenerType = loader.loadClass(base);
        Class<?> listenersType = loader.loadClass(base + "s");
        Object listener = Proxy.newProxyInstance(loader, new Class<?>[] {listenerType},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "onTaskMovedToFront" -> {
                            if (args[0] instanceof ActivityManager.RunningTaskInfo task
                                    && SearchRecents.isLens(task.topActivity)) {
                                launch.onSearchTaskOpened(task.taskId);
                            }
                        }
                        case "onTaskRemoved" -> launch.onSearchTaskRemoved(context, (int) args[0]);
                        case "equals" -> { return proxy == args[0]; }
                        case "hashCode" -> { return System.identityHashCode(proxy); }
                        case "toString" -> { return "UtkaTS task listener"; }
                        default -> { }
                    }
                    return null;
                });
        Object listeners = listenersType.getMethod("getInstance").invoke(null);
        listenersType.getMethod("registerTaskStackListener", listenerType).invoke(listeners, listener);
    }

    void start(Context context) {
        if (receiver != null) return;
        try {
            Class<?> listenerType = monitorType.getClassLoader().loadClass(
                    "com.android.systemui.shared.system.InputChannelCompat$InputEventListener");
            Object listener = Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[] {listenerType},
                    (proxy, method, args) -> {
                        if (args != null && args.length == 1 && args[0] instanceof MotionEvent event) {
                            try {
                                handle(context, event);
                            } catch (ReflectiveOperationException | RuntimeException e) {
                                Log.w("UtkaTS", "Could not handle Circle to Search navigation", e);
                            }
                        }
                        return null;
                    });
            monitor = monitorType.getConstructor(String.class, int.class).newInstance("UtkaTS-navigation", 0);
            Object eventReceiver = monitorType.getMethod("getInputReceiver", Looper.class, Choreographer.class, listenerType)
                    .invoke(monitor, Looper.getMainLooper(), Choreographer.getInstance(), listener);
            receiver = eventReceiver;
            eventReceiver.getClass().getMethod("setBatchingEnabled", boolean.class).invoke(eventReceiver, false);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("UtkaTS", "Circle to Search input monitor unavailable", e);
            if (monitor != null && receiver == null) {
                try {
                    monitorType.getMethod("dispose").invoke(monitor);
                } catch (ReflectiveOperationException ignored) {
                    Log.w("UtkaTS", "Could not dispose of the input monitor", ignored);
                }
                monitor = null;
            }
        }
    }

    private void handle(Context context, MotionEvent event) throws ReflectiveOperationException {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = false;
            var windowManager = context.getSystemService(WindowManager.class);
            if (windowManager == null) return;
            Rect bounds = windowManager.getMaximumWindowMetrics().getBounds();
            float density = context.getResources().getDisplayMetrics().density;
            if (!launch.isEnabled() || event.getRawY() < bounds.bottom - 18 * density
                    || event.getRawX() < bounds.left + 32 * density
                    || event.getRawX() > bounds.right - 32 * density || !UtkaModule.allowed(context)) return;
            if (!launch.isSearchVisible() && !isSearchTaskOnTop(context)) return;
            downX = event.getRawX();
            downY = event.getRawY();
            tracking = true;
            return;
        }
        if (!tracking) return;
        if (action != MotionEvent.ACTION_MOVE) {
            tracking = false;
            return;
        }
        float upward = downY - event.getRawY();
        float lateral = Math.abs(downX - event.getRawX());
        float threshold = 2 * context.getResources().getDisplayMetrics().density;
        if (upward >= threshold && upward > lateral) {
            tracking = false;
            Object input = inputMonitor.get(monitor);
            if (input != null) {
                launch.cancelPendingLaunch();
                pilfer.invoke(input);
                main.post(() -> dismiss(context));
            }
        } else if (lateral >= threshold || upward <= -threshold) {
            tracking = false;
        }
    }

    private boolean isSearchTaskOnTop(Context context) throws ReflectiveOperationException {
        return searchTaskId(context) >= 0;
    }

    private int searchTaskId(Context context) throws ReflectiveOperationException {
        var manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return -1;
        var tasks = manager.getRunningTasks(1);
        if (tasks.isEmpty()) return -1;
        var task = tasks.get(0);
        return searchTasks.isSearch(task) || launch.wasRecentlyRequested() && SearchRecents.isLens(task.topActivity)
                ? task.taskId : -1;
    }

    private void dismiss(Context context) {
        try {
            if (!UtkaModule.allowed(context)) return;
            int task = searchTaskId(context);
            if (task < 0) {
                launch.dismissSearch(context);
                return;
            }
            Intent intent = new Intent(CLOSE_SEARCH).setPackage(LaunchRequest.GOOGLE).putExtra(CLOSE_TASK_ID, task);
            context.sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
                @Override
                public void onReceive(Context receiverContext, Intent result) {
                    if (getResultCode() == Activity.RESULT_OK) return;
                    try {
                        if (searchTaskId(context) == task) sendBack(context);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        Log.w("UtkaTS", "Could not send Back to Circle to Search", e);
                    }
                }
            }, main, Activity.RESULT_CANCELED, null, null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("UtkaTS", "Could not dismiss Circle to Search", e);
        }
    }

    private void sendBack(Context context) throws ReflectiveOperationException {
        var inputManager = context.getSystemService(InputManager.class);
        if (inputManager == null) return;
        long now = SystemClock.uptimeMillis();
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            KeyEvent back = new KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
            injectEvent.invoke(inputManager, back, 0);
        }
    }
}
