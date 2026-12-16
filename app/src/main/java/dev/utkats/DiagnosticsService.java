package dev.utkats;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

public final class DiagnosticsService extends Service {
    private static final String CHANNEL = "utka_pre_release_logs";

    static void ensureRunning(Context context) {
        if(!Diagnostics.optedIn(context)) return;
        try {
            context.startForegroundService(new Intent(context, DiagnosticsService.class));
        } catch (IllegalStateException | SecurityException e) {
            Log.w("UtkaTS", "Android deferred the diagnostic service", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Utka G-Patch Logs",
                NotificationManager.IMPORTANCE_LOW));
        var open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        startForeground(73, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_utkats)
                .setContentTitle("Utka G-Patch")
                .setContentText("Идёт локальная запись журнала")
                .setContentIntent(open).setOngoing(true).build());
        UtkaApplication.BACKGROUND.execute(() -> {
            if (!Diagnostics.previouslyAuthorized(this) || !UtkaApplication.missingScope(this).isEmpty()
                    || !Diagnostics.start(this)) {
                stopSelf();
            }
        });
    }

    @Override public void onDestroy(){Diagnostics.stop();super.onDestroy();}
    @Override public int onStartCommand(Intent intent, int flags, int id) { return START_NOT_STICKY; }
    @Override public IBinder onBind(Intent intent) { return null; }
}
