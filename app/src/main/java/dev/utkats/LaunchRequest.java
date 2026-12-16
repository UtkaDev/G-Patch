package dev.utkats;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import java.lang.reflect.Method;

final class LaunchRequest {
    static final String GOOGLE = "com.google.android.googlequicksearchbox";
    static final String GOOGLE_INTERACTOR = GOOGLE
            + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    static final String INTERACTOR_SETTING = "voice_interaction_service";
    private static final String TAG = "UtkaTS";
    private static final int SHOW_SOURCE_ASSIST_GESTURE = 1 << 2;
    private static final long REPEAT_GUARD_MS = 350;
    private static final long READY_POLL_MS = 80;
    private static final long SESSION_TRANSITION_MS = 72;
    private static final long SEARCH_TASK_TIMEOUT_MS = 8000;
    private static final int READY_POLLS = 15;
    private static final long DISCLOSURE_TIMEOUT_MS = 500;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GoogleWarmup warmup = new GoogleWarmup(handler);
    private volatile long lastAccepted = -REPEAT_GUARD_MS;
    private long disclosureDeadline;
    private boolean pending;
    private int launchId;
    private volatile long visibilityDeadline;
    private volatile boolean searchVisible;
    private final Method getService;
    private final Method asInterface;
    private final Method show;
    private final Method hideSession;
    private final Method closeSession;
    private final Method activeService;
    private boolean listeningForUnlock;
    private volatile boolean enabled = true;
    private long searchTaskDeadline;
    private int searchTaskId = -1;
    private volatile boolean sessionSettled;
    private final NavigationCapture navigationCapture;
    private View navigationHandle;
    private java.util.function.LongSupplier touchStart = () -> -1;
    private long requestTouch = -1;

    void setTouchStart(java.util.function.LongSupplier touchStart) {
        this.touchStart = touchStart;
    }

    LaunchRequest(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> manager = Class.forName("com.android.internal.app.IVoiceInteractionManagerService", false, loader);
        Class<?> callback = Class.forName("com.android.internal.app.IVoiceInteractionSessionShowCallback", false, loader);
        getService = Class.forName("android.os.ServiceManager", false, loader).getMethod("getService", String.class);
        asInterface = Class.forName(manager.getName() + "$Stub", false, loader).getMethod("asInterface", IBinder.class);
        show = manager.getMethod("showSessionForActiveService", Bundle.class, int.class, String.class,
                callback, IBinder.class);
        hideSession = manager.getMethod("hideSessionFromSession", IBinder.class);
        closeSession = manager.getMethod("hideCurrentSession");
        activeService = manager.getMethod("getActiveServiceComponentName");
        NavigationCapture capture = null;
        try {
            capture = new NavigationCapture();
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Navigation screenshot exclusion unavailable", e);
        }
        navigationCapture = capture;
    }

