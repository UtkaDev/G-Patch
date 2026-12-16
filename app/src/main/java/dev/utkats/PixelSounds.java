package dev.utkats;
import android.app.Activity;
import java.io.File;
import java.io.IOException;
import android.provider.Settings;
import android.widget.*;
import com.google.android.material.materialswitch.MaterialSwitch;

final class PixelSounds {
    private static boolean enabled(Activity a) {
        return Settings.Global.getInt(a.getContentResolver(),"utka_pixel_sounds",0)==1;
    }
    static File pack(android.content.Context ctx) {
        return new File(ctx.getNoBackupFilesDir(),"pixel-sounds");
    }

    static void importPack(MainActivity a,android.net.Uri uri) {
        Toast.makeText(a,"Проверяю звуки Pixel…",Toast.LENGTH_SHORT).show();
        UtkaApplication.BACKGROUND.execute(() -> {
            File tmp=new File(a.getNoBackupFilesDir(),"pixel-import");
            try {
                clear(tmp);
                try(var in=a.getContentResolver().openInputStream(uri);
                    var catalog=a.getAssets().open("pixel/catalog.txt")) {
                    if(in==null)throw new IOException("No archive");
                    PixelPack.extract(in,catalog,tmp);
                }
                if(!tmp.renameTo(pack(a)))throw new IOException("Cannot commit audio");
                a.runOnUiThread(() -> { if(!a.isDestroyed()) confirm(a); });
            } catch(Exception e) {
                clear(tmp);
                android.util.Log.w("UtkaPixel","Pack rejected: "+e.getClass().getSimpleName());
                a.runOnUiThread(() -> Toast.makeText(a,"Не удалось импортировать. Нужен оригинальный ZIP Pixel Stock Sounds v1.0 с 93 звуками.",Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void clear(File f) {
        File[] children=f.listFiles();
        if(children!=null)for(File child:children)clear(child);
        if(f.exists()&&!f.delete())android.util.Log.w("UtkaPixel","Temporary file retained");
    }

    private static void confirm(MainActivity a) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("93 звука Pixel готовы")
            .setMessage("Включить звуки сейчас? Ваши выбранные мелодии сохранятся.")
            .setPositiveButton("Включить",(d,w)->{
                if(!enabled(a))a.findViewById(dev.utkats.R.id.pixel_sound_switch).performClick();
            }).setNegativeButton("Позже",null).show();
    }

    static void add(MainActivity a, LinearLayout card) {
        MaterialSwitch toggle = new MaterialSwitch(a);
        toggle.setId(R.id.pixel_sound_switch);
        toggle.setSaveEnabled(false);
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
            if(on && !pack(a).isDirectory())try(var ignored=a.getAssets().open("pixel/ui/Lock.ogg")){}
            catch(java.io.IOException missing){
                toggle.setChecked(false);
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                    .setTitle("Google Pixel System Sounds")
                    .setMessage("Выберите ZIP Pixel Stock Sounds v1.0 с оригинальными звуками Pixel XL / 2 XL. Архив распаковывать не нужно. Проверка выполняется на устройстве.")
                    .setPositiveButton("Выбрать ZIP",(d,w)->a.chooseSounds())
                    .setNegativeButton("Отмена",null).show();
                return;
            }
            toggle.setEnabled(false);
            toggle.setText(on ? "Подготовка звуков Pixel…" : "Восстановление звуков…");
            UtkaApplication.BACKGROUND.execute(() -> {
                boolean ok=(!on||Safety.arm(a,"pixel")) && apply(a,on);
                a.runOnUiThread(() -> {
                    if(a.isDestroyed())return;
                    toggle.setChecked(enabled(a));
                    toggle.setText("Google Pixel System Sounds");
                    toggle.setEnabled(true);
                    Toast.makeText(a,ok && enabled(a)==on ?
                        "Перезагрузите устройство, чтобы применить изменения звуков" :
                        "Не удалось применить изменения звуков. Подробности в журнале UtkaPixel",Toast.LENGTH_LONG).show();
                });
            });
        });
    }
    static boolean apply(Activity a,boolean on) {
        String apk=a.getApplicationInfo().sourceDir;
        if(!apk.matches("/data/app/[a-zA-Z0-9._~=/+-]+"))return false;
        String dir="/data/adb/utka-pixel-audio";
        String copy="";
        if(on && pack(a).isDirectory()) {
            String path=pack(a).getAbsolutePath();
            if(!path.matches("/data/(user/[0-9]+|data)/dev[.]utkats/no_backup/pixel-sounds"))return false;
            copy="for category in ui alarms notifications ringtones; do cp -R "+path+"/$category .; done; ";
        }
        String command="set -e; D="+dir+"; mkdir -p $D; cd $D; "+
            (on ? "unzip -o '"+apk+"' 'assets/pixel/*' >/dev/null; cp -R assets/pixel/. .; "+copy : "")+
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
