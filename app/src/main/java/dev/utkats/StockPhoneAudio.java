package dev.utkats;

import android.content.pm.ApplicationInfo;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.File;
import java.lang.reflect.Method;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;

final class StockPhoneAudio {
    static final String PHONE = "com.google.android.dialer";
    private static final String TAG = "UtkaPhoneAudio";
    private static final String SONIC_GATE = "com/android/dialer/sonic/impl/SonicEnabledFn";

    static void install(XposedModule module, ClassLoader loader, ApplicationInfo dialer)
            throws ReflectiveOperationException {
        var nativeDir = module.getModuleApplicationInfo().nativeLibraryDir;
        System.load(new File(nativeDir, System.mapLibraryName("dexkit")).getAbsolutePath());
        Class<?> gate;
        try (var dex = DexKitBridge.create(dialer.sourceDir)) {
            // Locate the stock eligibility predicate by its stable log tag, as in DialerPatch.
            var matches = dex.findClass(FindClass.create().matcher(ClassMatcher.create().usingStrings(SONIC_GATE)));
            if (matches.size() != 1) {
                Log.i(TAG, "Expected one SonicEnabledFn class, found " + matches.size());
                return;
            }
            gate = matches.get(0).getInstance(loader);
        }

        Method target = findPredicate(gate);
        if (target == null) {
            Log.w(TAG, "No unambiguous Audio Emoji predicate in " + gate.getName());
            return;
        }
        var setting = new ProcessFlag(module, PatchSettings.PHONE_AUDIO);
        module.hook(target).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain ->
                setting.enabledAfterUnlock() ? true : chain.proceed());
        Log.i(TAG, "Stock Audio Emoji hook installed for " + gate.getName());
    }

    private static Method findPredicate(Class<?> gate) {
        Method candidate = null;
        int count = 0;
        for (Method method : gate.getDeclaredMethods()) {
            if (method.getReturnType() != boolean.class || method.getParameterCount() != 0) continue;
            if (method.getName().equals("a")) return method;
            candidate = method;
            count++;
        }
        return count == 1 ? candidate : null;
    }
}
