package dev.utkats;

import android.app.Application;
import android.content.Context;
import android.util.Log;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public final class UtkaApplication extends Application implements XposedServiceHelper.OnServiceListener {
    static final String PREFERENCE_GROUP = "google_features";
    private static XposedService service;

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override
    public void onServiceBind(XposedService bound) {
        synchronized (UtkaApplication.class) {
            service = bound;
            sync(this);
        }
    }

    @Override
    public void onServiceDied(XposedService dead) {
        synchronized (UtkaApplication.class) {
            if (service == dead) service = null;
        }
    }

    static synchronized void sync(Context context) {
        if (service == null) return;
        try {
            var prefs = service.getRemotePreferences(PREFERENCE_GROUP);
            var edit = prefs.edit();
            boolean changed = false;
            for (String key : PatchSettings.REMOTE_KEYS) {
                boolean value = PatchSettings.local(context, key);
                if (prefs.getBoolean(key, !value) == value) continue;
                edit.putBoolean(key, value);
                changed = true;
            }
            if (changed && edit.commit()) {
                Log.i("UtkaTS", "Google feature settings synchronized with LSPosed");
            }
        } catch (RuntimeException e) {
            Log.w("UtkaTS", "LSPosed settings synchronization unavailable", e);
        }
    }
}