    void prepare(Context context) {
        if (listeningForUnlock) return;
        Context app = context.getApplicationContext();
        listeningForUnlock = true;
        enabled = PatchSettings.read(app, PatchSettings.CTS);
        PatchSettings.observe(app, () -> {
            enabled = PatchSettings.read(app, PatchSettings.CTS);
            prepareInBackground(app);
            if (!enabled && navigationCapture != null) navigationCapture.restore();
        });
        var filter = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent intent) {
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                    cancelPendingLaunch();
                } else {
                    handler.post(() -> {
                        if (Intent.ACTION_USER_UNLOCKED.equals(intent.getAction())) {
                            enabled = PatchSettings.read(app, PatchSettings.CTS);
                        }
                        prepareInBackground(app);
                    });
                }
            }
        }, filter, Context.RECEIVER_NOT_EXPORTED);
        app.getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(INTERACTOR_SETTING), false, new ContentObserver(handler) {
                    @Override
                    public void onChange(boolean selfChange) {
                        prepareInBackground(app);
                    }
                });
        handler.post(() -> prepareInBackground(app));
    }

    private void prepareInBackground(Context context) {
        var power = context.getSystemService(PowerManager.class);
        if (enabled && power != null && prepareAssistant(context)) {
            warmup.prepare(context);
        } else {
            cancelPendingLaunch();
            warmup.release();
        }
    }

    private boolean prepareAssistant(Context context) {
        var users = context.getSystemService(UserManager.class);
        if (users == null || !users.isUserUnlocked()) return false;
        var resolver = context.getContentResolver();
        String current = Settings.Secure.getString(resolver, INTERACTOR_SETTING);
        if (isGoogle(current)) return true;
        if (current != null && !current.isEmpty()) return false;
        String chosen = Settings.Secure.getString(resolver, "assistant");
        return GOOGLE_INTERACTOR.equals(chosen)
                && Settings.Secure.putString(resolver, INTERACTOR_SETTING, chosen);
    }

    boolean start(Context context, View handle) throws ReflectiveOperationException {
        if (!enabled) return false;
        if (pending || SystemClock.elapsedRealtime() - lastAccepted < REPEAT_GUARD_MS) return true;
        Screen origin = foreground(context);
        if (isSearchScreen(origin)) return true;
        if (!prepareAssistant(context)) return false;

        navigationHandle = handle;
        requestTouch = touchStart.getAsLong();
        int id = ++launchId;
        pending = true;
        var app = context.getApplicationContext();
        Runnable request = () -> launchWhenReady(context, origin, id, READY_POLLS, true);
        handler.post(() -> {
            warmup.prepare(app);
            request.run();
        });
        return true;
    }

    private void launchWhenReady(Context context, Screen origin, int id, int polls, boolean reset) {
        if (id != launchId) return;
        pending = false;
        try {
            if (!canLaunchOn(context, origin)) return;
            Object service = voiceService();
            if (service == null || !isGoogle((ComponentName) activeService.invoke(service))) {
                if (polls > 0) {
                    pending = handler.postDelayed(() -> launchWhenReady(context, origin, id, polls - 1, reset),
                            READY_POLL_MS);
                }
                return;
            }
            // Clear a stale session before sending the only show request for this hold.
            if (reset && !sessionSettled && Boolean.TRUE.equals(hideSession.invoke(service, (Object) null))) {
                pending = handler.postDelayed(() -> launchWhenReady(context, origin, id, polls, false),
                        SESSION_TRANSITION_MS);
                return;
            }
            if (!requestSession(context, service)) Log.w(TAG, "Google declined the Circle to Search request");
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Could not request a Google session", e);
        }
    }
    private boolean canLaunchOn(Context context, Screen origin) {
        return enabled && UtkaModule.allowed(context) && isGoogle(Settings.Secure.getString(context.getContentResolver(),
                INTERACTOR_SETTING)) && (origin == null || origin.equals(foreground(context)));
    }

    boolean isEnabled() {
        return enabled && !Safety.blocked(PatchSettings.CTS);
    }

    private static Screen foreground(Context context) {
        var manager = context.getSystemService(ActivityManager.class);
        if (manager == null) return null;
        var tasks = manager.getRunningTasks(1);
        if (tasks.isEmpty() || tasks.get(0).topActivity == null) return null;
        return new Screen(tasks.get(0).taskId, tasks.get(0).topActivity);
    }

    private static boolean isSearchScreen(Screen screen) {
        return screen != null && SearchRecents.isLens(screen.component);
    }

    private record Screen(int taskId, ComponentName component) {}

    static boolean isGoogle(String component) {
        return isGoogle(component == null ? null : ComponentName.unflattenFromString(component));
    }

    private static boolean isGoogle(ComponentName component) {
        return component != null && GOOGLE.equals(component.getPackageName());
    }

    boolean consumeDisclosure() {
        if (SystemClock.elapsedRealtime() >= disclosureDeadline) return false;
        disclosureDeadline = 0;
        return true;
    }

    void onWindowVisibilityChanged(boolean visible) {
        if (visible) sessionSettled = false;
        searchVisible = visible && (searchVisible || SystemClock.elapsedRealtime() < visibilityDeadline);
        if (searchVisible) visibilityDeadline = 0;
    }

    boolean isSearchVisible() {
        return searchVisible;
    }

    boolean wasRecentlyRequested() {
        return SystemClock.elapsedRealtime() - lastAccepted < 3000;
    }

    void onSearchTaskOpened(int taskId) {
        if (SystemClock.elapsedRealtime() >= searchTaskDeadline) return;
        searchTaskId = taskId;
        searchTaskDeadline = 0;
        if (requestTouch >= 0) {
            Log.i(TAG, "Circle to Search activity from touch: " + (SystemClock.uptimeMillis() - requestTouch) + " ms");
        }
    }

    void onSearchTaskRemoved(Context context, int taskId) {
        if (searchTaskId != taskId) return;
        searchTaskId = -1;
        if (pending || !isGoogle(Settings.Secure.getString(context.getContentResolver(), INTERACTOR_SETTING))) {
            return;
        }
        try {
            Object service = voiceService();
            if (service != null && Boolean.TRUE.equals(hideSession.invoke(service, (Object) null))) {
                sessionSettled = true;
                Log.d(TAG, "Settled the Google session after closing Circle to Search");
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Could not settle the Google session after closing Circle to Search", e);
        }
    }

    void dismissSearch(Context context) {
        cancelPendingLaunch();
        handler.post(() -> {
            if (!searchVisible || !UtkaModule.allowed(context) || !isGoogle(Settings.Secure.getString(
                    context.getContentResolver(), INTERACTOR_SETTING))) return;
            try {
                Object service = voiceService();
                if (service != null) {
                    closeSession.invoke(service);
                    Log.d(TAG, "Asked Google to close Circle to Search");
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.w(TAG, "Could not close Circle to Search", e);
            }
        });
    }

    void cancelPendingLaunch() {
        launchId++;
        pending = false;
    }

    private Object voiceService() throws ReflectiveOperationException {
        Object binder = getService.invoke(null, "voiceinteraction");
        return binder == null ? null : asInterface.invoke(null, binder);
    }

    private boolean requestSession(Context context, Object service) throws ReflectiveOperationException {
        if (service == null) return false;
        long now = SystemClock.elapsedRealtime();
        Bundle args = new Bundle();
        args.putInt("omni.entry_point", 1);
        args.putInt("invocation_type", 8);
        args.putLong("invocation_time_ms", now);
        visibilityDeadline = now + 3000;
        boolean accepted = false;
        if (navigationCapture != null) navigationCapture.exclude(navigationHandle);
        try {
            accepted = Boolean.TRUE.equals(show.invoke(service, args, SHOW_SOURCE_ASSIST_GESTURE,
                    context.getAttributionTag(), null, null));
        } finally {
            if (!accepted && navigationCapture != null) navigationCapture.restore();
        }
        if (accepted) {
            lastAccepted = now;
            sessionSettled = false;
            searchTaskId = -1;
            searchTaskDeadline = now + SEARCH_TASK_TIMEOUT_MS;
            disclosureDeadline = SystemClock.elapsedRealtime() + DISCLOSURE_TIMEOUT_MS;
            Log.d(TAG, "Google accepted the Circle to Search session"
                    + (requestTouch < 0 ? "" : " after " + (SystemClock.uptimeMillis() - requestTouch) + " ms from touch"));
        }
        if (!accepted) visibilityDeadline = 0;
        return accepted;
    }
}

