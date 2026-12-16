package dev.utkats;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import io.github.libxposed.api.XposedModule;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.zip.ZipFile;

final class SystemUiFonts {
    private static final float TILE_SUBTITLE_SCALE = 0.94f;
    private final String apk;
    private final HashMap<Integer, Typeface> faces = new HashMap<>();
    private ByteBuffer upright;
    private ByteBuffer italic;
    private boolean unavailable;

    private SystemUiFonts(String apk) {
        this.apk = apk;
    }

    static void install(XposedModule module) throws ReflectiveOperationException {
        var prefs = module.getRemotePreferences(UtkaApplication.PREFERENCE_GROUP);
        var utils = Class.forName("com.oplus.util.OplusFontUtils");
        var extension = Class.forName("android.graphics.ITypefaceExt");
        var getTypeface = extension.getMethod("getTypeface");
        var current = Platform.field(utils,"sCurrentTypefaces");
        current.setAccessible(true);
        var fonts = new SystemUiFonts(module.getModuleApplicationInfo().sourceDir);

        XposedModule.Hooker preserveWeight = chain -> {
            Object result = chain.proceed();
            if (!prefs.getBoolean(PatchSettings.GOOGLE_SANS, false) || result == null) return result;
            var variants = (Typeface[]) current.get(null);
            if (variants == null) return result;
            for (Typeface variant : variants) {
                if (result == variant) {
                    Object extensionValue = chain.getArg(0);
                    Typeface original = extensionValue == null ? null :
                            (Typeface) getTypeface.invoke(extensionValue);
                    Typeface google = fonts.forTypeface(original == null ? Typeface.DEFAULT : original);
                    return google == null ? result : google;
                }
            }
            return result;
        };
        int installed=0;
        for (Class<?>[] args : new Class<?>[][]{{extension,Paint.class},{extension}}) {
            try {
                var flip=Members.find(utils,"flipTypeface",args);
                if (flip.getReturnType()!=Typeface.class) continue;
                module.hook(flip).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(preserveWeight);
                installed++;
            } catch (NoSuchMethodException absent) { /* Some releases ship only one overload. */ }
        }
        if (installed==0) throw new NoSuchMethodException("No compatible flipTypeface overload");
        module.hook(TextView.class.getDeclaredMethod("onMeasure", int.class, int.class))
                .setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    var view = (TextView) chain.getThisObject();
                    var parent = view.getParent();
                    if (parent instanceof android.widget.TextSwitcher tile
                            && tile.getId() != View.NO_ID
                            && "tile_label_desc".equals(tile.getResources().getResourceEntryName(tile.getId()))) {
                        fitTileSubtitle(view, prefs.getBoolean(PatchSettings.GOOGLE_SANS, false));
                    }
                    return chain.proceed();
                });
    }

    private static void fitTileSubtitle(TextView view, boolean enabled) {
        float scale = view.getTextScaleX();
        if (enabled && scale == 1f) view.setTextScaleX(TILE_SUBTITLE_SCALE);
        if (!enabled && scale == TILE_SUBTITLE_SCALE) view.setTextScaleX(1f);
    }

    private synchronized Typeface forTypeface(Typeface original) {
        if (unavailable) return null;
        int weight = Math.max(400, Math.min(original.getWeight(), 700));
        boolean slanted = original.isItalic();
        int key = slanted ? -weight : weight;
        Typeface cached = faces.get(key);
        if (cached != null) return cached;
        try {
            if (upright == null) {
                try (var zip = new ZipFile(apk)) {
                    upright = GoogleSans.readFont(zip, "UtkaSansUI.ttf");
                    italic = GoogleSans.readFont(zip, "UtkaSansUI-Italic.ttf");
                }
            }
            int slant = slanted ? FontStyle.FONT_SLANT_ITALIC : FontStyle.FONT_SLANT_UPRIGHT;
            var font = GoogleSans.buildFont(slanted ? italic : upright, weight, slant);
            var face = new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build())
                    .setStyle(new FontStyle(weight, slant)).setSystemFallback("sans-serif").build();
            faces.put(key, face);
            Log.i("UtkaTS", "Google Sans SystemUI weight=" + weight + " italic=" + slanted);
            return face;
        } catch (IOException | RuntimeException | LinkageError e) {
            unavailable = true;
            Log.w("UtkaTS", "Using ColorOS Google Sans selection in SystemUI", e);
            return null;
        }
    }
}
