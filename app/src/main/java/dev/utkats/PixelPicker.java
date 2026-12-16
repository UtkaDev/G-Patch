package dev.utkats;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.*;
import android.util.Log;
import java.lang.reflect.*;
import java.util.*;

final class PixelPicker {
    static Object field(Object o,String n)throws Exception{
        Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(o);
    }
    private static String pixelTitle(Context ctx,Object item) {
        try {
            if(item==null || Settings.Global.getInt(ctx.getContentResolver(),"utka_pixel_sounds",0)!=1)return null;
            Uri uri=(Uri)item.getClass().getMethod("getUri").invoke(item);
            if(uri==null || !"media".equals(uri.getHost()) || !uri.getPath().startsWith("/external"))return null;
            try(Cursor c=ctx.getContentResolver().query(uri,new String[]{"relative_path","title"},null,null,null)){
                if(c!=null && c.moveToFirst() && Set.of("Ringtones/Google Pixel/","Notifications/Google Pixel/","Alarms/Google Pixel/").contains(c.getString(0)))return c.getString(1);
            }
        } catch(Exception e){Log.w("UtkaPixel","title",e);}
        return null;
    }
    private static void summaries(UtkaModule module,ClassLoader l,Class<?> item)throws Exception {
        Class<?> utils=Platform.resolve(l,"com.oplus.settings.utils.RingtoneUtils");
        module.hook(utils.getDeclaredMethod("isClassicRingtone",Context.class,item,int.class,int.class)).intercept(c->{
            if(pixelTitle((Context)c.getArg(0),c.getArg(1))!=null)return true;
            return c.proceed();
        });
        for(String kind:new String[]{"Classic","Local"}){
            Class<?> type=Platform.resolve(l,"com.oplus.settings.ringtone."+kind+"RingtoneController");
            for(Method m:type.getDeclaredMethods()){
                if(!m.getName().startsWith("displayRingtoneInner") || !Arrays.equals(m.getParameterTypes(),new Class<?>[]{type,item,boolean.class}))continue;
                module.hook(m).intercept(c->{
                    Object ctrl=c.getArg(0);
                    Object pref=field(ctrl,"mPref");
                    if(pref==null)return c.proceed();
                    Context ctx=(Context)pref.getClass().getMethod("getContext").invoke(pref);
                    String title=pixelTitle(ctx,c.getArg(1));
                    if(title==null)return c.proceed();
                    Object result="Local".equals(kind)?null:c.proceed();
                    pref.getClass().getMethod("setAssignment",CharSequence.class).invoke(pref,"Local".equals(kind)?"":title);
                    return result;
                });
            }
        }
    }
    static void install(UtkaModule module,ClassLoader l){
        try {
            Class<?> controller=Platform.resolve(l,"com.oplus.settings.ringtone.ClassicRingtoneListController");
            Class<?> screen=l.loadClass("androidx.preference.PreferenceScreen");
            Class<?> pref=l.loadClass("androidx.preference.Preference");
            Class<?> category=Platform.resolve(l,"com.oplus.settings.widget.preference.SettingsPreferenceEnableCategory");
            Class<?> item=Platform.resolve(l,"com.oplus.settings.ringtone.RingtoneItem");
            Method refresh=controller.getDeclaredMethod("refreshRingtones",screen,category,List.class);
            refresh.setAccessible(true);
            module.hook(refresh).intercept(c->{
                Object result=c.proceed();
                Object owner=c.getThisObject(),root=c.getArg(0),group=c.getArg(1);
                try {
                    if(group==null||group!=field(owner,"mRingtoneGroup1"))return result;
                    Context ctx=(Context)pref.getMethod("getContext").invoke(root);
                    if(Safety.blocked("pixel")||Settings.Global.getInt(ctx.getContentResolver(),"utka_pixel_sounds",0)!=1)return result;
                    int type=(int)field(owner,"mRingtoneType");
                    String dir=switch(type){case 1->"Ringtones";case 2->"Notifications";case 4->"Alarms";default->null;};
                    if(dir==null)return result;
                    String key="utka_pixel_"+type;
                    if(screen.getMethod("findPreference",CharSequence.class).invoke(root,key)!=null)return result;
                    Uri media=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                    List<Object> tones=new ArrayList<>();
                    Set<String> names=new HashSet<>();
                    try(Cursor cur=ctx.getContentResolver().query(media,new String[]{"_id","title","_display_name"},
                        "relative_path=?",new String[]{dir+"/Google Pixel/"},"title ASC")){
                        if(cur!=null)while(cur.moveToNext()){
                            String title=cur.getString(1);
                            if(!names.add(title))continue;
                            tones.add(item.getConstructor(String.class,Uri.class).newInstance(title,ContentUris.withAppendedId(media,cur.getLong(0))));
                        }
                    }
                    Log.i("UtkaPixel",dir+" "+tones.size());
                    if(tones.isEmpty())return result;
                    Object extra;
                    try{extra=category.getConstructor(Context.class).newInstance(ctx);}
                    catch(NoSuchMethodException e){extra=category.getConstructor(Context.class,android.util.AttributeSet.class).newInstance(ctx,null);}
                    pref.getMethod("setKey",String.class).invoke(extra,key);
                    pref.getMethod("setTitle",CharSequence.class).invoke(extra,"Google Pixel");
                    pref.getMethod("setOrder",int.class).invoke(extra,Integer.MAX_VALUE-2);
                    screen.getMethod("addPreference",pref).invoke(root,extra);
                    refresh.invoke(owner,root,extra,tones);
                }catch(Throwable e){Log.e("UtkaPixel","list",e);}
                return result;
            });
            summaries(module,l,item);
            Log.i("UtkaPixel","picker ready");
        }catch(Throwable e){Log.e("UtkaPixel","picker",e);}
    }
}
