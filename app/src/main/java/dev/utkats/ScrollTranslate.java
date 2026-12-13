package dev.utkats;

import android.content.Context;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.FieldsMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.query.matchers.MethodsMatcher;

final class ScrollTranslate {
    static void install(XposedModule module, ClassLoader loader, String apk, ProcessFlag settings)
            throws ReflectiveOperationException {
        System.load(new File(module.getModuleApplicationInfo().nativeLibraryDir,
                System.mapLibraryName("dexkit")).getAbsolutePath());
        try (var dex = DexKitBridge.create(apk)) {
            var configs = dex.findClass(FindClass.create().matcher(ClassMatcher.create()
                    .usingStrings("com.google.android.feature.CONTEXTUAL_SEARCH_LIVE_TRANSLATE")
                    .fields(FieldsMatcher.create().add(FieldMatcher.create().type(Context.class)))
                    .methods(MethodsMatcher.create().add(MethodMatcher.create().name("<init>").paramCount(38, 45)))));
            if (configs.size() != 1) throw new IllegalStateException("Ambiguous live translation configuration");
            Class<?> config = configs.get(0).getInstance(loader);
            var candidates = dex.findClass(FindClass.create().matcher(ClassMatcher.create().fieldCount(4)
                    .fields(FieldsMatcher.create().add(FieldMatcher.create().type(config)))));
            Method gate = null;
            Field feature = null;
            Field state = null;
            Field active = null;
            Field invocation = null;
            Field policy = null;
            Method excluded = null;
            for (var candidate : candidates) {
                var methods = dex.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(candidate.getName()).returnType(boolean.class).paramCount(0)));
                if (methods.size() != 1) continue;
                var data = methods.get(0);
                Field featureField = null;
                for (var use : data.getUsingFields()) {
                    var field = use.getField();
                    if (config.getName().equals(field.getDeclaredClassName()) && "boolean".equals(field.getTypeName())) {
                        featureField = field.getFieldInstance(loader);
                    }
                }
                if (featureField == null) continue;
                Class<?> entry = candidate.getInstance(loader);
                Field invocationField = field(entry, "b");
                Field policyField = field(entry, "d");
                Field stateField = field(entry, "c");
                Method exclusion;
                try {
                    exclusion = policyField.getType().getDeclaredMethod("a", invocationField.getType());
                } catch (NoSuchMethodException e) {
                    continue;
                }
                if (exclusion.getReturnType() != boolean.class) continue;
                if (gate != null) throw new IllegalStateException("Ambiguous live translation action");
                gate = data.getMethodInstance(loader);
                feature = featureField;
                state = stateField;
                active = field(stateField.getType(), "d");
                invocation = invocationField;
                policy = policyField;
                excluded = exclusion;
            }
            if (gate == null) throw new IllegalStateException("Live translation action unavailable");
            Field featureFlag = feature;
            featureFlag.setAccessible(true);
            for (var constructor : config.getDeclaredConstructors()) {
                if (constructor.getParameterCount() == 0 || constructor.getParameterTypes()[0] != Context.class) continue;
                module.hook(constructor).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    if (settings.enabled()) featureFlag.setBoolean(chain.getThisObject(), true);
                    return result;
                });
            }
            Field stateField = state, activeField = active, invocationField = invocation, policyField = policy;
            Method exclusion = excluded;
            exclusion.setAccessible(true);
            module.hook(gate).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                if (!settings.enabled()) return chain.proceed();
                Object entry = chain.getThisObject();
                return !Boolean.TRUE.equals(exclusion.invoke(policyField.get(entry), invocationField.get(entry)))
                        && !activeField.getBoolean(stateField.get(entry));
            });
            installConsent(module, loader, dex, settings);
            Log.i("UtkaTS", "Scroll to Translate resolved " + config.getName() + " / " + gate.getDeclaringClass().getName());
        }
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field result = owner.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static void installConsent(XposedModule module, ClassLoader loader, DexKitBridge dex, ProcessFlag settings)
            throws ReflectiveOperationException {
        var create = MediaProjectionManager.class.getMethod("createScreenCaptureIntent");
        var methods = dex.findMethod(FindMethod.create().matcher(MethodMatcher.create().name("onCreate")
                .paramTypes(Bundle.class).invokeMethods(MethodsMatcher.create().add(MethodMatcher.create(create)))));
        if (methods.size() != 1) {
            Log.w("UtkaTS", "Default-display translation consent hook unavailable");
            return;
        }
        var consent = new ThreadLocal<Boolean>();
        module.hook(methods.get(0).getMethodInstance(loader))
                .setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    if (!settings.enabled()) return chain.proceed();
                    consent.set(true);
                    try {
                        return chain.proceed();
                    } finally {
                        consent.remove();
                    }
                });
        module.hook(create).setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
            if (!Boolean.TRUE.equals(consent.get())) return chain.proceed();
            consent.remove();
            return ((MediaProjectionManager) chain.getThisObject()).createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay());
        });
    }
}
