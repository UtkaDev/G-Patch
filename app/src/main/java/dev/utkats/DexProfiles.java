package dev.utkats;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import java.io.File;
import java.util.List;

/** Scan outside the launcher, and never cache a process-specific Method in preferences. */
final class DexProfiles {
    static final String BACK = "dock_back_v1";
    static String stamp(String apk) {
        File file = new File(apk);
        return file.length() + "-" + file.lastModified();
    }

    static void prepare(Context ctx, SharedPreferences prefs) {
        try {
            var pm = ctx.getPackageManager();
            var home = pm.resolveActivity(new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME), 0);
            if (home == null || home.activityInfo == null || !GoogleDock.host(home.activityInfo.packageName)) return;
            String apk = home.activityInfo.applicationInfo.sourceDir;
            String key = stamp(apk);
            if (prefs.getString(BACK,"").startsWith(key+"|")) return;
            System.loadLibrary("dexkit");
            String profile = discover(apk);
            if (prefs.edit().putString(BACK,key+"|"+profile).commit())
                Log.i("UtkaTS","Launcher back profile: "+(profile.isEmpty()?"named methods":"DEX signatures"));
        } catch (Exception | LinkageError e) {
            Log.w("UtkaTS","Launcher DEX profile unavailable",e);
        }
    }

    static String discover(String apk) {
        try (DexKitBridge dex = DexKitBridge.create(apk)) {
            var matches = dex.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .paramCount(2).returnType(void.class).usingStrings("LauncherBackAnimationController")));
            String start=null, commit=null, owner=null;
            for (var m : matches) {
                List<String> args = m.getParamTypeNames();
                boolean preview = args.get(1).equals("android.window.BackMotionEvent")
                        && args.get(0).endsWith("Launcher");
                boolean transition = args.get(0).endsWith(".IBlockAnimClient");
                if (!preview && !transition) continue;
                if (owner!=null && !owner.equals(m.getDeclaredClassName())) return "";
                owner=m.getDeclaredClassName();
                if (preview) {
                    if (start!=null) return "";
                    start=m.getName();
                } else {
                    if (commit!=null) return "";
                    commit=m.getName();
                }
            }
            return start==null || commit==null ? "" : owner+"|"+start+"|"+commit;
        }
    }
}
