package dev.utkats;

import android.os.Process;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

final class PhoneCallAudioPermission {
    private static final String TAG = "UtkaPhoneAudio";
    private static final String MODIFY_PHONE_STATE = "android.permission.MODIFY_PHONE_STATE";

    static void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> provider = loader.loadClass("com.android.server.audio.AudioServerPermissionProvider");
        Field packages = provider.getDeclaredField("mPackageMap");
        packages.setAccessible(true);
        var constructor = provider.getDeclaredConstructor(Collection.class, BiPredicate.class, Supplier.class);
        var gate=new ProcessFlag(module,PatchSettings.PHONE_AUDIO);
        module.hook(constructor).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object instance = chain.getThisObject();
            Object[] args = chain.getArgs().toArray();
            @SuppressWarnings("unchecked")
            var platform = (BiPredicate<Integer, String>) args[1];
            BiPredicate<Integer, String> audioPermission = (uid, permission) ->
                    platform.test(uid, permission)
                            || (MODIFY_PHONE_STATE.equals(permission) && isGooglePhone(packages, instance, uid) && allowed(gate));
            args[1] = audioPermission;
            Object result = chain.proceed(args);
            Log.i(TAG, "Google Phone transmit audio policy attached");
            return result;
        });
        Log.i(TAG, "Google Phone transmit audio policy hook installed");
    }

    private static boolean allowed(ProcessFlag gate) {
        try { return gate.enabled(); }
        catch(ReflectiveOperationException | RuntimeException e) { return false; }
    }

    private static boolean isGooglePhone(Field packages, Object provider, int uid) {
        if (uid < Process.FIRST_APPLICATION_UID || uid > Process.LAST_APPLICATION_UID) return false;
        try {
            if (!(packages.get(provider) instanceof Map<?, ?> map)) return false;
            return map.get(uid) instanceof Collection<?> names
                    && names.size() == 1 && names.contains(StockPhoneAudio.PHONE);
        } catch (IllegalAccessException | RuntimeException e) {
            return false;
        }
    }
}
