package dev.utkats;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

final class GoogleWarmup {
    private static final String TAG = "UtkaTS";
    private static final String PROCESS = LaunchRequest.GOOGLE + ":googleapp";
    private static final String PUBLIC_SEARCH = "com.google.android.apps.gsa.publicsearch.IPublicSearchService";
    private static final ComponentName COMPONENT = new ComponentName(LaunchRequest.GOOGLE,
            "com.google.android.apps.gsa.publicsearch.classicless.ClassicLessPublicSearchService");
    private static final long CONNECTION_TIMEOUT_MS = 4_000;
    private static final long GESTURE_TIMEOUT_MS = 80;
    private final Handler handler;
    private WarmConnection active;
    private Context application;
    private boolean enabled;
    private long reconnectDelay = 500;
    private final Runnable reconnect = () -> {
        if (enabled && application != null) connect(application);
    };

    GoogleWarmup(Handler handler) {
        this.handler = handler;
    }

    void prepare(Context context) {
        application = context.getApplicationContext();
        enabled = true;
        connect(context);
    }

    void release() {
        enabled = false;
        handler.removeCallbacks(reconnect);
        if (active != null) active.disconnect();
    }

    void whenReady(Context context, Runnable launch) {
        WarmConnection connection = connect(context);
        if (connection == null || connection.ready) {
            launch.run();
            return;
        }
        connection.afterConnect = launch;
        handler.postDelayed(connection.launchPending, GESTURE_TIMEOUT_MS);
    }

    private WarmConnection connect(Context context) {
        if (active != null) return active;
        try {
            var service = context.getPackageManager().getServiceInfo(COMPONENT, 0);
            if (!service.exported || !PROCESS.equals(service.processName)) return null;
            // SystemUI owns the binding so Google survives ordinary idle process cleanup.
            var connection = new WarmConnection(context);
            int flags = Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT | Context.BIND_NOT_FOREGROUND;
            if (context.bindService(new Intent(PUBLIC_SEARCH).setComponent(COMPONENT), connection, flags)) {
                active = connection;
                Log.d(TAG, "Requested the Google overlay process for background warmup");
                handler.postDelayed(connection.timeout, CONNECTION_TIMEOUT_MS);
                return connection;
            }
            connection.disconnect();
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            Log.d(TAG, "Google background warmup unavailable", e);
        }
        return null;
    }

    private final class WarmConnection implements ServiceConnection {
        private final Context context;
        private final Runnable timeout = this::disconnect;
        private final Runnable launchPending = this::runPending;
        private boolean ready;
        private Runnable afterConnect;

        WarmConnection(Context context) {
            this.context = context;
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            ready = true;
            reconnectDelay = 500;
            handler.removeCallbacks(timeout);
            Log.d(TAG, "Google overlay is bound to SystemUI");
            runPending();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            ready = false;
            handler.postDelayed(timeout, CONNECTION_TIMEOUT_MS);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            disconnect();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            disconnect();
        }

        private void disconnect() {
            if (active == this) active = null;
            handler.removeCallbacks(timeout);
            handler.removeCallbacks(launchPending);
            try {
                context.unbindService(this);
            } catch (IllegalArgumentException e) {
                Log.d(TAG, "Google warmup connection was already released");
            }
            runPending();
            if (enabled) retryConnection();
        }

        private void runPending() {
            handler.removeCallbacks(launchPending);
            Runnable request = afterConnect;
            afterConnect = null;
            if (request != null) request.run();
        }
    }

    private void retryConnection() {
        if (!enabled || handler.hasCallbacks(reconnect)) return;
        handler.postDelayed(reconnect, reconnectDelay);
        reconnectDelay = Math.min(30_000, reconnectDelay * 2);
    }
}
