package dev.utkats;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class PhoneSettingsBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action) || Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            PatchSettings.grantPhoneAccess(context);
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            var pending = goAsync();
            UtkaApplication.BACKGROUND.execute(() -> {
                try {
                    if (Diagnostics.previouslyAuthorized(context) && UtkaApplication.missingScope(context).isEmpty()) {
                        DiagnosticsService.ensureRunning(context);
                    }
                } finally {
                    pending.finish();
                }
            });
        }
    }
}
