package dev.utkats;

import android.app.ActivityManager;
import android.app.TaskInfo;
import android.content.ComponentName;
import android.content.Intent;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

final class SearchRecents {
    private static final String VIS_ENTRY =
            "com.google.android.apps.search.omnient.host.invocation.lensient.VisProcessSplitEntrypoint";
    private static final String CONTEXTUAL_ENTRY = "com.google.android.apps.lens.ContextualSearchEntrypoint";
    private static final String LENS_OVERLAY = "com.google.android.apps.search.lens.LensientActivity";
    private static final int ANDROID_SYSTEM_UID = 1000;
    private final Method intentExt;
    private final Method callingUid;

    SearchRecents() throws ReflectiveOperationException {
        intentExt = Intent.class.getMethod("getIntentExt");
        callingUid = intentExt.getReturnType().getMethod("getCallingUid");
    }

    List<?> withoutSearch(List<?> tasks) throws ReflectiveOperationException {
        List<Object> visible = new ArrayList<>(tasks.size());
        for (Object task : tasks) {
            if (!(task instanceof ActivityManager.RecentTaskInfo info) || !isSearch(info)) {
                visible.add(task);
            }
        }
        return visible;
    }

    boolean isSearch(TaskInfo task) throws ReflectiveOperationException {
        Intent intent = task.baseIntent;
        return isEntry(task.topActivity) || isEntry(task.baseActivity)
                || (intent != null && (isEntry(intent.getComponent()) || isLensOverlay(intent)));
    }

    private static boolean isEntry(ComponentName component) {
        return component != null && LaunchRequest.GOOGLE.equals(component.getPackageName())
                && (VIS_ENTRY.equals(component.getClassName()) || CONTEXTUAL_ENTRY.equals(component.getClassName()));
    }

    private boolean isLensOverlay(Intent intent) throws ReflectiveOperationException {
        ComponentName component = intent.getComponent();
        return isLens(component) && intent.getAction() == null
                && (Integer) callingUid.invoke(intentExt.invoke(intent)) == ANDROID_SYSTEM_UID;
    }

    static boolean isLens(ComponentName component) {
        return component != null && LaunchRequest.GOOGLE.equals(component.getPackageName())
                && LENS_OVERLAY.equals(component.getClassName());
    }
}
