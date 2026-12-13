package dev.utkats;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;

final class ColorOsFont {
    private static final String FIRMWARE = "ColorOS"
            + "ColorOS";
    private static final String ROOT_SCRIPT = """
            set -eu
            folder=/data/format_unclear/font
            custom="$folder/Customized-Regular.ttf"
            expected=24e68f58435f485ca9ca5b22a84c5cd623007d982126b8f47dfa4504e779bcd2
            previous=d0a87d835a944b8b40d0e82a5651bb59ab97b936a2aeed5946eb57e7b2a3a90a
            test -d "$folder" && test ! -L "$folder"
            check_font() {
                test ! -L "$1" && test -f "$1" &&
                    test "$(sha256sum "$1" | cut -d ' ' -f 1)" = "$2"
            }
            reload_font() {
                CLASSPATH="$UTKA_APK" /system/bin/app_process /system/bin dev.utkats.ColorOsFont
            }
            if [ "${UTKA_ENABLE}" = 0 ]; then
                if [ -e "$custom" ] || [ -L "$custom" ]; then
                    check_font "$custom" "$expected" || check_font "$custom" "$previous"
                    stage=$(mktemp "$folder/.utka-google-sans-XXXXXX")
                    mv "$custom" "$stage"
                    if reload_font; then
                        rm "$stage"
                    else
                        mv "$stage" "$custom"
                        exit 1
                    fi
                fi
                exit
            fi
            replace=0
            if [ -e "$custom" ] || [ -L "$custom" ]; then
                if check_font "$custom" "$expected"; then
                    cat > /dev/null
                    exit
                fi
                check_font "$custom" "$previous"
                replace=1
            fi
            for name in ColorOS-Regular.ttf ColorOS-Medium.ttf; do
                test ! -e "$folder/$name" && test ! -L "$folder/$name"
            done
            stage=$(mktemp "$folder/.utka-google-sans-XXXXXX")
            trap 'rm -f "$stage" "${stage}.old"' EXIT
            cat > "$stage"
            check_font "$stage" "$expected"
            chmod 0644 "$stage"
            chown system:system "$stage"
            restorecon "$stage"
            case "$(ls -Z "$stage")" in *:oem_font_data_file:*) ;; *) exit 1 ;; esac
            if [ "$replace" = 1 ]; then
                ln "$custom" "${stage}.old"
                mv -f "$stage" "$custom"
            else
                ln "$stage" "$custom"
            fi
            if ! reload_font; then
                if [ "$replace" = 1 ]; then
                    mv -f "${stage}.old" "$custom"
                else
                    rm "$custom"
                fi
                reload_font || true
                exit 1
            fi
            """;

    static boolean supportedDevice() {
        return FIRMWARE.equals(Build.FINGERPRINT)
                && Process.myUserHandle().equals(UserHandle.getUserHandleForUid(0));
    }

    static synchronized boolean prepare(Context context, boolean enabled) {
        try {
            var process = new ProcessBuilder("su", "-c",
                    "UTKA_APK='" + context.getApplicationInfo().sourceDir.replace("'", "'\"'\"'") + "'\n"
                            + "UTKA_ENABLE=" + (enabled ? "1" : "0") + "\n" + ROOT_SCRIPT)
                    .redirectErrorStream(true).start();
            try (var stdin = process.getOutputStream()) {
                if (enabled) {
                    try (var font = context.getAssets().open("google-sans/UtkaSansUI.ttf")) {
                        font.transferTo(stdin);
                    }
                }
            } catch (java.io.IOException pipeClosed) {
                Log.d("UtkaTS", "Native font command closed input", pipeClosed);
            }
            boolean finished = process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            if (process.exitValue() != 0) {
                Log.w("UtkaTS", "Native font preparation failed: "
                        + new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                return false;
            }
            Log.i("UtkaTS", "ColorOS native font file " + (enabled ? "installed" : "removed"));
            return true;
        } catch (Exception e) {
            Log.w("UtkaTS", "Native font preparation unavailable", e);
            return false;
        }
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        if (Process.myUid() != 0 || !supportedDevice()) throw new SecurityException("Unsupported root session");
        var manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        var contract = Class.forName("android.app.IActivityManager");
        var config = (Configuration) contract.getMethod("getConfiguration").invoke(manager);
        var extras = config.getClass().getMethod("getOplusExtraConfiguration").invoke(config);
        var flip = extras.getClass().getField("mFlipFont");
        int next = (flip.getInt(extras) + 1) % 10_001;
        flip.setInt(extras, next == 255 ? 256 : next);
        if (!Boolean.TRUE.equals(contract.getMethod("updateConfiguration", Configuration.class)
                .invoke(manager, config))) {
            throw new IllegalStateException("ColorOS rejected the font configuration");
        }
    }

}
