package dev.utkats;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.SoundPool;
import android.provider.Settings;
import android.util.Log;
final class PixelEvents {
    static void install(UtkaModule module,String pkg){
        if("com.oplus.screenshot".equals(pkg)){
            try{
                var open=android.content.res.AssetManager.class.getDeclaredMethod("openFd",String.class);
                module.hook(open).intercept(c->{
                    String name=(String)c.getArg(0);
                    if("capture.ogg".equals(name)||"camera_click.ogg".equals(name)){
                        try{
                            Context ctx=(Context)Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                            if(ctx!=null && !Safety.blocked("pixel") && Settings.Global.getInt(ctx.getContentResolver(),"utka_pixel_sounds",0)==1){
                                var assets=ctx.createPackageContext("dev.utkats",0).getAssets();
                                var fd=assets.openFd("pixel/ui/camera_click.ogg");
                                Log.i("UtkaPixel","screenshot "+name+" -> camera_click");
                                return fd;
                            }
                        }catch(Exception e){Log.w("UtkaPixel","screenshot",e);}
                    }
                    return c.proceed();
                });
            }catch(Throwable e){Log.e("UtkaPixel","screenshot install",e);}
            return;
        }
        boolean camera="com.oplus.camera".equals(pkg);
        if(!camera && !"com.android.nfc".equals(pkg))return;
        try{
            module.hook(SoundPool.class.getMethod("load",Context.class,int.class,int.class)).intercept(c->{
                Context ctx=(Context)c.getArg(0);
                try {
                    int id=(int)c.getArg(1);
                    var res=ctx.getResources();
                    if(pkg.equals(res.getResourcePackageName(id)) && "raw".equals(res.getResourceTypeName(id))){
                        String resource=res.getResourceEntryName(id);
                        String name=camera?switch(resource){
                            case "camera_shutter","camera_shutter_v1","camera_moon_shutter" -> "camera_click";
                            case "camera_video_start","camera_moon_video_start" -> "VideoRecord";
                            case "camera_video_stop","camera_moon_video_stop" -> "VideoStop";
                            default -> null;
                        }:switch(resource){
                            case "end","end_q" -> "NFCSuccess";
                            case "error" -> "NFCFailure";
                            default -> null;
                        };
                        if(name!=null && !Safety.blocked("pixel") && Settings.Global.getInt(ctx.getContentResolver(),"utka_pixel_sounds",0)==1){
                            Context app=ctx.createPackageContext("dev.utkats",0);
                            try(AssetFileDescriptor fd=app.getAssets().openFd("pixel/ui/"+name+".ogg")){
                                int sample=((SoundPool)c.getThisObject()).load(fd,(int)c.getArg(2));
                                if(sample!=0){Log.i("UtkaPixel",pkg+" "+resource+" -> "+name);return sample;}
                            }
                        }
                    }
                }catch(Exception e){Log.w("UtkaPixel",pkg,e);}
                return c.proceed();
            });
            Log.i("UtkaPixel","events ready "+pkg);
        }catch(Throwable e){Log.e("UtkaPixel",pkg,e);}
    }
}
