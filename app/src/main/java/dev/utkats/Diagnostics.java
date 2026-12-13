package dev.utkats;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

final class Diagnostics {
    private static final String FILTER = "-b main -b system -v threadtime -s UtkaTS:D UtkaPhoneAudio:D";
    static final int FILE_COUNT = 4;

    static boolean previouslyAuthorized(Context context) {
        return context.createDeviceProtectedStorageContext().getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
                .getBoolean("root_verified", false);
    }

    static boolean hasPreviousCapture(Context context) {
        return new File(dataDirectory(context), "collect.lock").isFile();
    }

    static boolean checkRoot(Context context) {
        boolean granted = root("test \"$(id -u)\" = 0", null, 20);
        context.createDeviceProtectedStorageContext().getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
                .edit().putBoolean("root_verified", granted).apply();
        return granted;
    }

    static boolean start(Context context) {
        File directory = dataDirectory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) return false;
        String capture = """
                umask 077
                export LC_ALL=C
                : >>collect.lock
                exec <collect.lock
                flock -n 0 || exit 0
                bytes=$(wc -c <utka.log 2>/dev/null) || bytes=0
                printf '' >>utka.log
                /system/bin/logcat -T 300 %s |
                while IFS= read -r line; do
                    [ -f collect.lock ] || break
                    bytes=$((bytes + ${#line} + 1))
                    if [ "$bytes" -ge 262144 ]; then
                        [ ! -f utka.log.2 ] || mv -f utka.log.2 utka.log.3
                        [ ! -f utka.log.1 ] || mv -f utka.log.1 utka.log.2
                        mv -f utka.log utka.log.1
                        bytes=$((${#line} + 1))
                    fi
                    printf '%%s\n' "$line" >>utka.log || break
                done
                """.formatted(FILTER);
        boolean started = root("cd " + quote(directory.getAbsolutePath()) + " || exit 1; "
                + "/system/bin/nohup /system/bin/sh -c " + quote(capture)
                + " </dev/null >/dev/null 2>&1 & "
                + "sleep 1; test -f utka.log && ! flock -n 0 <collect.lock", null, 4);
        if (started) Log.i("UtkaTS", "Utka G-Patch diagnostic logging ready");
        return started;
    }

    static File exports(Context context) {
        return new File(context.getFilesDir(), "log-exports");
    }

    static String fileName(int index) {
        return index == 0 ? "utka-latest.log" : "utka-previous-" + index + ".log";
    }

    static File snapshot(Context context, boolean history) throws IOException {
        File directory = exports(context);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Log export directory unavailable");
        File source = dataDirectory(context);
        for (int index = 0; index < (history ? FILE_COUNT : 1); index++) {
            File output = new File(directory, fileName(index));
            File staging = File.createTempFile("capture-", ".tmp", directory);
            try {
                File input = new File(source, index == 0 ? "utka.log" : "utka.log." + index);
                boolean copied = root("cat " + quote(input.getAbsolutePath()), staging, 5);
                if ((!copied || staging.length() == 0) && index == 0) {
                    copied = root("/system/bin/logcat -d -t 300 " + FILTER, staging, 5);
                }
                if (copied) Files.move(staging.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else if (index == 0) throw new IOException("Diagnostic log unavailable");
            } finally {
                Files.deleteIfExists(staging.toPath());
            }
        }
        return new File(directory, fileName(0));
    }

    private static File dataDirectory(Context context) {
        return new File(context.createDeviceProtectedStorageContext().getFilesDir(), "utka-diagnostics");
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    private static boolean root(String command, File output, int timeout) {
        Process process = null;
        try {
            File discard = new File("/dev/null");
            var builder = new ProcessBuilder("su", "-c", command)
                    .redirectError(discard)
                    .redirectOutput(output == null ? discard : output);
            process = builder.start();
            process.getOutputStream().close();
            return process.waitFor(timeout, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException | RuntimeException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
