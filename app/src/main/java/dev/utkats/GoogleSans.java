package dev.utkats;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.util.Log;
import android.widget.TextView;
import io.github.libxposed.api.XposedModule;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.ZipFile;

final class GoogleSans {
    private final String apk;
    private final String process;
    private volatile boolean enabled;
    private volatile Typeface[] replacements;
    private volatile boolean unavailable;
    // Android holds weak references to preference listeners.
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> {
        if (key == null || PatchSettings.GOOGLE_SANS.equals(key)) readSetting(prefs);
    };

    private GoogleSans(String apk, String process) {
        this.apk = apk;
        this.process = process;
    }

    static void install(XposedModule module, String process) throws ReflectiveOperationException {
        var patch = new GoogleSans(module.getModuleApplicationInfo().sourceDir, process);
        var prefs = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
        prefs.registerOnSharedPreferenceChangeListener(patch.listener);
        patch.readSetting(prefs);
        module.hook(TextView.class.getDeclaredMethod("setTypeface", Typeface.class))
                .setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    if (patch.enabled && !patch.unavailable) {
                        int style = defaultStyle((Typeface) chain.getArg(0));
                        if (style >= 0) {
                            var fonts = patch.fonts();
                            if (fonts != null) return chain.proceed(new Object[] {fonts[style]});
                        }
                    }
                    return chain.proceed();
                });
    }

    private void readSetting(SharedPreferences prefs) {
        enabled = prefs.getBoolean(PatchSettings.GOOGLE_SANS, false);
    }

    private static int defaultStyle(Typeface font) {
        if (font == null) return Typeface.NORMAL;
        int style = font.getStyle();
        return font == Typeface.defaultFromStyle(style) || font == Typeface.DEFAULT
                || font == Typeface.DEFAULT_BOLD || font == Typeface.SANS_SERIF
                || font == Typeface.create(Typeface.SANS_SERIF, style) ? style : -1;
    }

    private Typeface[] fonts() {
        var cached = replacements;
        return cached != null ? cached : load();
    }

    private synchronized Typeface[] load() {
        if (replacements != null || unavailable) return replacements;
        try (var zip = new ZipFile(apk)) {
            ByteBuffer upright = readFont(zip, "UtkaSansUI.ttf");
            ByteBuffer italic = readFont(zip, "UtkaSansUI-Italic.ttf");
            var family = new FontFamily.Builder(buildFont(upright, 400, FontStyle.FONT_SLANT_UPRIGHT))
                    .addFont(buildFont(upright, 700, FontStyle.FONT_SLANT_UPRIGHT))
                    .addFont(buildFont(italic, 400, FontStyle.FONT_SLANT_ITALIC))
                    .addFont(buildFont(italic, 700, FontStyle.FONT_SLANT_ITALIC))
                    .build();
            var base = new Typeface.CustomFallbackBuilder(family).setSystemFallback("sans-serif").build();
            var fonts = new Typeface[4];
            for (int style = Typeface.NORMAL; style <= Typeface.BOLD_ITALIC; style++) {
                fonts[style] = Typeface.create(base, style);
            }
            replacements = fonts;
            Log.i("UtkaTS", "Google Sans active in " + process);
        } catch (IOException | RuntimeException | LinkageError e) {
            unavailable = true;
            Log.w("UtkaTS", "Using original fonts in " + process, e);
        }
        return replacements;
    }

    static ByteBuffer readFont(ZipFile zip, String name) throws IOException {
        var entry = zip.getEntry("assets/google-sans/" + name);
        if (entry == null) throw new IOException("Missing font " + name);
        try (var stream = zip.getInputStream(entry)) {
            byte[] bytes = stream.readAllBytes();
            var buffer = ByteBuffer.allocateDirect(bytes.length);
            buffer.put(bytes);
            buffer.flip();
            return buffer;
        }
    }

    static Font buildFont(ByteBuffer bytes, int weight, int slant) throws IOException {
        return new Font.Builder(bytes.duplicate())
                .setFontVariationSettings("'wght' " + weight)
                .setWeight(weight)
                .setSlant(slant)
                .build();
    }
}
