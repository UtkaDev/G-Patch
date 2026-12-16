package dev.utkats;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.util.WeakHashMap;

final class StockGoogleSearch {

    static void install(XposedModule module, ClassLoader loader, android.content.pm.ApplicationInfo google) throws ReflectiveOperationException {
        if(!Safety.blocked(PatchSettings.CTS))try{ installNavigation(module,loader); }
        catch(ReflectiveOperationException | LinkageError | RuntimeException e){
            Log.w("UtkaTS","Search navigation unavailable",e);
        }
        if(Safety.blocked(PatchSettings.TRANSLATE))return;
        var settings = new ProcessFlag(module, PatchSettings.TRANSLATE);
        try {
            ScrollTranslate.install(module, loader, google.sourceDir, settings);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w("UtkaTS", "Scroll to Translate implementation unavailable", e);
        }
        try {
            TranslationOverlay.install(module, loader, settings);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("UtkaTS", "Live translation capture exclusion unavailable", e);
        }
        Log.i("UtkaTS", "Stock Google Search hooks installed");
    }

    private static void installNavigation(XposedModule module,ClassLoader loader) throws ReflectiveOperationException {
        var activityClass = loader.loadClass("com.google.android.apps.search.lens.LensientActivity");
        var receivers = new WeakHashMap<Activity, BroadcastReceiver>();
        var intentExt = Intent.class.getMethod("getIntentExt");
        var callingUid = intentExt.getReturnType().getMethod("getCallingUid");
        var destroy=activityClass.getDeclaredMethod("onDestroy");
        module.hook(activityClass.getDeclaredMethod("onStart"))
                .setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    var activity = (Activity) chain.getThisObject();
                    if (receivers.containsKey(activity)
                            || (int) callingUid.invoke(intentExt.invoke(activity.getIntent())) != 1000) return result;
                    var receiver = new BroadcastReceiver() {
                        @Override
                        public void onReceive(Context context, Intent intent) {
                            if (activity.isFinishing() || activity.isDestroyed()
                                    || intent.getIntExtra(SearchNavigation.CLOSE_TASK_ID, -1) != activity.getTaskId()) return;
                            setResultCode(Activity.RESULT_OK);
                            activity.onBackPressed();
                        }
                    };
                    activity.registerReceiver(receiver, new IntentFilter(SearchNavigation.CLOSE_SEARCH),
                            SearchNavigation.SYSTEM_UI_PERMISSION, null, Context.RECEIVER_EXPORTED);
                    receivers.put(activity, receiver);
                    return result;
                });
        module.hook(destroy)
                .setExceptionMode(XposedModule.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    var activity = (Activity) chain.getThisObject();
                    var receiver = receivers.remove(activity);
                    if (receiver != null) activity.unregisterReceiver(receiver);
                    return chain.proceed();
                });
    }
}
