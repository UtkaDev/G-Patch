package dev.utkats;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.util.concurrent.atomic.AtomicInteger;

/** Restart only the selected OEM home, once per committed group of changes. */
final class LauncherRestart {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicInteger revision = new AtomicInteger();

    static void request(Context app) {
        int token = revision.incrementAndGet();
        MAIN.postDelayed(() -> UtkaApplication.BACKGROUND.execute(() -> {
            if (revision.get() != token) return;
            boolean ok = false;
            try {
                var home = app.getPackageManager().resolveActivity(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
                if (home != null && home.activityInfo != null && GoogleDock.host(home.activityInfo.packageName)) {
                    String pkg = home.activityInfo.packageName;
                    int uid = home.activityInfo.applicationInfo.uid;
                    if (uid > 0 && revision.get() == token) {
                        ok = Safety.root("pkg=" + pkg + "\nowner=" + uid + "\n" + RESTART);
                    }
                }
            } catch (RuntimeException e) {
                Log.w("UtkaTS", "Cannot resolve active home", e);
            }
            if (!ok && revision.get() == token) MAIN.post(() ->
                Toast.makeText(app, "Не удалось перезапустить системный лаунчер", Toast.LENGTH_LONG).show());
        }), 280);
    }

    // Avoid force-stop's persistent stopped state. Android usually restarts HOME
    // itself. If it does not, launch HOME explicitly and return to the settings.
    private static final String RESTART = """
        user=$(am get-current-user) || exit 1
        home=$(cmd package resolve-activity --brief --user "$user" -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)
        [ "${home%%/*}" = "$pkg" ] || exit 1
        current() {
          for pid in $(pidof "$pkg"); do
            [ "$(stat -c %u /proc/$pid)" = "$owner" ] || continue
            [ "$(tr -d '\\000' < /proc/$pid/cmdline)" = "$pkg" ] || continue
            echo "$pid"; return
          done
        }
        old=$(current)
        if [ -n "$old" ]; then
          kill -TERM "$old" || exit 1
          for i in 1 2 3 4 5 6 7 8 9 10; do
            sleep 0.15
            now=$(current)
            [ -n "$now" ] && [ "$now" != "$old" ] && break
          done
          if [ "$now" = "$old" ] && [ "$(current)" = "$old" ]; then
            kill -KILL "$old" || exit 1
            sleep 0.3
          fi
        fi
        if [ -z "$(current)" ]; then
          back=$(dumpsys window | grep -m1 'mCurrentFocus=.*dev.utkats/' || :)
          am start -W --user "$user" -a android.intent.action.MAIN -c android.intent.category.HOME -n "$home" >/dev/null || exit 1
          if [ -n "$back" ]; then
            am start --user "$user" --activity-reorder-to-front -n dev.utkats/.MainActivity >/dev/null
          fi
        fi
        now=$(current)
        [ -n "$now" ] && [ "$old" != "$now" ] || exit 1
        log -t UtkaTS "Dock restart $pkg $old -> $now"
        """;
}
