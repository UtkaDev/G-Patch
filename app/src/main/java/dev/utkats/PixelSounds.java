package dev.utkats;
import android.app.Activity;
import android.provider.Settings;
import android.widget.*;
import com.google.android.material.materialswitch.MaterialSwitch;

final class PixelSounds {
    private static boolean enabled(Activity a) {
        return Settings.Global.getInt(a.getContentResolver(),"utka_pixel_sounds",0)==1;
    }
    static void add(Activity a, LinearLayout card) {
        MaterialSwitch toggle = new MaterialSwitch(a);
        toggle.setText("Google Pixel System Sounds");
        toggle.setTextSize(17);
        toggle.setChecked(enabled(a));
        // The root service replays the durable state after a reboot or package update.
        var resolver=a.getContentResolver();
        var observer=new android.database.ContentObserver(new android.os.Handler(a.getMainLooper())) {
            @Override public void onChange(boolean selfChange) {
                if(toggle.isEnabled())toggle.setChecked(enabled(a));
            }
        };
        toggle.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(android.view.View v){
                resolver.registerContentObserver(Settings.Global.getUriFor("utka_pixel_sounds"),false,observer);
                toggle.setChecked(enabled(a));
            }
            public void onViewDetachedFromWindow(android.view.View v){resolver.unregisterContentObserver(observer);}
        });
        card.addView(toggle,new LinearLayout.LayoutParams(-1,-2));
        toggle.setOnClickListener(v -> {
            boolean on=toggle.isChecked();
            if(on)try(var ignored=a.getAssets().open("pixel/ui/Lock.ogg")){}
            catch(java.io.IOException missing){
                toggle.setChecked(false);
                Toast.makeText(a,"Нужна локальная сборка с аудиопакетом Pixel. См. README.",Toast.LENGTH_LONG).show();
                return;
            }
            toggle.setEnabled(false);
            UtkaApplication.BACKGROUND.execute(() -> {
                boolean ok=(!on||Safety.arm(a,"pixel")) && apply(a,on);
                a.runOnUiThread(() -> {
                    if(a.isDestroyed())return;
                    toggle.setChecked(enabled(a));
                    toggle.setEnabled(true);
                    Toast.makeText(a,ok && enabled(a)==on ?
                        "Для обновления кеша звуков перезагрузите устройство" :
                        "Не удалось изменить звуки. Проверьте root и журнал UtkaPixel",Toast.LENGTH_LONG).show();
                });
            });
        });
    }
    static boolean apply(Activity a,boolean on) {
        String apk=a.getApplicationInfo().sourceDir;
        if(!apk.matches("/data/app/[a-zA-Z0-9._~=/+-]+"))return false;
        String dir="/data/adb/utka-pixel-audio";
        String command="set -e; D="+dir+"; mkdir -p $D; cd $D; "+
            (on ? "unzip -o '"+apk+"' 'assets/pixel/*' >/dev/null; cp -R assets/pixel/. .; " : "")+
            "exec sh ./control.sh "+(on?"on":"off");
        try {
            Process p=new ProcessBuilder("su","-c","nsenter -t 1 -m -- sh -c \""+command.replace("$","\\$")+"\"").redirectErrorStream(true).start();
            try(var in=p.getInputStream()){byte[] buffer=new byte[4096];while(in.read(buffer)!=-1){ /* drain */ }}
            int code=p.waitFor();
            android.util.Log.i("UtkaPixel","status "+code);
            return code==0;
        }catch(Exception e){android.util.Log.e("UtkaPixel","root",e);return false;}
    }
}
