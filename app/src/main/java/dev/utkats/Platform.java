package dev.utkats;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;

/** Resolve by the installed member signatures. The ROM label only orders probes. */
final class Platform {
    enum Family { LEGACY, CURRENT, NEXT, UNKNOWN }
    static String property(String key) {
        try {
            return (String)Class.forName("android.os.SystemProperties").getMethod("get",String.class).invoke(null,key);
        } catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }
    static Family family(){
        for(String key:new String[]{"ro.build.version.oplusrom","ro.build.version.opporom","ro.build.version.oxygenos"}){
            String version=property(key).replaceFirst("^[vV]","");
            if(version.startsWith("15."))return Family.LEGACY;
            if(version.startsWith("16."))return Family.CURRENT;
            if(version.startsWith("17."))return Family.NEXT;
        }
        return Family.UNKNOWN;
    }
    static boolean fontApi() {
        if(new java.io.File("/system/framework/oplus-framework.jar").isFile())return true;
        try {
            var extras=android.content.res.Configuration.class.getMethod("getOplusExtraConfiguration");
            return extras.getReturnType().getField("mFlipFont").getType()==int.class;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) { return false; }
    }
    // Keep only class names, so obsolete host class loaders remain collectible.
    private static final java.util.Map<ClassLoader, java.util.Map<String,String>> MOVED =
            new java.util.WeakHashMap<>();
    static Class<?> resolve(ClassLoader loader,String... names)throws ClassNotFoundException{
        for(String name:names)try{return Class.forName(name,false,loader);}
        catch(ClassNotFoundException | LinkageError ignored){}
        String key=String.join("|",names);
        String cached;
        synchronized (MOVED) { cached=MOVED.getOrDefault(loader,java.util.Map.of()).get(key); }
        if (cached!=null) return Class.forName(cached,false,loader);
        // Regional ROMs can relocate classes while keeping their simple name and contract.
        // On a miss only, enumerate this host's DEX files and reject ambiguous matches.
        try {
            Object path=field(loader.getClass(),"pathList").get(loader);
            Object[] elements=(Object[])field(path.getClass(),"dexElements").get(path);
            String suffix=names[0].substring(names[0].lastIndexOf('.'));
            var found=new LinkedHashSet<String>();
            for(Object el:elements){
                Object dex=field(el.getClass(),"dexFile").get(el);
                if(!(dex instanceof dalvik.system.DexFile file))continue;
                var entries=file.entries();
                while(entries.hasMoreElements()){
                    String n=entries.nextElement();
                    if(n.endsWith(suffix) && (n.startsWith("com.oplus.") || n.startsWith("com.coloros.") ||
                            n.startsWith("com.android.") || n.startsWith("com.oneplus.")))found.add(n);
                }
            }
            if(found.size()==1) {
                String name=found.iterator().next();
                Class<?> resolved=Class.forName(name,false,loader);
                synchronized (MOVED) { MOVED.computeIfAbsent(loader,l->new java.util.HashMap<>()).put(key,name); }
                return resolved;
            }
        }catch(ReflectiveOperationException | LinkageError | RuntimeException ignored){}
        throw new ClassNotFoundException(String.join(", ",names));
    }
    static Method method(Class<?> type,String name,Class<?>... args)throws NoSuchMethodException{
        return Members.find(type,name,args);
    }
    static Field field(Class<?> type,String name)throws NoSuchFieldException{
        for(Class<?> c=type;c!=null;c=c.getSuperclass()){
            try{var f=c.getDeclaredField(name);f.setAccessible(true);return f;}
            catch(NoSuchFieldException ignored){}
        }
        throw new NoSuchFieldException(type.getName()+"."+name);
    }
    static Class<?> hotseat(ClassLoader l)throws ClassNotFoundException{
        var candidates=new LinkedHashSet<String>();
        if(family()==Family.LEGACY)candidates.add("com.android.launcher3.Hotseat");
        candidates.add("com.android.launcher3.OplusHotseat");
        candidates.add("com.oplus.launcher.OplusHotseat");
        candidates.add("com.android.launcher3.Hotseat");
        for(String name:candidates)try{
            var type=resolve(l,name);
            method(type,"onDragEnd");
            type.getMethod("getShortcutsAndWidgets");
            method(type,"onInterceptTouchEvent",android.view.MotionEvent.class);
            method(type,"onLayout",boolean.class,int.class,int.class,int.class,int.class);
            field(type,"mHasVerticalHotseat");
            return type;
        }catch(ReflectiveOperationException ignored){}
        throw new ClassNotFoundException("Compatible launcher hotseat");
    }
}
